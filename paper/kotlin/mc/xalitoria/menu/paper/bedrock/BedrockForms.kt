package mc.xalitoria.menu.paper.bedrock

import com.xalitoria.util.message.PLAIN
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.DialogMenus
import mc.xalitoria.menu.paper.runtime.DialogPlanner
import mc.xalitoria.menu.paper.runtime.DialogValues
import mc.xalitoria.menu.paper.runtime.LoadedMenu
import mc.xalitoria.menu.paper.runtime.Prompt
import mc.xalitoria.menu.paper.runtime.layoutPage
import mc.xalitoria.menu.paper.runtime.passes
import mc.xalitoria.menu.paper.runtime.stillHolds
import mc.xalitoria.menu.paper.runtime.stillPicksItem
import mc.xalitoria.menu.paper.util.bedrockText
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.xalitoria.menu.model.BedrockButton
import net.xalitoria.menu.model.BedrockField
import net.xalitoria.menu.model.BedrockMenu
import net.xalitoria.menu.model.DialogBodyElement
import net.xalitoria.menu.model.DialogButton
import net.xalitoria.menu.model.DialogInputField
import net.xalitoria.menu.model.DialogMenu
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates native Bedrock Cumulus forms for menus, multi-click action pickers and `input` text prompts.
 *
 * Cumulus callbacks run on Geyser/Floodgate network threads, so every callback dispatches back onto the player's
 * Folia region thread via `player.scheduler.run` before evaluating gates or running actions.
 */
class BedrockForms(private val plugin: XaliMenu, val bridge: BedrockBridge?) {
    /** Active Bedrock menu form session for one player, used for pagination, refresh and `/xmenu inspect`. */
    class Session(
        val name: String,
        val target: LoadedMenu,
        val opened: Context,
        val presentation: Presentation,
        val mappedDialog: DialogMenu? = null,
        var page: Int = 0,
        @Volatile var pageValues: Map<String, String> = emptyMap(),
        @Volatile var draftValues: Map<String, String> = emptyMap(),
        var sendCount: Int = 0,
    )

    private val sessions = ConcurrentHashMap<UUID, Session>()

    val available: Boolean get() = bridge != null

    val name: String? get() = bridge?.name

    fun session(player: Player): Session? = sessions[player.uniqueId]

    fun left(player: Player) {
        sessions.remove(player.uniqueId)
    }

    fun close(player: Player) {
        sessions.remove(player.uniqueId)
        bridge?.closeForm(player)
    }

    fun closeAll() {
        for (id in sessions.keys.toList()) {
            sessions.remove(id)
            plugin.server.getPlayer(id)?.let { try { bridge?.closeForm(it) } catch (_: Throwable) {} }
        }
    }

    /** Re-opens the active Bedrock form for [player] so updated placeholders or gates take effect. */
    fun refresh(player: Player) {
        val current = sessions[player.uniqueId] ?: return
        showMenu(player, current, runOnOpen = false)
    }

    /** Turns the page of an active paged Bedrock form for [player]. */
    fun turn(player: Player, relative: Boolean, value: Int) {
        val current = sessions[player.uniqueId] ?: return
        if (current.target.menu.pages == null) return
        val next = if (relative) current.page.toLong() + value else value.toLong() - 1
        current.page = next.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        showMenu(player, current, runOnOpen = false)
    }

    /**
     * Opens [target] as a Bedrock form ([presentation]: `SimpleForm`, `ModalForm` or `CustomForm`).
     * Returns false if no Bedrock bridge is available or sending the form failed.
     */
    fun open(player: Player, target: LoadedMenu, ctx: Context, presentation: Presentation): Boolean {
        if (bridge == null) return false
        val session = Session(target.name, target, ctx, presentation)
        sessions[player.uniqueId] = session
        return showMenu(player, session, runOnOpen = true)
    }

    /**
     * Opens [target]'s [dialog] automatically mapped onto a native Bedrock Cumulus form ([presentation]).
     * Returns false if no Bedrock bridge is available or sending the form failed.
     */
    fun openMappedDialog(player: Player, target: LoadedMenu, dialog: DialogMenu, ctx: Context, presentation: Presentation): Boolean {
        if (bridge == null) return false
        val session = Session(target.name, target, ctx, presentation, mappedDialog = dialog)
        sessions[player.uniqueId] = session
        return showMenu(player, session, runOnOpen = true)
    }

    private fun showMenu(player: Player, session: Session, runOnOpen: Boolean): Boolean {
        val dialog = session.mappedDialog
        val sent = if (dialog != null) {
            when (session.presentation) {
                Presentation.SimpleForm -> showMappedSimple(player, session, dialog)
                Presentation.ModalForm -> showMappedModal(player, session, dialog)
                Presentation.CustomForm -> showMappedCustom(player, session, dialog, error = null)
                else -> false
            }
        } else {
            when (session.presentation) {
                Presentation.SimpleForm -> showSimple(player, session)
                Presentation.ModalForm -> showModal(player, session)
                Presentation.CustomForm -> showCustom(player, session)
                else -> false
            }
        }
        if (!sent) {
            sessions.remove(player.uniqueId, session)
            return false
        }
        session.sendCount++
        if (runOnOpen) {
            val suffix = if (dialog != null) " mapped from dialog" else ""
            debug("{0} opened {1} (Bedrock {2}{3})", player.name, session.name, session.presentation::class.simpleName, suffix)
            plugin.actions.run(session.target.menu.onOpen, session.opened.with(session.pageValues))
        }
        return true
    }

    /** One clickable entry rendered in a Bedrock SimpleForm. */
    private sealed interface Entry {
        val spec: SimpleButtonSpec

        data class Explicit(override val spec: SimpleButtonSpec, val button: BedrockButton, val ctx: Context) : Entry
        data class MenuItem(
            override val spec: SimpleButtonSpec,
            val item: Item,
            val ctx: Context,
            val candidates: List<Pair<String, Item>>? = null,
        ) : Entry
        data class TurnPage(override val spec: SimpleButtonSpec, val delta: Int) : Entry
    }

