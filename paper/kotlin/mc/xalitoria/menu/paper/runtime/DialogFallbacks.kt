package mc.xalitoria.menu.paper.runtime

import com.xalitoria.util.message.PLAIN
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.xalitoria.menu.model.DialogBodyElement
import net.xalitoria.menu.model.DialogButton
import net.xalitoria.menu.model.DialogInputField
import net.xalitoria.menu.model.DialogMenu
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/** Pure slot-placement helper for auto-generated legacy fallback chest inventories. */
object FallbackLayout {
    /** Computes centered slot indices inside a single 9-slot [row] for [count] items (clamped to 9). */
    fun centeredRow(row: Int, count: Int): List<Int> {
        val n = count.coerceIn(0, 9)
        if (n == 0) return emptyList()
        val base = row * 9
        val start = (9 - n) / 2
        return (0 until n).map { base + start + it }
    }

    /** Computes the chest size (27, 36, 45, or 54) needed for [bodyCount] body items and [contentCount] interactive items plus a footer row. */
    fun chestSize(bodyCount: Int, contentCount: Int): Int {
        val bodyRows = if (bodyCount > 0) 1 else 0
        val contentRows = ((contentCount + 8) / 9).coerceAtLeast(1)
        val rows = (bodyRows + contentRows + 1).coerceIn(3, 6)
        return rows * 9
    }
}

/**
 * Coordinates automatic legacy Java (< 1.21.6) fallbacks for [DialogMenu]s:
 *
 * - Single-text-input dialogs open as a native anvil or chat prompt via [Inputs].
 * - Multi-field forms, notices, confirmations, multi-action menus, dialog lists and server-link screens open as a
 *   synthesized interactive chest inventory ([FallbackHolder]) with toggles, sliders, option cyclers, anvil text
 *   editors and clickable buttons.
 */
class DialogFallbacks(private val plugin: XaliMenu) {
    /** Active synthesized fallback chest inventory for one player. */
    class FallbackHolder(
        val name: String,
        val target: LoadedMenu,
        val dialog: DialogMenu,
        val opened: Context,
        val drafts: MutableMap<String, String>,
        var error: String? = null,
        var page: Int = 0,
        var awaitingTextEdit: Boolean = false,
        var closing: Boolean = false,
        val slotActions: MutableMap<Int, SlotAction> = LinkedHashMap(),
    ) : InventoryHolder {
        lateinit var backing: Inventory
        override fun getInventory(): Inventory = backing
    }

    /** Click action bound to one slot of a [FallbackHolder]. */
    sealed interface SlotAction {
        data class EditText(val field: DialogInputField.Text) : SlotAction
        data class FlipToggle(val field: DialogInputField.Toggle) : SlotAction
        data class StepRange(val field: DialogInputField.NumberRange) : SlotAction
        data class CycleOption(val field: DialogInputField.SingleOption) : SlotAction
        data class SubmitButton(val button: DialogButton, val validate: Boolean, val isClose: Boolean = false) : SlotAction
        data class OpenMenu(val menuName: String) : SlotAction
        data class OpenUrl(val url: String) : SlotAction
        data class TurnPage(val delta: Int) : SlotAction
        data object Dismiss : SlotAction
    }

    private val active = ConcurrentHashMap<UUID, FallbackHolder>()

    fun session(player: Player): FallbackHolder? = active[player.uniqueId]

    fun left(player: Player) {
        active.remove(player.uniqueId)?.closing = true
    }

    fun close(player: Player) {
        val holder = active.remove(player.uniqueId) ?: return
        holder.closing = true
        runCatching {
            if (player.openInventory.topInventory === holder.backing) player.closeInventory()
        }
    }

    fun closeAll() {
        for (id in active.keys.toList()) {
            val holder = active.remove(id) ?: continue
            holder.closing = true
            runCatching { holder.backing.clear() }
            plugin.server.getPlayer(id)?.let { p ->
                runCatching {
                    if (p.openInventory.topInventory === holder.backing) p.closeInventory()
                }
            }
        }
    }

