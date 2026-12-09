package mc.xalitoria.menu.paper.runtime

import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.bedrock.BedrockPlanner
import mc.xalitoria.menu.paper.bedrock.ClientProfile
import mc.xalitoria.menu.paper.util.bedrockText
import mc.xalitoria.menu.paper.util.bedrockTitleComponent
import mc.xalitoria.menu.paper.util.hasFont
import mc.xalitoria.menu.paper.util.legacy
import mc.xalitoria.menu.paper.util.toBedrockTitle
import mc.xalitoria.menu.paper.util.toLegacyTitle
import net.kyori.adventure.text.Component
import net.xalitoria.menu.model.Animation
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import net.xalitoria.menu.model.Pages
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder

/**
 * One player's open menu: the inventory, and which item of the menu is in each slot. All of it is used on the player's
 * region thread only, except [pageValues], which placeholders read from anywhere.
 */
class MenuView(
    private val plugin: XaliMenu,
    val name: String,
    val menu: Menu,
    private val opened: Context,
    private val bySlot: Map<Int, List<Pair<String, Item>>>,
    /** The items drawn in the player's own inventory, by the slot of that inventory. */
    private val inventoryBySlot: Map<Int, List<Pair<String, Item>>> = emptyMap(),
    /** Detected client profile of the viewer (Java or Bedrock, device OS, input mode, UI profile). */
    val profile: ClientProfile = ClientProfile.JAVA,
    private val pagedSlots: List<Int> = menu.pages?.listed().orEmpty(),
    private val pagedTemplates: Map<Int, Item> = menu.pages?.templates().orEmpty(),
    private val animationFrames: List<Map<Int, List<Pair<String, Item>>>> = menu.animation?.frames?.map { slotted(it.items) }.orEmpty(),
    private val pageDependentItems: Set<Item> = emptySet(),
) : InventoryHolder {
    /** What goes into a slot of a paged menu: the item, the context its text and clicks use, and the element it is for. */
    private class Placed(val item: Item, val ctx: Context, val element: Map<String, String>?, val gated: Boolean = false)

    private lateinit var inventory: Inventory
    private lateinit var shown: Array<Item?>
    private lateinit var shownElement: Array<Map<String, String>?>
    private lateinit var contexts: Array<Context?>

    /** The element of the pages each slot was drawn with, null for a slot that shows an item of the menu or a frame. */
    private lateinit var placedIn: Array<Placed?>

    /** What the menu has put in each slot of the player's own inventory (0 to 35). */
    private val shownInventory = arrayOfNulls<Item>(36)

    /** The stacks of [shownInventory], as they are shown. */
    private val stacksInventory = HashMap<Int, org.bukkit.inventory.ItemStack>()
    private var refresh: ScheduledTask? = null

    /** What the frames of the menu's animation have drawn so far, by slot, in the order the slot's items are tried. */
    private var overlay: Map<Int, List<Pair<String, Item>>> = emptyMap()
    private var clearBeforeNextFrame = false
    private var animation: ScheduledTask? = null
    private var cursor: FrameCursor? = null

    /** The page asked for, from 0; [draw] brings it back to a page that exists. */
    private var page = 0

    /** The [pageValues] the last [draw] drew with. */
    private var lastDrawn: Map<String, String> = emptyMap()

    /** Precomputed page layout from [openTitle], consumed by the first [draw] so catalogs aren't evaluated twice on open. */
    private var initialPlaced: Map<Int, Placed>? = null

    /** Last computed page layout, reused across animation frames without re-querying the paged catalog. */
    private var lastPlaced: Map<Int, Placed> = emptyMap()

    /** Set when the catalog of a paged menu failed, so the log gets it once and not on every refresh. */
    private var catalogFailed = false

    /** The `{page}` and so on of the current page; empty for a menu that has no pages. */
    @Volatile
    var pageValues: Map<String, String> = emptyMap()
        private set

    /** Set when this view is closing (e.g. proxy transfer or Bedrock picker handoff) so in-flight clicks cannot run on it. */
    @Volatile
    var closing: Boolean = false

    /** Raw title template for this viewer (uses `bedrock.title` on Bedrock when configured). */
    private val titleTemplate = BedrockPlanner.titleTemplate(menu, profile)

    /** Whether the title holds anything that can change while the menu is open: a placeholder, or a `{page}` and the like. */
    private val dynamicTitle = '%' in titleTemplate || '{' in titleTemplate

    /** The title the player's client has; null until [title] is asked for. */
    private var shownTitle: String? = null

    /**
     * The title as a component when it holds a font (a resource pack's glyph is drawn with one), null otherwise. Legacy text
     * cannot carry a font, so such a title is given to the inventory as the component, and Paper has no way to change it
     * afterwards: it stays as it was opened.
     */
    var fontTitle: Component? = null
        private set

    /** The context of the menu as a whole, which knows the page. */
    var ctx: Context = opened
        private set

    val player: Player get() = ctx.player

    override fun getInventory(): Inventory = inventory

    private fun renderTitle(): String =
        if (profile.isBedrock) ctx.bedrockText(titleTemplate, plugin.config.data.bedrock.stripPrivateUseTitle)
        else ctx.legacy(titleTemplate)

    /**
     * The title to open the inventory with as an Adventure [Component]. A paged menu works out its first page first, so
     * the title can already show it.
     */
    fun openTitle(): Component {
        initialPlaced = menu.pages?.let { layout(it) }
        val comp = ctx.component(titleTemplate)
        if (profile.isBedrock) {
            val rendered = comp.toBedrockTitle(plugin.config.data.bedrock.stripPrivateUseTitle)
            if (dynamicTitle) shownTitle = rendered
            return bedrockTitleComponent(rendered)
        }
        fontTitle = comp.takeIf { it.hasFont() }
        if (dynamicTitle && fontTitle == null) shownTitle = comp.toLegacyTitle()
        return comp
    }

    fun attach(inventory: Inventory) {
        this.inventory = inventory
        shown = arrayOfNulls(inventory.size)
        shownElement = arrayOfNulls(inventory.size)
        contexts = arrayOfNulls(inventory.size)
        placedIn = arrayOfNulls(inventory.size)
    }

    /**
     * Whether [slot] still shows what [draw] would put in it. A click is only worth what its button says now: what a `view`
     * gate depends on may have changed since the last draw (the click before this one, another menu, a command), and a
     * client can keep a window for as long as it likes. Asked on the player's region thread; runs no actions.
     */
    fun stillShows(slot: Int): Boolean {
        val item = shown.getOrNull(slot) ?: return false
        val placed = placedIn[slot]
        if (placed != null) {
            // The empty-page item has no gate of its own to ask, and an element stays what was listed until the next draw.
            return placed.element == null || item.view.stillHolds(placed.ctx)
        }
        return stillPicks(overlay[slot].orEmpty() + bySlot[slot].orEmpty(), item)
    }

    /** [stillShows] for a slot of the player's own inventory that the menu draws in. */
    fun stillShowsInventory(slot: Int): Boolean {
        val item = shownInventory.getOrNull(slot) ?: return false
        return stillPicks(inventoryBySlot[slot].orEmpty(), item)
    }

    /** Priority-ordered candidate items claiming [slot] (null for a paged element, which is gated only by its own `view`). */
    fun candidatesAt(top: Boolean, slot: Int): List<Pair<String, Item>>? =
        if (!top) inventoryBySlot[slot].orEmpty()
        else if (placedIn.getOrNull(slot) != null) null
        else overlay[slot].orEmpty() + bySlot[slot].orEmpty()

    private fun stillPicks(candidates: List<Pair<String, Item>>, item: Item): Boolean = stillPicksItem(candidates, item, ctx)

    /** The item that is in [slot] now, if there is one. */
    fun itemAt(slot: Int): Item? = shown.getOrNull(slot)

    /** Whether the menu draws in the player's own inventory, whose clicks then are the menu's and not for taking items. */
    val drawsInventory: Boolean
        get() = inventoryBySlot.isNotEmpty() && BedrockPlanner.shouldDrawInventoryOverlay(menu, profile, plugin.config.data.bedrock)

    /** Whether any item now shown takes an item from the player; cheap enough to ask on every click. */
    fun hasAcceptors(): Boolean = !drawsInventory && shown.any { it?.accept != null }

    /** The items now shown that take an item from the player (`accept`), by slot, with the context of their slot. */
    fun acceptors(): List<Pair<Item, Context>> =
        if (drawsInventory) emptyList() else shown.indices.mapNotNull { slot -> shown[slot]?.takeIf { it.accept != null && stillShows(slot) }?.let { it to contextAt(slot) } }

    /** The item the menu has put in [slot] of the player's own inventory, if there is one. */
    fun inventoryItemAt(slot: Int): Item? = shownInventory.getOrNull(slot)

    /**
     * Why each slot shows what it shows, one line per thing to say: the items that claim it, which of them is drawn, and for
     * each the checks of its `view` gate. A slot that nothing claims is left out.
     */
    fun inspect(): List<String> = buildList {
        for (slot in 0 until inventory.size) {
            val candidates = overlay[slot].orEmpty().map { "frame" to it } + bySlot[slot].orEmpty().map { "menu" to it }
            val element = shownElement[slot]
            if (candidates.isEmpty() && element == null) continue
            val drawn = shown[slot]
            add("slot $slot: " + when {
                drawn == null -> "empty"
                element != null -> "an element of the pages ${element.entries.joinToString { it.key + "=" + it.value }}"
                else -> "'" + (candidates.firstOrNull { it.second.second === drawn }?.second?.first ?: "?") + "'"
            })
            for ([source, candidate] in candidates) {
                val [key, item] = candidate
                val passes = item.view.passes(ctx, run = false)
                add("  $source '$key' (priority ${item.priority}): view ${if (passes) "passes" else "does not pass"}${if (drawn === item) ", drawn" else ""}")
                item.view.explain(ctx).forEach { add("    $it") }
            }
        }
        for (entry in inventoryBySlot.entries.sortedBy { it.key }) {
            val drawn = shownInventory[entry.key]
            add("inventory slot ${entry.key}: " + (drawn?.let { item -> "'" + (entry.value.firstOrNull { it.second === item }?.first ?: "?") + "'" } ?: "empty"))
            for ([key, item] in entry.value) {
                val passes = item.view.passes(ctx, run = false)
                add("  inventory '$key' (priority ${item.priority}): view ${if (passes) "passes" else "does not pass"}${if (drawn === item) ", drawn" else ""}")
                item.view.explain(ctx).forEach { add("    $it") }
            }
        }
    }

    /** What a click in [slot] runs against: the context of the element the slot shows, or the menu's own. */
    fun contextAt(slot: Int): Context = contexts.getOrNull(slot) ?: ctx

    /**
     * Puts the right item in each slot. Of the items that claim a slot the first (lowest priority number) whose view gate
     * passes is shown, unless the slot lists an element of the menu's pages. A slot is only rebuilt when its item or element
     * changed, or when it is marked `update` or [force] is set, since building an item means parsing its text again.
     */
    fun draw(force: Boolean = false) = drawInternal(force, reusePlaced = false)

    private fun drawInternal(force: Boolean, reusePlaced: Boolean) {
        var pageChanged = false
        var placed: Map<Int, Placed> = emptyMap()
        menu.pages?.let { pages ->
            val precomputed = initialPlaced
            initialPlaced = null
            placed = precomputed ?: if (reusePlaced) lastPlaced else layout(pages)
            lastPlaced = placed
            // Page variables (`{page}`, `{total}`, PAPI) only affect items that reference them.
            if (pageValues != lastDrawn) {
                pageChanged = true
                lastDrawn = pageValues
            }
        }
        for (slot in 0 until inventory.size) {
            // What a frame drew comes first, then the elements of the page, then the menu's own items.
            val framed = overlay[slot]?.firstOrNull { it.second.view.passes(ctx, run = false) }?.second
            // A template of a matrix has its `view` asked here: the elements were not left out by it before they were split into pages.
            val entry = if (framed == null) placed[slot]?.takeIf { !it.gated || it.item.view.passes(it.ctx, run = false) } else null
            val chosen: Item?
            val slotCtx: Context
            if (framed != null) {
                chosen = framed
                slotCtx = ctx
            } else if (entry != null) {
                chosen = entry.item
                slotCtx = entry.ctx
            } else {
                chosen = bySlot[slot]?.firstOrNull { it.second.view.passes(ctx, run = false) }?.second
                slotCtx = ctx
            }
            if (chosen == null) {
                if (shown[slot] != null) {
                    inventory.setItem(slot, null)
                    shown[slot] = null
                    shownElement[slot] = null
                }
                contexts[slot] = null
                placedIn[slot] = null
            } else {
                contexts[slot] = slotCtx
                placedIn[slot] = entry
                val itemChanged = chosen !== shown[slot] || entry?.element != shownElement[slot]
                val needsRebuild = itemChanged || force || chosen.update || (pageChanged && chosen in pageDependentItems)
                if (needsRebuild) {
                    val built = plugin.items.build(chosen, slotCtx, markDisplay = true) { invalidate(slot) }
                    if (itemChanged || force || built != inventory.getItem(slot)) {
                        inventory.setItem(slot, built)
                    }
                    shown[slot] = chosen
                    shownElement[slot] = entry?.element
                }
            }
        }
        drawInventory(force, pageChanged)
        if (dynamicTitle) retitle()
    }

    /**
     * Puts the right item in each slot of the player's own inventory that the menu draws in, as [draw] does for the menu's, and sends them
     * if any changed. The items only exist in the packets of the window ([mc.xalitoria.menu.paper.screen.Screens]); the inventory itself is not touched.
     */
    private fun drawInventory(force: Boolean, pageChanged: Boolean) {
        if (!drawsInventory || !plugin.screens.available) return
        var changed = force
        for (entry in inventoryBySlot) {
            val slot = entry.key
            val chosen = entry.value.firstOrNull { it.second.view.passes(ctx, run = false) }?.second
            if (chosen == null) {
                if (shownInventory[slot] != null) {
                    shownInventory[slot] = null
                    stacksInventory.remove(slot)
                    changed = true
                }
            } else {
                val itemChanged = chosen !== shownInventory[slot]
                if (itemChanged || chosen.update || force || (pageChanged && chosen in pageDependentItems)) {
                    val built = plugin.items.build(chosen, ctx, markDisplay = true) { invalidateInventory(slot) }
                    if (itemChanged || force || built != stacksInventory[slot]) {
                        stacksInventory[slot] = built
                        changed = true
                    }
                    shownInventory[slot] = chosen
                }
            }
        }
        if (changed) plugin.screens.show(player, stacksInventory.toMap())
    }

    /**
     * Gives the open inventory the title as it reads now, if that is not what the client has. Paper changes a title by
     * sending the screen again with the new text, which is done only when the text differs, since it makes the client
     * rebuild the window (and put the mouse back in the middle).
     */
    @Suppress("DEPRECATION")
    private fun retitle() {
        if (fontTitle != null) return
        val wanted = renderTitle()
        if (wanted == shownTitle) return
        val open = player.openInventory
        if (open.topInventory !== inventory) return // not open yet: the title it opens with is [title]
        shownTitle = wanted
        try {
            open.setTitle(wanted)
        } catch (e: IllegalArgumentException) {
            plugin.logger.warning("The title of menu '$name' can't be changed: ${e.message}")
            shownTitle = null
        }
    }

    /**
     * The elements of the current page, by the slot each goes into: the catalog's, laid out by [layoutPage] with the
     * template's `view` gate deciding which are listed.
     */
    private fun layout(pages: Pages): Map<Int, Placed> {
        val listed = try {
            pages.catalog.elements(opened)
        } catch (e: Exception) {
            if (!catalogFailed) plugin.logger.warning("The catalog of menu '$name' failed: ${e.message ?: e::class.simpleName}")
            catalogFailed = true
            emptyList()
        }
        val viewGate = pages.item?.view
        val listable: ((Map<String, String>) -> Boolean)? = viewGate?.let { gate -> { el -> gate.passes(opened.with(el), run = false) } }
        val layout = layoutPage(listed, pagedSlots, pages.sort, pages.descending, page, listable)
        page = layout.state.page
        pageValues = layout.state.values()
        ctx = opened.with(pageValues)

        if (layout.empty) return pages.empty?.let { empty -> pagedSlots.firstOrNull()?.let { slot -> mapOf(slot to Placed(empty, ctx, null)) } } ?: emptyMap()
        return layout.placed.associate { [slot, element] ->
            val template = pagedTemplates.getValue(slot)
            slot to Placed(template, ctx.with(element), element, gated = template !== pages.item)
        }
    }

    /** Moves to the page [value] pages on, or to page [value] (from 1) if not [relative], and draws it. */
    fun turn(relative: Boolean, value: Int) {
        if (menu.pages == null) return
        val target = if (relative) page.toLong() + value else value.toLong() - 1
        page = target.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        draw()
    }

    /** A variable this menu shows has changed: draws again, from the player's thread. */
    fun variablesChanged() {
        player.scheduler.run(plugin, { if (plugin.menus.view(player) === this) draw() }, null)
    }

    /** Has [slot] rebuilt in place on the player's thread (e.g. once an async head skin arrives). */
    private fun invalidate(slot: Int) {
        player.scheduler.run(plugin, {
            if (plugin.menus.view(player) !== this) return@run
            val item = shown.getOrNull(slot) ?: return@run
            val slotCtx = contexts.getOrNull(slot) ?: ctx
            inventory.setItem(slot, plugin.items.build(item, slotCtx, markDisplay = true) { invalidate(slot) })
        }, null)
    }

    /** Has [slot] of the player's inventory rebuilt in place on the player's thread. */
    private fun invalidateInventory(slot: Int) {
        player.scheduler.run(plugin, {
            if (plugin.menus.view(player) !== this) return@run
            if (!drawsInventory || !plugin.screens.available) return@run
            val item = shownInventory.getOrNull(slot) ?: return@run
            val built = plugin.items.build(item, ctx, markDisplay = true) { invalidateInventory(slot) }
            stacksInventory[slot] = built
            plugin.screens.showSlot(player, slot, built)
        }, null)
    }

    /** Draws again every [ticks] while the menu is open. */
    fun startRefresh(ticks: Long) {
        refresh = player.scheduler.runAtFixedRate(plugin, { if (!closing && plugin.menus.view(player) === this) draw() }, null, ticks, ticks)
    }

    /**
     * Starts the menu's animation, if it has one: its `on-start` runs, and the first frame plays after its delay. Each
     * frame schedules the next one when it has played, so a frame comes when its delay is up and not at the next tick of
     * a polling loop.
     */
    fun startAnimation() {
        val animation = menu.animation ?: return
        cursor = FrameCursor(animation.frames.size, animation.loop)
        plugin.actions.run(animation.onStart, ctx)
        schedule(animation, animation.frames.first().delay)
    }

    private fun schedule(animation: Animation, delay: kotlin.time.Duration) {
        val ticks = (delay.inWholeMilliseconds / 50).coerceAtLeast(1)
        this.animation = player.scheduler.runDelayed(plugin, { play(animation) }, null, ticks)
    }

    /** Plays the frame the cursor is at, then arranges for the next. */
    private fun play(animation: Animation) {
        val cursor = cursor ?: return
        if (plugin.menus.view(player) !== this) return
        val frame = animation.frames[cursor.index]
        // A gate that fails only skips the frame; it is asked on every loop, so it runs no actions.
        if (frame.require.passes(ctx, run = false)) {
            plugin.actions.run(frame.onStart, ctx)
            if (plugin.menus.view(player) !== this) return
            val clear = frame.clear || clearBeforeNextFrame
            clearBeforeNextFrame = false
            val frameSlotted = animationFrames.getOrElse(cursor.index) { slotted(frame.items) }
            overlay = if (clear) frameSlotted else overlay + frameSlotted
            drawInternal(force = false, reusePlaced = true)
            plugin.actions.run(frame.onEnd, ctx)
            if (plugin.menus.view(player) !== this) return
        }
        when (cursor.advance()) {
            FrameCursor.Step.ENDED -> {
                plugin.actions.run(animation.onEnd, ctx)
                return
            }
            FrameCursor.Step.WRAPPED -> {
                clearBeforeNextFrame = true
            }
            FrameCursor.Step.NEXT -> Unit
        }
        schedule(animation, animation.frames[cursor.index].delay)
    }

    /** Stops what runs on a schedule for this view: the refresh and the animation. */
    fun stopTasks() {
        refresh?.cancel()
        refresh = null
        animation?.cancel()
        animation = null
    }
}

/**
 * Whether [item] is still what [candidates] (ordered by priority) would pick for [ctx].
 * [item]'s own non-random `view` gate must still hold, and no higher-priority non-random candidate may now pass and
 * supersede it. Random (`chance`) gates are not re-rolled, without disabling the check on non-random siblings.
 */
internal fun stillPicksItem(candidates: List<Pair<String, Item>>, item: Item, ctx: net.xalitoria.menu.MenuContext): Boolean {
    if (!item.view.stillHolds(ctx)) return false
    for ([_, candidate] in candidates) {
        if (candidate === item) return true
        if (!candidate.view.isRandom() && candidate.view.passes(ctx, run = false)) return false
    }
    return false
}