    private fun showSimple(player: Player, session: Session): Boolean {
        val bridge = bridge ?: return false
        val menu = session.target.menu
        val cfg = menu.bedrock ?: BedrockMenu()
        val defaults = plugin.config.data.bedrock
        val iconTemplate = defaults.iconUrl
        val stripPua = defaults.stripPrivateUseTitle

        var pageCtx = session.opened
        val entries = mutableListOf<Entry>()

        if (cfg.buttons.isNotEmpty()) {
            for (button in cfg.buttons) {
                if (!button.view.passes(pageCtx, run = false)) continue
                val label = pageCtx.bedrockText(button.text, stripPua)
                val icon = BedrockIcons.resolve(null, button.image?.let(pageCtx::parse), iconTemplate)
                entries += Entry.Explicit(SimpleButtonSpec(label, icon), button, pageCtx)
            }
        } else {
            val paged = menu.pages
            var hasPrev = false
            var hasNext = false
            val seen = Collections.newSetFromMap(IdentityHashMap<Item, Boolean>())
            val pagedSlots = session.target.pagedSlots.toSet()

            if (paged != null) {
                val listed = runCatching { paged.catalog.elements(session.opened) }.getOrElse { emptyList() }
                val viewGate = paged.item?.view
                val listable: ((Map<String, String>) -> Boolean)? = viewGate?.let { gate -> { el -> gate.passes(session.opened.with(el), run = false) } }
                val layout = layoutPage(listed, session.target.pagedSlots, paged.sort, paged.descending, session.page, listable)
                session.page = layout.state.page
                session.pageValues = layout.state.values()
                pageCtx = session.opened.with(session.pageValues)
                hasPrev = layout.state.page > 0
                hasNext = layout.state.page + 1 < layout.state.pages

                if (layout.empty) {
                    paged.empty?.let { emptyItem ->
                        if (emptyItem.bedrock?.hidden != true) {
                            entries += entryForItem(emptyItem, pageCtx, cfg, iconTemplate, stripPua)
                        }
                    }
                } else {
                    val templates = session.target.pagedTemplates
                    for ([slot, element] in layout.placed) {
                        val elCtx = pageCtx.with(element)
                        val template = templates.getValue(slot)
                        if (template.bedrock?.hidden == true) continue
                        if (template !== paged.item && !template.view.passes(elCtx, run = false)) continue
                        entries += entryForItem(template, elCtx, cfg, iconTemplate, stripPua)
                    }
                }
            }

            // Include non-paged menu items (skipping slots owned by paged elements and deduplicating multi-slot items).
            for (slot in session.target.bySlot.keys.sorted()) {
                if (slot in pagedSlots) continue
                val candidates = session.target.bySlot[slot] ?: continue
                val item = candidates.firstOrNull { it.second.view.passes(pageCtx, run = false) }?.second ?: continue
                if (!seen.add(item)) continue
                if (cfg.skipFillers && BedrockPlanner.isFiller(item)) continue
                if (item.bedrock?.hidden == true) continue
                entries += entryForItem(item, pageCtx, cfg, iconTemplate, stripPua, candidates)
            }

            // Include `inventory-slots` buttons too: Pocket UI skips inventory overlays, so exposing them in auto-forms
            // ensures navigation/utility buttons placed in the player's inventory rows remain reachable on mobile.
            for (slot in session.target.inventoryBySlot.keys.sorted()) {
                val candidates = session.target.inventoryBySlot[slot] ?: continue
                val item = candidates.firstOrNull { it.second.view.passes(pageCtx, run = false) }?.second ?: continue
                if (!seen.add(item)) continue
                if (cfg.skipFillers && BedrockPlanner.isFiller(item)) continue
                if (item.bedrock?.hidden == true) continue
                entries += entryForItem(item, pageCtx, cfg, iconTemplate, stripPua, candidates)
            }

            if (hasPrev) entries += Entry.TurnPage(SimpleButtonSpec(pageCtx.bedrockText(cfg.prevButton, stripPua), BedrockIcons.resolve("arrow", null, iconTemplate)), -1)
            if (hasNext) entries += Entry.TurnPage(SimpleButtonSpec(pageCtx.bedrockText(cfg.nextButton, stripPua), BedrockIcons.resolve("arrow", null, iconTemplate)), 1)
        }

        val title = pageCtx.bedrockText(cfg.title?.takeIf { it.isNotBlank() } ?: menu.title, stripPua)
        val content = if (cfg.content.isNotBlank()) pageCtx.bedrockText(cfg.content, stripPua) else ""
        val form = SimpleFormSpec(title, content, entries.map { it.spec })
        val answered = AtomicBoolean(false)

        return bridge.sendSimple(
            player = player,
            form = form,
            onSelect = { index ->
                if (!answered.compareAndSet(false, true)) return@sendSimple
                player.scheduler.run(plugin, {
                    if (sessions[player.uniqueId] !== session) return@run
                    if (!player.isOnline || player.isDead || !canClick(player) || plugin.menus.menu(session.name)?.menu != menu) {
                        sessions.remove(player.uniqueId, session)
                        return@run
                    }
                    val entry = entries.getOrNull(index)
                    if (entry == null) {
                        sessions.remove(player.uniqueId, session)
                        return@run
                    }
                    when (entry) {
                        is Entry.TurnPage -> turn(player, relative = true, value = entry.delta)
                        is Entry.Explicit -> {
                            sessions.remove(player.uniqueId, session)
                            if (!canSubmitCustom(menu, entry.ctx)) {
                                menu.open?.let { plugin.actions.run(it.deny, entry.ctx) }
                                return@run
                            }
                            // A form can be answered long after it was sent: what showed the button must still hold.
                            if (entry.button.view.stillHolds(entry.ctx) && entry.button.require.passes(entry.ctx, run = true)) {
                                plugin.actions.run(entry.button.actions, entry.ctx)
                            }
                        }
                        is Entry.MenuItem -> {
                            if (!canSubmitCustom(menu, entry.ctx)) {
                                sessions.remove(player.uniqueId, session)
                                menu.open?.let { plugin.actions.run(it.deny, entry.ctx) }
                                return@run
                            }
                            val stillShown = if (entry.candidates != null) stillPicksItem(entry.candidates, entry.item, entry.ctx)
                            else entry.item === menu.pages?.empty || entry.item.view.stillHolds(entry.ctx)
                            if (!stillShown) {
                                showMenu(player, session, runOnOpen = false)
                                return@run
                            }
                            val choices = BedrockPlanner.choicesFor(entry.item)
                            if (choices.isEmpty()) {
                                sessions.remove(player.uniqueId, session)
                            } else if (choices.size == 1 || !cfg.actionPicker) {
                                val chosen = choices.first()
                                // Keep session alive while actions run so nested Page/Refresh actions work; drop if no form was re-sent.
                                val sentBefore = session.sendCount
                                try {
                                    if (chosen.handler.require.passes(entry.ctx, run = true)) {
                                        plugin.actions.run(chosen.handler.actions, entry.ctx)
                                    }
                                } finally {
                                    if (session.sendCount == sentBefore) sessions.remove(player.uniqueId, session)
                                }
                            } else {
                                sessions.remove(player.uniqueId, session)
                                showActionPicker(player, entry.item, entry.ctx, choices, entry.candidates)
                            }
                        }
                    }
                }, null)
            },
            onClose = {
                if (!answered.compareAndSet(false, true)) return@sendSimple
                player.scheduler.run(plugin, {
                    if (sessions.remove(player.uniqueId, session) && player.isOnline && player.isConnected && !player.isDead && plugin.menus.menu(session.name)?.menu == menu) {
                        plugin.actions.run(cfg.onClose, pageCtx)
                        plugin.actions.run(menu.onClose, pageCtx)
                    }
                }, null)
            },
        )
    }