    /** Re-renders an active fallback chest for [player], if one is open. */
    fun refresh(player: Player): Boolean {
        val holder = active[player.uniqueId] ?: return false
        draw(holder)
        return true
    }

    /**
     * Opens a single-text-input [dialog] as a legacy [Prompt.Channel.ANVIL] or [Prompt.Channel.CHAT] prompt,
     * binding the reply to both `{field.id}` and `{input}`.
     */
    fun openPrompt(
        player: Player,
        target: LoadedMenu,
        dialog: DialogMenu,
        field: DialogInputField.Text,
        ctx: Context,
        channel: Prompt.Channel,
    ) {
        val menu = target.menu
        val hasItemsOrPages = menu.items.isNotEmpty() || menu.pages != null
        val submitBtn = DialogPlanner.primarySubmitButton(dialog, hasItemsOrPages)
        val cancelBtn = DialogPlanner.cancelButton(dialog, hasItemsOrPages)
        val titleText = dialog.title?.takeIf { it.isNotBlank() } ?: menu.title
        val cancelWord = cancelBtn?.label?.let { PLAIN.serialize(ctx.component(it)).trim() }?.ifEmpty { "Cancel" } ?: "Cancel"
        val submitWord = submitBtn?.label?.let { PLAIN.serialize(ctx.component(it)).trim() }?.ifEmpty { "Confirm" } ?: "Confirm"
        val timeout = dialog.timeout ?: 30.seconds

        // Show visible body text lines in chat so legacy clients still see instructions above the input.
        for (el in dialog.body) {
            if (el is DialogBodyElement.Text && el.view.passes(ctx, run = false)) {
                player.sendMessage(ctx.component(el.text))
            }
        }
        if (channel == Prompt.Channel.CHAT && field.label.isNotBlank()) {
            player.sendMessage(ctx.component(field.label))
        }

        val prompt = Prompt(
            ctx = ctx,
            then = emptyList(),
            cancelled = emptyList(),
            cancelWord = cancelWord,
            match = field.match?.let(::Regex),
            invalid = field.invalid,
            channel = channel,
            title = titleText,
            initial = field.initial,
            submit = submitWord,
            maxLength = field.maxLength,
            sourceMenu = menu,
            onAccept = { acceptedCtx, reply ->
                if (menu.open.passes(acceptedCtx, run = false)) {
                    val scoped = acceptedCtx.with(mapOf(field.id to reply, "input" to reply))
                    if (submitBtn != null && submitBtn.view.stillHolds(acceptedCtx) && submitBtn.require.passes(scoped, run = true)) {
                        submitBtn.click?.let { DialogMenus.runStaticAction(plugin, scoped, it) }
                        plugin.actions.run(submitBtn.actions, scoped)
                    }
                } else {
                    menu.open?.let { plugin.actions.run(it.deny, acceptedCtx) }
                }
            },
            onDismiss = { dismissCtx ->
                if (cancelBtn != null && cancelBtn.view.stillHolds(dismissCtx) && cancelBtn.require.passes(dismissCtx, run = true)) {
                    cancelBtn.click?.let { DialogMenus.runStaticAction(plugin, dismissCtx, it) }
                    plugin.actions.run(cancelBtn.actions, dismissCtx)
                }
                plugin.actions.run(menu.onClose, dismissCtx)
            },
        )
        plugin.inputs.ask(prompt)
        plugin.actions.run(menu.onOpen, ctx)
        if (channel == Prompt.Channel.ANVIL) {
            player.scheduler.runDelayed(plugin, {
                if (player.isOnline && plugin.inputs.waiting(prompt)) plugin.anvils.show(prompt)
            }, null, 1)
        }
        val ticks = (timeout.inWholeMilliseconds / 50).coerceAtLeast(1)
        player.scheduler.runDelayed(plugin, { plugin.inputs.expire(prompt) }, null, ticks)
        debug("{0} opened {1} (legacy dialog fallback {2})", player.name, target.name, channel)
    }

    /** Opens [dialog] as a synthesized interactive chest inventory for [player]. */
    fun openInventory(player: Player, target: LoadedMenu, dialog: DialogMenu, ctx: Context) {
        val visibleInputs = dialog.inputs.filter { it.view.passes(ctx, run = false) }
        val drafts = DialogValues.initialDrafts(visibleInputs, ctx::parse).toMutableMap()
        val holder = FallbackHolder(target.name, target, dialog, ctx, drafts)
        openHolder(player, holder, runOnOpen = true)
    }

    private fun openHolder(player: Player, holder: FallbackHolder, runOnOpen: Boolean) {
        val size = computeSize(holder)
        val titleText = holder.dialog.title?.takeIf { it.isNotBlank() } ?: holder.target.menu.title
        val inv = Bukkit.createInventory(holder, size, holder.opened.component(titleText))
        holder.backing = inv
        holder.closing = false
        holder.awaitingTextEdit = false
        draw(holder)

        active.put(player.uniqueId, holder)?.closing = true
        if (player.openInventory(inv) == null) {
            active.remove(player.uniqueId, holder)
            return
        }
        if (runOnOpen) {
            debug("{0} opened {1} (legacy dialog fallback chest, {2} slots)", player.name, holder.name, size)
            plugin.actions.run(holder.target.menu.onOpen, holder.opened)
        }
    }

    private fun computeSize(holder: FallbackHolder): Int {
        val ctx = holder.opened
        val cfg = holder.dialog
        val bodyCount = cfg.body.count { el ->
            when (el) {
                is DialogBodyElement.Text -> el.view.passes(ctx, run = false)
                is DialogBodyElement.Item -> el.view.passes(ctx, run = false)
            }
        } + (if (holder.error != null) 1 else 0)
        val inputsCount = cfg.inputs.count { it.view.passes(ctx, run = false) }
        val kind = cfg.effectiveKind(holder.target.menu.items.isNotEmpty() || holder.target.menu.pages != null)
        val buttonCount = when (kind) {
            DialogMenu.Kind.MULTI_ACTION -> cfg.buttons.count { it.view.passes(ctx, run = false) }
            DialogMenu.Kind.DIALOG_LIST -> cfg.dialogs.count { plugin.menus.menu(it) != null }
            DialogMenu.Kind.SERVER_LINKS -> Bukkit.getServer().serverLinks.links.size
            else -> 0
        }
        val contentCount = inputsCount + buttonCount
        return FallbackLayout.chestSize(bodyCount, contentCount)
    }