    private fun entryForItem(
        item: Item,
        ctx: Context,
        cfg: BedrockMenu,
        iconTemplate: String,
        stripPua: Boolean,
        candidates: List<Pair<String, Item>>? = null,
    ): Entry.MenuItem {
        val rawOverride = item.bedrock?.text?.let { ctx.bedrockText(it, stripPua) }
        val rawName = item.name?.let { ctx.bedrockText(it, stripPua) }
        // Strip Java PUA glyphs before selecting the first non-blank lore line so a glyph-only divider does not hide the subtitle.
        val firstLore = item.lore.asSequence().map { ctx.bedrockText(it, stripPua) }.firstOrNull { it.isNotBlank() }
        val material = ctx.parse(item.material)
        val label = BedrockPlanner.buttonLabel(rawOverride, rawName, material, firstLore, cfg.includeLore)
        val icon = BedrockIcons.resolve(material, item.bedrock?.image?.let(ctx::parse), iconTemplate)
        return Entry.MenuItem(SimpleButtonSpec(label, icon), item, ctx, candidates)
    }

    private fun showModal(player: Player, session: Session): Boolean {
        val bridge = bridge ?: return false
        val menu = session.target.menu
        val cfg = menu.bedrock ?: BedrockMenu()
        val ctx = session.opened
        val stripPua = plugin.config.data.bedrock.stripPrivateUseTitle

        val confirm = cfg.confirm
        val cancel = cfg.cancel
        val title = ctx.bedrockText(cfg.title?.takeIf { it.isNotBlank() } ?: menu.title, stripPua)
        val content = if (cfg.content.isNotBlank()) ctx.bedrockText(cfg.content, stripPua) else ""
        val form = ModalFormSpec(
            title = title,
            content = content,
            button1 = ctx.bedrockText(confirm?.text ?: "&aConfirm", stripPua),
            button2 = ctx.bedrockText(cancel?.text ?: "&cCancel", stripPua),
        )

        val answered = AtomicBoolean(false)
        return bridge.sendModal(
            player = player,
            form = form,
            onChoose = { first ->
                if (!answered.compareAndSet(false, true)) return@sendModal
                player.scheduler.run(plugin, {
                    if (!sessions.remove(player.uniqueId, session)) return@run
                    if (!player.isOnline || player.isDead || !canClick(player) || plugin.menus.menu(session.name)?.menu != menu) return@run
                    if (!canSubmitCustom(menu, ctx)) {
                        menu.open?.let { plugin.actions.run(it.deny, ctx) }
                        return@run
                    }
                    val choice = if (first) confirm else cancel
                    if (choice != null && choice.require.passes(ctx, run = true)) {
                        plugin.actions.run(choice.actions, ctx)
                    }
                }, null)
            },
            onClose = {
                if (!answered.compareAndSet(false, true)) return@sendModal
                player.scheduler.run(plugin, {
                    if (sessions.remove(player.uniqueId, session) && player.isOnline && player.isConnected && !player.isDead && plugin.menus.menu(session.name)?.menu == menu) {
                        plugin.actions.run(cfg.onClose, ctx)
                        plugin.actions.run(menu.onClose, ctx)
                    }
                }, null)
            },
        )
    }