    private fun draw(holder: FallbackHolder) {
        val inv = holder.backing
        inv.clear()
        holder.slotActions.clear()

        val ctx = holder.opened
        val cfg = holder.dialog
        val kind = cfg.effectiveKind(holder.target.menu.items.isNotEmpty() || holder.target.menu.pages != null)
        val totalRows = inv.size / 9
        val footerRow = totalRows - 1

        // Row 0: body items + optional validation error banner.
        val bodyStacks = mutableListOf<ItemStack>()
        holder.error?.let { err ->
            bodyStacks += displayStack(Material.BARRIER, ctx.component("&cInvalid Input"), listOf(ctx.component("&c$err")))
        }
        for (el in cfg.body) {
            when (el) {
                is DialogBodyElement.Text -> {
                    if (!el.view.passes(ctx, run = false)) continue
                    val lines = el.text.split('\n').map(ctx::component)
                    val title = lines.firstOrNull() ?: Component.text("Info")
                    bodyStacks += displayStack(Material.PAPER, title, lines.drop(1))
                }
                is DialogBodyElement.Item -> {
                    if (!el.view.passes(ctx, run = false)) continue
                    val stack = plugin.items.build(el.item, ctx) ?: continue
                    if (stack.type.isAir) continue
                    val copy = stack.clone()
                    el.description?.takeIf { it.isNotBlank() }?.let { desc ->
                        copy.editMeta { meta ->
                            val existing = meta.lore()?.toMutableList() ?: mutableListOf()
                            existing.addAll(desc.split('\n').map(ctx::component))
                            meta.lore(existing)
                        }
                    }
                    bodyStacks += MenuClicks.markDisplayItem(copy)
                }
            }
        }
        val bodySlots = FallbackLayout.centeredRow(0, bodyStacks.size)
        bodySlots.forEachIndexed { idx, slot -> inv.setItem(slot, bodyStacks[idx]) }

        // Middle rows: inputs + multi-action/list/link buttons (paginated if needed).
        val contentItems = mutableListOf<Pair<ItemStack, SlotAction>>()
        for (field in cfg.inputs) {
            if (!field.view.passes(ctx, run = false)) continue
            when (field) {
                is DialogInputField.Text -> {
                    val value = holder.drafts[field.id].orEmpty()
                    val preview = if (value.isBlank()) "&8(empty)" else "&f$value"
                    val lore = listOf(
                        ctx.component("&7Value: $preview"),
                        ctx.component("&eClick to edit text"),
                    )
                    contentItems += displayStack(Material.NAME_TAG, ctx.component(field.label), lore) to SlotAction.EditText(field)
                }
                is DialogInputField.Toggle -> {
                    val checked = DialogValues.parseToggle(field, holder.drafts[field.id])
                    val mat = if (checked) Material.LIME_DYE else Material.GRAY_DYE
                    val stateText = if (checked) "&aON &7(${field.onTrue})" else "&cOFF &7(${field.onFalse})"
                    val lore = listOf(
                        ctx.component("&7State: $stateText"),
                        ctx.component("&eClick to toggle"),
                    )
                    contentItems += displayStack(mat, ctx.component(field.label), lore) to SlotAction.FlipToggle(field)
                }
                is DialogInputField.NumberRange -> {
                    val current = holder.drafts[field.id] ?: DialogValues.normalizeNumber(field, null)
                    val lore = listOf(
                        ctx.component("&7Value: &f$current &8(${field.start}..${field.end})"),
                        ctx.component("&eLeft: +step &7| &eRight: -step &7| &eShift: ×5"),
                    )
                    contentItems += displayStack(Material.REPEATER, ctx.component(field.label), lore) to SlotAction.StepRange(field)
                }
                is DialogInputField.SingleOption -> {
                    val currentId = holder.drafts[field.id] ?: DialogValues.initialOption(field).id
                    val lore = buildList {
                        for (opt in field.options) {
                            val prefix = if (opt.id == currentId) "&a» " else "&7  "
                            add(ctx.component("$prefix${opt.display ?: opt.id}"))
                        }
                        add(ctx.component("&eLeft: next &7| &eRight: previous"))
                    }
                    contentItems += displayStack(Material.COMPASS, ctx.component(field.label), lore) to SlotAction.CycleOption(field)
                }
            }
        }

        when (kind) {
            DialogMenu.Kind.MULTI_ACTION -> {
                for (btn in cfg.buttons) {
                    if (!btn.view.passes(ctx, run = false)) continue
                    val mat = resolveButtonMaterial(btn.material?.let(ctx::parse), Material.PAPER)
                    val lore = btn.tooltip?.split('\n')?.map(ctx::component).orEmpty()
                    contentItems += displayStack(mat, ctx.component(btn.label), lore) to SlotAction.SubmitButton(
                        btn,
                        DialogPlanner.shouldValidate(btn, true),
                    )
                }
            }
            DialogMenu.Kind.DIALOG_LIST -> {
                for (childName in cfg.dialogs) {
                    val child = plugin.menus.menu(childName) ?: continue
                    val label = child.menu.dialog?.externalTitle?.takeIf { it.isNotBlank() }
                        ?: child.menu.dialog?.title?.takeIf { it.isNotBlank() }
                        ?: child.menu.title
                    contentItems += displayStack(Material.BOOK, ctx.component(label), emptyList()) to SlotAction.OpenMenu(child.name)
                }
            }
            DialogMenu.Kind.SERVER_LINKS -> {
                for (link in Bukkit.getServer().serverLinks.links) {
                    val label = link.type?.name?.lowercase()?.replace('_', ' ')?.replaceFirstChar { it.uppercaseChar() }
                        ?: link.displayName()?.let { PLAIN.serialize(it) }
                        ?: link.url.toString()
                    val lore = listOf(Component.text(link.url.toString(), NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false))
                    contentItems += displayStack(Material.ENCHANTED_BOOK, Component.text(label, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false), lore) to
                        SlotAction.OpenUrl(link.url.toString())
                }
            }
            else -> Unit
        }

        val contentStartRow = if (bodyStacks.isNotEmpty()) 1 else 0
        val contentRowCount = (footerRow - contentStartRow).coerceAtLeast(1)
        val perPage = contentRowCount * 9
        val totalPages = ((contentItems.size + perPage - 1) / perPage).coerceAtLeast(1)
        holder.page = holder.page.coerceIn(0, totalPages - 1)
        val pageSlice = contentItems.drop(holder.page * perPage).take(perPage)

        val rowsUsed = (pageSlice.size + 8) / 9
        for (r in 0 until rowsUsed) {
            val rowSlice = pageSlice.subList(r * 9, minOf((r + 1) * 9, pageSlice.size))
            val slots = FallbackLayout.centeredRow(contentStartRow + r, rowSlice.size)
            slots.forEachIndexed { i, slot ->
                inv.setItem(slot, rowSlice[i].first)
                holder.slotActions[slot] = rowSlice[i].second
            }
        }

        // Footer row: paging arrows + kind-specific footer buttons.
        val footerBase = footerRow * 9
        if (holder.page > 0) {
            inv.setItem(footerBase, displayStack(Material.ARROW, ctx.component("&e« Previous"), emptyList()))
            holder.slotActions[footerBase] = SlotAction.TurnPage(-1)
        }
        if (holder.page + 1 < totalPages) {
            inv.setItem(footerBase + 8, displayStack(Material.ARROW, ctx.component("&eNext »"), emptyList()))
            holder.slotActions[footerBase + 8] = SlotAction.TurnPage(1)
        }

        when (kind) {
            DialogMenu.Kind.CONFIRMATION -> {
                val yes = cfg.confirm ?: DialogButton(label = "&aConfirm", validate = true)
                val no = cfg.cancel ?: DialogButton(label = "&cCancel", validate = false)
                val yesMat = resolveButtonMaterial(yes.material?.let(ctx::parse), Material.LIME_CONCRETE)
                val noMat = resolveButtonMaterial(no.material?.let(ctx::parse), Material.RED_CONCRETE)
                inv.setItem(footerBase + 3, displayStack(yesMat, ctx.component(yes.label), yes.tooltip?.split('\n')?.map(ctx::component).orEmpty()))
                holder.slotActions[footerBase + 3] = SlotAction.SubmitButton(yes, DialogPlanner.shouldValidate(yes, true))
                inv.setItem(footerBase + 5, displayStack(noMat, ctx.component(no.label), no.tooltip?.split('\n')?.map(ctx::component).orEmpty()))
                holder.slotActions[footerBase + 5] = SlotAction.SubmitButton(no, DialogPlanner.shouldValidate(no, false), isClose = true)
            }
            DialogMenu.Kind.NOTICE -> {
                val btn = cfg.action ?: DialogButton(label = "&aDone", validate = false)
                val mat = resolveButtonMaterial(btn.material?.let(ctx::parse), Material.LIME_CONCRETE)
                inv.setItem(footerBase + 4, displayStack(mat, ctx.component(btn.label), btn.tooltip?.split('\n')?.map(ctx::component).orEmpty()))
                holder.slotActions[footerBase + 4] = SlotAction.SubmitButton(btn, DialogPlanner.shouldValidate(btn, true), isClose = true)
            }
            DialogMenu.Kind.MULTI_ACTION, DialogMenu.Kind.DIALOG_LIST, DialogMenu.Kind.SERVER_LINKS -> {
                val exit = cfg.exit
                if (exit != null && exit.view.passes(ctx, run = false)) {
                    val mat = resolveButtonMaterial(exit.material?.let(ctx::parse), Material.RED_CONCRETE)
                    inv.setItem(footerBase + 4, displayStack(mat, ctx.component(exit.label), exit.tooltip?.split('\n')?.map(ctx::component).orEmpty()))
                    holder.slotActions[footerBase + 4] = SlotAction.SubmitButton(exit, DialogPlanner.shouldValidate(exit, false), isClose = true)
                } else {
                    inv.setItem(footerBase + 4, displayStack(Material.BARRIER, ctx.component("&cClose"), emptyList()))
                    holder.slotActions[footerBase + 4] = SlotAction.Dismiss
                }
            }
            DialogMenu.Kind.AUTO -> Unit
        }
    }

    /** Handles a click inside a [FallbackHolder] chest inventory (already cancelled by [MenuListener]). */
    fun handleClick(event: InventoryClickEvent, holder: FallbackHolder) {
        val player = event.whoClicked as? Player ?: return
        if (active[player.uniqueId] !== holder) return
        if (event.clickedInventory !== holder.backing) return
        if (event.click !in MenuClicks.HANDLED_CLICKS) return
        if (!plugin.menus.allowClick(player)) return
        val action = holder.slotActions[event.slot] ?: return

        when (action) {
            is SlotAction.TurnPage -> {
                holder.page += action.delta
                draw(holder)
            }
            is SlotAction.Dismiss -> {
                close(player)
                plugin.actions.run(holder.target.menu.onClose, holder.opened)
            }
            is SlotAction.OpenMenu -> {
                holder.closing = true
                active.remove(player.uniqueId, holder)
                plugin.menus.open(player, action.menuName)
            }
            is SlotAction.OpenUrl -> {
                close(player)
                player.sendMessage(Component.text(action.url, NamedTextColor.AQUA).clickEvent(ClickEvent.openUrl(action.url)))
            }
            is SlotAction.FlipToggle -> {
                val now = !DialogValues.parseToggle(action.field, holder.drafts[action.field.id])
                holder.drafts[action.field.id] = if (now) action.field.onTrue else action.field.onFalse
                holder.error = null
                draw(holder)
            }
            is SlotAction.StepRange -> {
                val delta = when (event.click) {
                    ClickType.LEFT -> 1
                    ClickType.RIGHT -> -1
                    ClickType.SHIFT_LEFT -> 5
                    ClickType.SHIFT_RIGHT -> -5
                    else -> 1
                }
                holder.drafts[action.field.id] = DialogValues.stepNumber(action.field, holder.drafts[action.field.id], delta)
                holder.error = null
                draw(holder)
            }
            is SlotAction.CycleOption -> {
                val opts = action.field.options
                val currentId = holder.drafts[action.field.id]
                val idx = opts.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: DialogValues.initialOptionIndex(action.field)
                val step = if (event.click == ClickType.RIGHT || event.click == ClickType.SHIFT_RIGHT) -1 else 1
                val next = (idx + step + opts.size) % opts.size
                holder.drafts[action.field.id] = opts[next].id
                holder.error = null
                draw(holder)
            }
            is SlotAction.EditText -> {
                openFieldTextEditor(player, holder, action.field)
            }
            is SlotAction.SubmitButton -> {
                submitHolder(player, holder, action.button, action.validate, action.isClose)
            }
        }
    }