    private fun showCustom(player: Player, session: Session): Boolean {
        val bridge = bridge ?: return false
        val menu = session.target.menu
        val cfg = menu.bedrock ?: BedrockMenu()
        val ctx = session.opened
        val stripPua = plugin.config.data.bedrock.stripPrivateUseTitle

        val specs = mutableListOf<CustomFieldSpec>()
        val bindings = mutableListOf<BedrockField>()
        for (field in cfg.fields) {
            when (field) {
                is BedrockField.Label -> specs += CustomFieldSpec.Label(ctx.bedrockText(field.text, stripPua))
                is BedrockField.Input -> {
                    specs += CustomFieldSpec.Input(
                        ctx.bedrockText(field.text, stripPua),
                        ctx.bedrockText(field.placeholder, stripPua),
                        ctx.parse(field.default),
                    )
                    bindings += field
                }
                is BedrockField.Toggle -> {
                    specs += CustomFieldSpec.Toggle(ctx.bedrockText(field.text, stripPua), field.default)
                    bindings += field
                }
                is BedrockField.Dropdown -> {
                    val options = field.options.map { ctx.bedrockText(it, stripPua) }
                    specs += CustomFieldSpec.Dropdown(ctx.bedrockText(field.text, stripPua), options, field.default.coerceIn(0, options.lastIndex))
                    bindings += field
                }
                is BedrockField.Slider -> {
                    val def = (field.default ?: field.min).coerceIn(field.min, field.max)
                    specs += CustomFieldSpec.Slider(ctx.bedrockText(field.text, stripPua), field.min, field.max, field.step, def)
                    bindings += field
                }
                is BedrockField.StepSlider -> {
                    val steps = field.steps.map { ctx.bedrockText(it, stripPua) }
                    specs += CustomFieldSpec.StepSlider(ctx.bedrockText(field.text, stripPua), steps, field.default.coerceIn(0, steps.lastIndex))
                    bindings += field
                }
            }
        }

        val title = ctx.bedrockText(cfg.title?.takeIf { it.isNotBlank() } ?: menu.title, stripPua)
        val answered = AtomicBoolean(false)
        return bridge.sendCustom(
            player = player,
            form = CustomFormSpec(title, specs),
            onSubmit = { rawValues ->
                if (!answered.compareAndSet(false, true)) return@sendCustom
                player.scheduler.run(plugin, {
                    if (!sessions.remove(player.uniqueId, session)) return@run
                    if (!player.isOnline || player.isDead || !canClick(player) || plugin.menus.menu(session.name)?.menu != menu) return@run
                    if (!canSubmitCustom(menu, ctx)) {
                        menu.open?.let { plugin.actions.run(it.deny, ctx) }
                        return@run
                    }
                    plugin.actions.run(cfg.onSubmit, ctx.with(bindCustomValues(bindings, rawValues, ctx::parse)))
                }, null)
            },
            onClose = {
                if (!answered.compareAndSet(false, true)) return@sendCustom
                player.scheduler.run(plugin, {
                    if (sessions.remove(player.uniqueId, session) && player.isOnline && player.isConnected && !player.isDead && plugin.menus.menu(session.name)?.menu == menu) {
                        plugin.actions.run(cfg.onClose, ctx)
                        plugin.actions.run(menu.onClose, ctx)
                    }
                }, null)
            },
        )
    }

    /** One clickable entry inside a Bedrock `SimpleForm` automatically mapped from a [DialogMenu]. */
    private sealed interface MappedEntry {
        val spec: SimpleButtonSpec

        data class Button(override val spec: SimpleButtonSpec, val button: DialogButton, val ctx: Context, val isClose: Boolean = false) : MappedEntry
        data class OpenMenu(override val spec: SimpleButtonSpec, val menuName: String) : MappedEntry
        data class OpenUrl(override val spec: SimpleButtonSpec, val url: String) : MappedEntry
        data class MenuItem(
            override val spec: SimpleButtonSpec,
            val item: Item,
            val ctx: Context,
            val candidates: List<Pair<String, Item>>? = null,
        ) : MappedEntry
        data class TurnPage(override val spec: SimpleButtonSpec, val delta: Int) : MappedEntry
    }

    private fun dialogBodyLines(dialog: DialogMenu, ctx: Context, stripPua: Boolean): List<String> = buildList {
        for (element in dialog.body) {
            when (element) {
                is DialogBodyElement.Text -> {
                    if (!element.view.passes(ctx, run = false)) continue
                    val text = ctx.bedrockText(element.text, stripPua)
                    if (text.isNotBlank()) add(text)
                }
                is DialogBodyElement.Item -> {
                    if (!element.view.passes(ctx, run = false)) continue
                    val name = element.item.name?.let { ctx.bedrockText(it, stripPua) }?.ifBlank { null }
                        ?: BedrockPlanner.humanMaterial(ctx.parse(element.item.material))
                    val desc = element.description?.let { ctx.bedrockText(it, stripPua) }?.ifBlank { null }
                    add(if (desc != null) "$name\n$desc" else name)
                }
            }
        }
    }

    private fun dialogTitle(dialog: DialogMenu, menu: Menu, ctx: Context, stripPua: Boolean): String =
        ctx.bedrockText(dialog.title?.takeIf { it.isNotBlank() } ?: menu.title, stripPua)