    /** Handles [InventoryCloseEvent] for a [FallbackHolder]. */
    fun handleClose(player: Player, holder: FallbackHolder) {
        if (holder.awaitingTextEdit) return
        if (!active.remove(player.uniqueId, holder)) return
        if (holder.closing) return
        holder.closing = true
        if (!player.isOnline || !player.isConnected || player.isDead || holder.target.menu.onClose.isEmpty()) return
        player.scheduler.run(plugin, {
            if (!player.isOnline || !player.isConnected || player.isDead) return@run
            plugin.actions.run(holder.target.menu.onClose, holder.opened)
        }, null)
    }

    private fun openFieldTextEditor(player: Player, holder: FallbackHolder, field: DialogInputField.Text) {
        holder.awaitingTextEdit = true
        val channel = if (holder.dialog.fallback == DialogMenu.FallbackMode.CHAT) Prompt.Channel.CHAT else Prompt.Channel.ANVIL
        val current = holder.drafts[field.id].orEmpty()
        val prompt = Prompt(
            ctx = holder.opened,
            then = emptyList(),
            cancelled = emptyList(),
            cancelWord = "Cancel",
            match = field.match?.let(::Regex),
            invalid = field.invalid,
            channel = channel,
            title = field.label,
            initial = current,
            submit = "Save",
            maxLength = field.maxLength,
            sourceMenu = holder.target.menu,
            onAccept = { _, reply ->
                holder.drafts[field.id] = reply
                holder.error = null
                openHolder(player, holder, runOnOpen = false)
            },
            onDismiss = { _ ->
                openHolder(player, holder, runOnOpen = false)
            },
        )
        player.closeInventory()
        plugin.inputs.ask(prompt)
        if (channel == Prompt.Channel.CHAT) {
            player.sendMessage(holder.opened.component(field.label))
        } else {
            player.scheduler.runDelayed(plugin, {
                if (player.isOnline && plugin.inputs.waiting(prompt)) plugin.anvils.show(prompt)
            }, null, 1)
        }
        val timeout = holder.dialog.timeout ?: 30.seconds
        val ticks = (timeout.inWholeMilliseconds / 50).coerceAtLeast(1)
        player.scheduler.runDelayed(plugin, { plugin.inputs.expire(prompt) }, null, ticks)
    }