    private fun showMappedSimple(player: Player, session: Session, dialog: DialogMenu): Boolean {
        val bridge = bridge ?: return false
        val menu = session.target.menu
        val defaults = plugin.config.data.bedrock
        val iconTemplate = defaults.iconUrl
        val stripPua = defaults.stripPrivateUseTitle
        val hasItemsOrPages = menu.items.isNotEmpty() || menu.pages != null
        val kind = dialog.effectiveKind(hasItemsOrPages)
        var pageCtx = session.opened
        val entries = mutableListOf<MappedEntry>()

        fun addDialogButton(button: DialogButton, ctx: Context, isClose: Boolean = false) {
            val label = ctx.bedrockText(button.label, stripPua)
            val sub = button.tooltip?.let { ctx.bedrockText(it, stripPua) }?.ifBlank { null }
            val fullLabel = if (sub != null) "$label\n§r§7$sub" else label
            val icon = BedrockIcons.resolve(button.material?.let(ctx::parse), button.image?.let(ctx::parse), iconTemplate)
            entries += MappedEntry.Button(SimpleButtonSpec(fullLabel, icon), button, ctx, isClose)
        }

        when (kind) {
            DialogMenu.Kind.NOTICE -> {
                val btn = dialog.action ?: DialogButton(label = "Done", validate = false)
                if (btn.view.passes(pageCtx, run = false)) addDialogButton(btn, pageCtx, isClose = true)
            }
            DialogMenu.Kind.DIALOG_LIST -> {
                for (childName in dialog.dialogs) {
                    val child = plugin.menus.menu(childName) ?: continue
                    val raw = child.menu.dialog?.externalTitle?.takeIf { it.isNotBlank() }
                        ?: child.menu.dialog?.title?.takeIf { it.isNotBlank() }
                        ?: child.menu.title
                    val label = pageCtx.bedrockText(raw, stripPua)
                    entries += MappedEntry.OpenMenu(SimpleButtonSpec(label, BedrockIcons.resolve("book", null, iconTemplate)), child.name)
                }
                dialog.exit?.takeIf { it.view.passes(pageCtx, run = false) }?.let { addDialogButton(it, pageCtx, isClose = true) }
            }
            DialogMenu.Kind.SERVER_LINKS -> {
                for (link in Bukkit.getServer().serverLinks.links) {
                    val label = link.type?.name?.lowercase()?.replace('_', ' ')?.replaceFirstChar { it.uppercaseChar() }
                        ?: PLAIN.serialize(link.displayName()).ifBlank { link.url.toString() }
                    entries += MappedEntry.OpenUrl(
                        SimpleButtonSpec("$label\n§r§7${link.url}", BedrockIcons.resolve("paper", null, iconTemplate)),
                        link.url.toString(),
                    )
                }
                dialog.exit?.takeIf { it.view.passes(pageCtx, run = false) }?.let { addDialogButton(it, pageCtx, isClose = true) }
            }
            else -> {
                if (dialog.buttons.isNotEmpty()) {
                    for (btn in dialog.buttons) {
                        if (!btn.view.passes(pageCtx, run = false)) continue
                        addDialogButton(btn, pageCtx)
                    }
                } else if (hasItemsOrPages) {
                    val autoCfg = BedrockMenu(skipFillers = dialog.skipFillers, prevButton = dialog.prevButton, nextButton = dialog.nextButton)
                    val paged = menu.pages
                    var hasPrev = false
                    var hasNext = false
                    val seen = Collections.newSetFromMap(IdentityHashMap<Item, Boolean>())
                    val pagedSlots = session.target.pagedSlots.toSet()

                    if (paged != null) {
                        val listed = runCatching { paged.catalog.elements(session.opened) }.getOrElse { emptyList() }
                        val viewGate = paged.item?.view
                        val listable: ((Map<String, String>) -> Boolean)? = viewGate?.let { gate -> { el -> gate.passes(session.opened.with(el), run = false) } }
                        val layout = layoutPage(listed, session.target.pagedSlots, paged.sort, paged.descending, session.page, listable)
                        session.page = layout.state.page
                        session.pageValues = layout.state.values()
                        pageCtx = session.opened.with(session.pageValues)
                        hasPrev = layout.state.page > 0
                        hasNext = layout.state.page + 1 < layout.state.pages

                        if (layout.empty) {
                            paged.empty?.let {
                                val built = entryForItem(it, pageCtx, autoCfg, iconTemplate, stripPua)
                                entries += MappedEntry.MenuItem(built.spec, built.item, built.ctx, built.candidates)
                            }
                        } else {
                            val templates = session.target.pagedTemplates
                            for ([slot, element] in layout.placed) {
                                val elCtx = pageCtx.with(element)
                                val template = templates.getValue(slot)
                                if (template !== paged.item && !template.view.passes(elCtx, run = false)) continue
                                val built = entryForItem(template, elCtx, autoCfg, iconTemplate, stripPua)
                                entries += MappedEntry.MenuItem(built.spec, built.item, built.ctx, built.candidates)
                            }
                        }
                    }

                    for (slot in session.target.bySlot.keys.sorted()) {
                        if (slot in pagedSlots) continue
                        val candidates = session.target.bySlot[slot] ?: continue
                        val item = candidates.firstOrNull { it.second.view.passes(pageCtx, run = false) }?.second ?: continue
                        if (!seen.add(item)) continue
                        if (dialog.skipFillers && BedrockPlanner.isFiller(item)) continue
                        val built = entryForItem(item, pageCtx, autoCfg, iconTemplate, stripPua, candidates)
                        entries += MappedEntry.MenuItem(built.spec, built.item, built.ctx, built.candidates)
                    }
                    if (hasPrev) entries += MappedEntry.TurnPage(SimpleButtonSpec(pageCtx.bedrockText(dialog.prevButton, stripPua), BedrockIcons.resolve("arrow", null, iconTemplate)), -1)
                    if (hasNext) entries += MappedEntry.TurnPage(SimpleButtonSpec(pageCtx.bedrockText(dialog.nextButton, stripPua), BedrockIcons.resolve("arrow", null, iconTemplate)), 1)
                }
                dialog.exit?.takeIf { it.view.passes(pageCtx, run = false) }?.let { addDialogButton(it, pageCtx, isClose = true) }
            }
        }

        val title = dialogTitle(dialog, menu, pageCtx, stripPua)
        val content = dialogBodyLines(dialog, pageCtx, stripPua).joinToString("\n\n")
        val form = SimpleFormSpec(title, content, entries.map { it.spec })
        val answered = AtomicBoolean(false)

        return bridge.sendSimple(
            player = player,
            form = form,
            onSelect = { index ->
                if (!answered.compareAndSet(false, true)) return@sendSimple
                player.scheduler.run(plugin, {
                    if (sessions[player.uniqueId] !== session) return@run
                    if (!player.isOnline || player.isDead || !canClick(player) || plugin.menus.menu(session.name)?.menu != menu) {
                        sessions.remove(player.uniqueId, session)
                        return@run
                    }
                    val entry = entries.getOrNull(index)
                    if (entry == null) {
                        sessions.remove(player.uniqueId, session)
                        return@run
                    }
                    when (entry) {
                        is MappedEntry.TurnPage -> turn(player, relative = true, value = entry.delta)
                        is MappedEntry.OpenMenu -> {
                            sessions.remove(player.uniqueId, session)
                            if (!canSubmitCustom(menu, pageCtx)) {
                                menu.open?.let { plugin.actions.run(it.deny, pageCtx) }
                                return@run
                            }
                            plugin.menus.open(player, entry.menuName)
                        }
                        is MappedEntry.OpenUrl -> {
                            sessions.remove(player.uniqueId, session)
                            if (!canSubmitCustom(menu, pageCtx)) {
                                menu.open?.let { plugin.actions.run(it.deny, pageCtx) }
                                return@run
                            }
                            player.sendMessage(Component.text(entry.url, NamedTextColor.AQUA).clickEvent(ClickEvent.openUrl(entry.url)))
                        }
                        is MappedEntry.Button -> {
                            sessions.remove(player.uniqueId, session)
                            if (!menu.open.passes(entry.ctx, run = false)) {
                                menu.open?.let { plugin.actions.run(it.deny, entry.ctx) }
                                return@run
                            }
                            if (entry.button.view.stillHolds(entry.ctx) && entry.button.require.passes(entry.ctx, run = true)) {
                                entry.button.click?.let { DialogMenus.runStaticAction(plugin, entry.ctx, it) }
                                plugin.actions.run(entry.button.actions, entry.ctx)
                            }
                            if (entry.isClose) plugin.actions.run(menu.onClose, pageCtx)
                        }
                        is MappedEntry.MenuItem -> {
                            if (!canSubmitCustom(menu, entry.ctx)) {
                                sessions.remove(player.uniqueId, session)
                                menu.open?.let { plugin.actions.run(it.deny, entry.ctx) }
                                return@run
                            }
                            val stillShown = if (entry.candidates != null) stillPicksItem(entry.candidates, entry.item, entry.ctx)
                            else entry.item === menu.pages?.empty || entry.item.view.stillHolds(entry.ctx)
                            if (!stillShown) {
                                showMenu(player, session, runOnOpen = false)
                                return@run
                            }
                            val choices = BedrockPlanner.choicesFor(entry.item)
                            if (choices.isEmpty()) {
                                sessions.remove(player.uniqueId, session)
                            } else if (choices.size == 1) {
                                val chosen = choices.first()
                                val sentBefore = session.sendCount
                                try {
                                    if (chosen.handler.require.passes(entry.ctx, run = true)) {
                                        plugin.actions.run(chosen.handler.actions, entry.ctx)
                                    }
                                } finally {
                                    if (session.sendCount == sentBefore) sessions.remove(player.uniqueId, session)
                                }
                            } else {
                                sessions.remove(player.uniqueId, session)
                                showActionPicker(player, entry.item, entry.ctx, choices, entry.candidates)
                            }
                        }
                    }
                }, null)
            },
            onClose = {
                if (!answered.compareAndSet(false, true)) return@sendSimple
                player.scheduler.run(plugin, {
                    if (sessions.remove(player.uniqueId, session) && player.isOnline && player.isConnected && !player.isDead && plugin.menus.menu(session.name)?.menu == menu) {
                        plugin.actions.run(menu.onClose, pageCtx)
                    }
                }, null)
            },
        )
    }

    private fun showMappedModal(player: Player, session: Session, dialog: DialogMenu): Boolean {
        val bridge = bridge ?: return false
        val menu = session.target.menu
        val ctx = session.opened
        val stripPua = plugin.config.data.bedrock.stripPrivateUseTitle

        val confirm = dialog.confirm
        val cancel = dialog.cancel
        val title = dialogTitle(dialog, menu, ctx, stripPua)
        val content = dialogBodyLines(dialog, ctx, stripPua).joinToString("\n\n")
        val form = ModalFormSpec(
            title = title,
            content = content,
            button1 = ctx.bedrockText(confirm?.label ?: "&aConfirm", stripPua),
            button2 = ctx.bedrockText(cancel?.label ?: "&cCancel", stripPua),
        )
        val answered = AtomicBoolean(false)
        return bridge.sendModal(
            player = player,
            form = form,
            onChoose = { first ->
                if (!answered.compareAndSet(false, true)) return@sendModal
                player.scheduler.run(plugin, {
                    if (!sessions.remove(player.uniqueId, session)) return@run
                    if (!player.isOnline || player.isDead || !canClick(player) || plugin.menus.menu(session.name)?.menu != menu) return@run
                    if (!menu.open.passes(ctx, run = false)) {
                        menu.open?.let { plugin.actions.run(it.deny, ctx) }
                        return@run
                    }
                    val chosen = if (first) confirm else cancel
                    if (chosen != null && chosen.view.stillHolds(ctx) && chosen.require.passes(ctx, run = true)) {
                        chosen.click?.let { DialogMenus.runStaticAction(plugin, ctx, it) }
                        plugin.actions.run(chosen.actions, ctx)
                    }
                    if (!first) plugin.actions.run(menu.onClose, ctx)
                }, null)
            },
            onClose = {
                if (!answered.compareAndSet(false, true)) return@sendModal
                player.scheduler.run(plugin, {
                    if (sessions.remove(player.uniqueId, session) && player.isOnline && player.isConnected && !player.isDead && plugin.menus.menu(session.name)?.menu == menu) {
                        plugin.actions.run(menu.onClose, ctx)
                    }
                }, null)
            },
        )
    }