    private fun submitHolder(player: Player, holder: FallbackHolder, button: DialogButton, validate: Boolean, isClose: Boolean) {
        val ctx = holder.opened
        val menu = holder.target.menu
        val visibleInputs = holder.dialog.inputs.filter { it.view.passes(ctx, run = false) }
        val bound = if (visibleInputs.isEmpty()) {
            DialogValues.Result.Valid(emptyMap())
        } else {
            DialogValues.bind(
                fields = visibleInputs,
                rawById = holder.drafts,
                parse = ctx::parse,
                messages = plugin.messageConfig.data.input,
                filler = plugin.filler,
                validate = validate,
            )
        }
        when (bound) {
            is DialogValues.Result.Invalid -> {
                holder.error = bound.error
                draw(holder)
            }
            is DialogValues.Result.Valid -> {
                val stayOpen = holder.dialog.afterAction == DialogMenu.AfterAction.NONE && !isClose
                if (!stayOpen) {
                    holder.closing = true
                    active.remove(player.uniqueId, holder)
                    player.closeInventory()
                }
                if (!menu.open.passes(ctx, run = false)) {
                    menu.open?.let { plugin.actions.run(it.deny, ctx) }
                    return
                }
                val actionCtx = ctx.with(bound.scope)
                if (button.view.stillHolds(ctx) && button.require.passes(actionCtx, run = true)) {
                    button.click?.let { DialogMenus.runStaticAction(plugin, actionCtx, it) }
                    plugin.actions.run(button.actions, actionCtx)
                }
                if (isClose) plugin.actions.run(menu.onClose, ctx)
            }
        }
    }

    private fun resolveButtonMaterial(spec: String?, fallback: Material): Material {
        if (spec.isNullOrBlank()) return fallback
        return ItemFactory.material(spec) ?: fallback
    }

    private fun displayStack(material: Material, name: Component, lore: List<Component>): ItemStack {
        val stack = ItemStack(material)
        stack.editMeta { meta ->
            meta.displayName(name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
            if (lore.isNotEmpty()) {
                meta.lore(lore.map { it.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE) })
            }
        }
        return MenuClicks.markDisplayItem(stack)
    }
}