    private fun showMappedCustom(player: Player, session: Session, dialog: DialogMenu, error: String?): Boolean {
        val bridge = bridge ?: return false
        val menu = session.target.menu
        val ctx = session.opened
        val stripPua = plugin.config.data.bedrock.stripPrivateUseTitle
        val hasItemsOrPages = menu.items.isNotEmpty() || menu.pages != null
        val kind = dialog.effectiveKind(hasItemsOrPages)

        val specs = mutableListOf<CustomFieldSpec>()
        val bindings = mutableListOf<DialogInputField>()

        if (!error.isNullOrBlank()) specs += CustomFieldSpec.Label("§c${ctx.bedrockText(error, stripPua)}")
        for (line in dialogBodyLines(dialog, ctx, stripPua)) specs += CustomFieldSpec.Label(line)
        for (field in dialog.inputs) {
            if (!field.view.passes(ctx, run = false)) continue
            when (field) {
                is DialogInputField.Text -> {
                    val init = (session.draftValues[field.id] ?: ctx.parse(field.initial)).take(field.maxLength)
                    specs += CustomFieldSpec.Input(
                        ctx.bedrockText(field.label, stripPua),
                        ctx.bedrockText(field.placeholder, stripPua),
                        init,
                    )
                    bindings += field
                }
                is DialogInputField.Toggle -> {
                    val checked = session.draftValues[field.id]?.let { DialogValues.parseToggle(field, it) } ?: field.initial
                    specs += CustomFieldSpec.Toggle(ctx.bedrockText(field.label, stripPua), checked)
                    bindings += field
                }
                is DialogInputField.NumberRange -> {
                    val def = session.draftValues[field.id]?.toFloatOrNull()?.coerceIn(field.start, field.end)
                        ?: DialogValues.defaultNumber(field)
                    val step = (field.step ?: 1f).coerceAtLeast(0.01f)
                    specs += CustomFieldSpec.Slider(ctx.bedrockText(field.label, stripPua), field.start, field.end, step, def)
                    bindings += field
                }
                is DialogInputField.SingleOption -> {
                    val options = field.options.map { ctx.bedrockText(it.display ?: it.id, stripPua) }
                    val idx = session.draftValues[field.id]?.let { id -> field.options.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
                        ?: DialogValues.initialOptionIndex(field)
                    specs += CustomFieldSpec.Dropdown(ctx.bedrockText(field.label, stripPua), options, idx.coerceIn(0, options.lastIndex))
                    bindings += field
                }
            }
        }

        // If a MULTI_ACTION dialog with inputs has multiple visible buttons, append a button picker dropdown.
        val multiButtons: List<DialogButton> = if (kind == DialogMenu.Kind.MULTI_ACTION) {
            dialog.buttons.filter { it.view.passes(ctx, run = false) }
        } else []
        val hasActionPicker = multiButtons.size > 1
        if (hasActionPicker) specs += CustomFieldSpec.Dropdown("Action", multiButtons.map { ctx.bedrockText(it.label, stripPua) }, 0)

        val title = dialogTitle(dialog, menu, ctx, stripPua)
        val answered = AtomicBoolean(false)
        return bridge.sendCustom(
            player = player,
            form = CustomFormSpec(title, specs),
            onSubmit = { rawValues ->
                if (!answered.compareAndSet(false, true)) return@sendCustom
                player.scheduler.run(plugin, {
                    if (sessions[player.uniqueId] !== session) return@run
                    if (!player.isOnline || player.isDead || !canClick(player) || plugin.menus.menu(session.name)?.menu != menu) {
                        sessions.remove(player.uniqueId, session)
                        return@run
                    }
                    val chosenButton = when {
                        hasActionPicker -> {
                            val idx = rawValues.getOrNull(bindings.size)?.toIntOrNull()?.coerceIn(0, multiButtons.lastIndex) ?: 0
                            multiButtons[idx]
                        }
                        multiButtons.size == 1 -> multiButtons.first()
                        else -> DialogPlanner.primarySubmitButton(dialog, hasItemsOrPages)
                    }
                    val rawById = LinkedHashMap<String, String?>(bindings.size)
                    bindings.forEachIndexed { i, field -> rawById[field.id] = rawValues.getOrNull(i) }
                    val bound = DialogValues.bind(
                        fields = bindings,
                        rawById = rawById,
                        parse = ctx::parse,
                        messages = plugin.messageConfig.data.input,
                        filler = plugin.filler,
                        validate = DialogPlanner.shouldValidate(chosenButton, true),
                        optionByIndex = true,
                    )
                    when (bound) {
                        is DialogValues.Result.Invalid -> {
                            session.draftValues = bound.drafts
                            showMappedCustom(player, session, dialog, error = bound.error)
                        }
                        is DialogValues.Result.Valid -> {
                            sessions.remove(player.uniqueId, session)
                            if (!canSubmitCustom(menu, ctx)) {
                                menu.open?.let { plugin.actions.run(it.deny, ctx) }
                                return@run
                            }
                            val actionCtx = ctx.with(bound.scope)
                            if (chosenButton != null && chosenButton.view.stillHolds(ctx) && chosenButton.require.passes(actionCtx, run = true)) {
                                chosenButton.click?.let { DialogMenus.runStaticAction(plugin, actionCtx, it) }
                                plugin.actions.run(chosenButton.actions, actionCtx)
                            }
                        }
                    }
                }, null)
            },
            onClose = {
                if (!answered.compareAndSet(false, true)) return@sendCustom
                player.scheduler.run(plugin, {
                    if (sessions.remove(player.uniqueId, session) && player.isOnline && player.isConnected && !player.isDead && plugin.menus.menu(session.name)?.menu == menu) {
                        val cancelBtn = DialogPlanner.cancelButton(dialog, hasItemsOrPages)
                        if (cancelBtn != null && cancelBtn.view.stillHolds(ctx) && cancelBtn.require.passes(ctx, run = true)) {
                            cancelBtn.click?.let { DialogMenus.runStaticAction(plugin, ctx, it) }
                            plugin.actions.run(cancelBtn.actions, ctx)
                        }
                        plugin.actions.run(menu.onClose, ctx)
                    }
                }, null)
            },
        )
    }

    /**
     * Opens a follow-up SimpleForm letting a Bedrock player pick among multiple click handlers on [item]
     * (for example, `Left click` to buy vs `Right click` to sell).
     */
    fun showActionPicker(
        player: Player,
        item: Item,
        ctx: Context,
        choices: List<ClickChoice>,
        candidates: List<Pair<String, Item>>? = null,
    ): Boolean {
        val bridge = bridge ?: return false
        val stripPua = plugin.config.data.bedrock.stripPrivateUseTitle
        val title = item.name?.let { ctx.bedrockText(it, stripPua) }?.ifBlank { null } ?: BedrockPlanner.humanMaterial(ctx.parse(item.material))
        val body = item.lore.joinToString("\n") { ctx.bedrockText(it, stripPua) }
        val buttons = choices.map { SimpleButtonSpec(ctx.bedrockText(it.label, stripPua)) }
        val from = ctx.menu?.let { plugin.menus.menu(it) }?.menu
        val handled = AtomicBoolean(false)
        return bridge.sendSimple(
            player = player,
            form = SimpleFormSpec(title, body, buttons),
            onSelect = { index ->
                if (!handled.compareAndSet(false, true)) return@sendSimple
                player.scheduler.run(plugin, {
                    if (!player.isOnline || player.isDead || !canClick(player)) return@run
                    val chosen = choices.getOrNull(index) ?: return@run
                    // The menu must still be loaded as it was when the picker was sent, and the slot must still show this item.
                    if (from == null || ctx.menu.let { plugin.menus.menu(it) }?.menu != from) return@run
                    val stillShown = if (candidates != null) stillPicksItem(candidates, item, ctx)
                    else item === from.pages?.empty || item.view.stillHolds(ctx)
                    if (!stillShown) return@run
                    if (chosen.handler.require.passes(ctx, run = true)) {
                        plugin.actions.run(chosen.handler.actions, ctx)
                    }
                }, null)
            },
            onClose = { handled.set(true) },
        )
    }

    /**
     * Shows a native Bedrock `CustomForm` for an `input` action [prompt], with optional validation [error] above the
     * text field and [initial] pre-filled.
     */
    fun showInput(prompt: Prompt, error: String? = null, initial: String = prompt.initial, parseInitial: Boolean = true): Boolean {
        val bridge = bridge ?: return false
        val ctx = prompt.ctx
        val player = ctx.player
        val stripPua = plugin.config.data.bedrock.stripPrivateUseTitle
        val initialValue = (if (parseInitial) ctx.parse(initial) else initial).take(prompt.maxLength)
        val fields = buildList {
            if (!error.isNullOrBlank()) add(CustomFieldSpec.Label("§c${ctx.bedrockText(error, stripPua)}"))
            add(CustomFieldSpec.Input(ctx.bedrockText(prompt.title, stripPua), "", initialValue))
        }
        val answered = AtomicBoolean(false)
        return bridge.sendCustom(
            player = player,
            form = CustomFormSpec(ctx.bedrockText(prompt.title, stripPua), fields),
            onSubmit = { values ->
                if (!answered.compareAndSet(false, true)) return@sendCustom
                val reply = values.firstOrNull().orEmpty()
                val verdict = plugin.inputs.submit(prompt, reply)
                if (verdict.retry) {
                    player.scheduler.run(plugin, {
                        if (player.isOnline && plugin.inputs.waiting(prompt)) {
                            val reason = prompt.complaint(verdict, plugin.messageConfig.data.input, plugin.filler) ?: plugin.messageConfig.data.input.notAccepted
                            showInput(prompt, reason, reply, parseInitial = false)
                        }
                    }, null)
                }
            },
            onClose = {
                if (!answered.compareAndSet(false, true)) return@sendCustom
                player.scheduler.run(plugin, { plugin.inputs.expire(prompt) }, null)
            },
        )
    }

    private fun canClick(player: Player): Boolean = plugin.menus.allowClick(player)

    companion object {
        /** Re-checks the menu's opening authorization gate before running `CUSTOM` form `on-submit` actions. */
        fun canSubmitCustom(menu: Menu, ctx: Context): Boolean = menu.open.passes(ctx, run = false)

        /** Maps submitted values of [fields] to `{id}` (and `{id}_index` for dropdowns and step sliders), validating bounds. */
        fun bindCustomValues(fields: List<BedrockField>, rawValues: List<String>, parse: (String) -> String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            fields.forEachIndexed { index, field ->
                val raw = rawValues.getOrNull(index).orEmpty()
                when (field) {
                    is BedrockField.Input -> out[field.id] = raw
                    is BedrockField.Toggle -> out[field.id] = (raw.trim().lowercase().toBooleanStrictOrNull() ?: field.default).toString()
                    is BedrockField.Slider -> {
                        val min = BigDecimal(field.min.toString())
                        val max = BigDecimal(field.max.toString())
                        val step = BigDecimal(field.step.toString())
                        val fallback = BigDecimal((field.default ?: field.min).coerceIn(field.min, field.max).toString())
                        val clamped = (DialogValues.parseBoundedNumber(raw) ?: fallback).coerceIn(min, max)
                        val steps = clamped.subtract(min).divide(step, 0, RoundingMode.HALF_UP)
                        val normalized = min.add(steps.multiply(step)).coerceIn(min, max).stripTrailingZeros()
                        out[field.id] = (if (normalized.scale() < 0) normalized.setScale(0) else normalized).toPlainString()
                    }
                    is BedrockField.Dropdown -> {
                        val chosen = raw.toIntOrNull()?.coerceIn(0, field.options.lastIndex) ?: 0
                        out[field.id] = parse(field.options[chosen])
                        out["${field.id}_index"] = chosen.toString()
                    }
                    is BedrockField.StepSlider -> {
                        val chosen = raw.toIntOrNull()?.coerceIn(0, field.steps.lastIndex) ?: 0
                        out[field.id] = parse(field.steps[chosen])
                        out["${field.id}_index"] = chosen.toString()
                    }
                    is BedrockField.Label -> Unit
                }
            }
            return out
        }
    }
}
