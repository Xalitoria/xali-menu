package mc.xalitoria.menu.paper.runtime

import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.dialog.DialogResponseView
import io.papermc.paper.event.player.PlayerCustomClickEvent
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput
import io.papermc.paper.registry.data.dialog.input.TextDialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import mc.xalitoria.menu.paper.bedrock.BedrockPlanner
import mc.xalitoria.menu.paper.bedrock.ClickChoice
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.xalitoria.menu.model.DialogBodyElement
import net.xalitoria.menu.model.DialogButton
import net.xalitoria.menu.model.DialogInputField
import net.xalitoria.menu.model.DialogMenu
import net.xalitoria.menu.model.DialogStaticAction
import net.xalitoria.menu.model.Item
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates native Java 1.21.6+ dialog menus built from [DialogMenu] definitions.
 *
 * Every button uses a keyed `DialogAction.customClick` (`xalimenu:dmenu/<session>/<slot>`) rather than a callback
 * lambda so clicks route through [PlayerCustomClickEvent] and dispatch safely onto the player's Folia region thread.
 */
class DialogMenus(private val plugin: XaliMenu) : Listener {
    /** Snapshot of the buttons and inputs from one rendered dialog transmission, tagged by monotonic [gen]. */
    data class RenderState(
        val gen: Int,
        val renderedInputs: List<DialogInputField>,
        val bindings: Map<String, ButtonBinding>,
    )

    /** Active Java dialog menu session for one player, supporting refresh, pagination, validation retries and `/xmenu inspect`. */
    class Session(
        val id: Long,
        val name: String,
        val target: LoadedMenu,
        val dialog: DialogMenu,
        val opened: Context,
        var page: Int = 0,
        @Volatile var pageValues: Map<String, String> = emptyMap(),
        @Volatile var draftValues: Map<String, String> = emptyMap(),
        @Volatile var renderState: RenderState = RenderState(0, [], emptyMap()),
        @Volatile var sendCount: Int = 0,
        @Volatile var timeoutTask: ScheduledTask? = null,
    ) {
        val renderedInputs: List<DialogInputField> get() = renderState.renderedInputs
    }

    /** Server-side handler bound to one button key of a rendered dialog session. */
    sealed interface ButtonBinding {
        val validate: Boolean

        data class Explicit(
            val button: DialogButton,
            val ctx: Context,
            override val validate: Boolean,
            val isCloseButton: Boolean = false,
        ) : ButtonBinding

        data class MenuItem(
            val item: Item,
            val ctx: Context,
            val candidates: List<Pair<String, Item>>? = null,
            override val validate: Boolean = false,
        ) : ButtonBinding

        data class Choice(
            val choice: ClickChoice,
            val item: Item,
            val ctx: Context,
            val candidates: List<Pair<String, Item>>? = null,
            override val validate: Boolean = false,
        ) : ButtonBinding

        data class OpenMenu(
            val menuName: String,
            val ctx: Context,
            override val validate: Boolean = false,
        ) : ButtonBinding

        data class TurnPage(val delta: Int) : ButtonBinding {
            override val validate: Boolean = false
        }

        data class Dismiss(val ctx: Context) : ButtonBinding {
            override val validate: Boolean = false
        }
    }

    private val sessions = ConcurrentHashMap<UUID, Session>()
    private val ids = AtomicLong(0)

    fun session(player: Player): Session? = sessions[player.uniqueId]

    fun left(player: Player) {
        sessions.remove(player.uniqueId)?.cancelTimeout()
    }

    fun close(player: Player) {
        val removed = sessions.remove(player.uniqueId) ?: return
        removed.cancelTimeout()
        try { player.closeDialog() } catch (_: Throwable) {}
    }

    fun closeAll() {
        for (id in sessions.keys.toList()) {
            val session = sessions.remove(id) ?: continue
            session.cancelTimeout()
            plugin.server.getPlayer(id)?.let { try { it.closeDialog() } catch (_: Throwable) {} }
        }
    }

    /** Re-renders the active dialog menu for [player] so updated placeholders or gates take effect. */
    fun refresh(player: Player): Boolean {
        val current = sessions[player.uniqueId] ?: return false
        render(player, current, error = null)
        return true
    }

    /** Turns the page of an active paged dialog menu for [player]. */
    fun turn(player: Player, relative: Boolean, value: Int): Boolean {
        val current = sessions[player.uniqueId] ?: return false
        if (current.target.menu.pages == null) return false
        val next = if (relative) current.page.toLong() + value else value.toLong() - 1
        current.page = next.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        render(player, current, error = null)
        return true
    }

    /** Opens [target] as a native Java dialog for [player], running `on-open` on initial display. */
    fun open(player: Player, target: LoadedMenu, dialog: DialogMenu, ctx: Context) {
        val session = Session(ids.incrementAndGet(), target.name, target, dialog, ctx)
        sessions.put(player.uniqueId, session)?.cancelTimeout()
        scheduleTimeout(player, session)
        render(player, session, error = null)
        debug("{0} opened {1} (Java dialog {2})", player.name, target.name, dialog.effectiveKind(target.menu.items.isNotEmpty() || target.menu.pages != null))
        plugin.actions.run(target.menu.onOpen, session.opened.with(session.pageValues))
    }

    private fun scheduleTimeout(player: Player, session: Session) {
        val timeout = session.dialog.timeout ?: return
        val ticks = (timeout.inWholeMilliseconds / 50).coerceAtLeast(1)
        session.timeoutTask = player.scheduler.runDelayed(plugin, {
            if (!sessions.remove(player.uniqueId, session)) return@runDelayed
            if (!player.isOnline || !player.isConnected || player.isDead) return@runDelayed
            try { player.closeDialog() } catch (_: Throwable) {}
            if (plugin.menus.menu(session.name)?.menu == session.target.menu) plugin.actions.run(session.target.menu.onClose, session.opened.with(session.pageValues))
        }, null, ticks)
    }

    private fun render(player: Player, session: Session, error: String?) {
        val menu = session.target.menu
        val cfg = session.dialog
        val hasItemsOrPages = menu.items.isNotEmpty() || menu.pages != null
        val kind = cfg.effectiveKind(hasItemsOrPages)
        var pageCtx = session.opened

        val nextGen = session.sendCount + 1
        val autoEntries = mutableListOf<Pair<ActionButton, Pair<String, ButtonBinding>>>()
        if (kind == DialogMenu.Kind.MULTI_ACTION && cfg.buttons.isEmpty() && hasItemsOrPages) {
            pageCtx = collectAutoButtons(session, nextGen, cfg, pageCtx, autoEntries)
        }

        val titleText = cfg.title?.takeIf { it.isNotBlank() } ?: menu.title
        val baseBuilder = DialogBase.builder(pageCtx.component(titleText))
            .canCloseWithEscape(cfg.canCloseWithEscape)
            .pause(cfg.pause)
            .afterAction(toPaperAfterAction(cfg.afterAction))
        cfg.externalTitle?.takeIf { it.isNotBlank() }?.let { baseBuilder.externalTitle(pageCtx.component(it)) }

        val body = buildList {
            if (!error.isNullOrBlank()) add(DialogBody.plainMessage(pageCtx.component(error)))
            for (element in cfg.body) {
                when (element) {
                    is DialogBodyElement.Text -> {
                        if (!element.view.passes(pageCtx, run = false)) continue
                        add(DialogBody.plainMessage(pageCtx.component(element.text), element.width))
                    }
                    is DialogBodyElement.Item -> {
                        if (!element.view.passes(pageCtx, run = false)) continue
                        val stack = plugin.items.build(element.item, pageCtx)
                        if (!stack.type.isAir) {
                            val builder = DialogBody.item(stack)
                                .showDecorations(element.showDecorations)
                                .showTooltip(element.showTooltip)
                                .width(element.width)
                                .height(element.height)
                            element.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                builder.description(DialogBody.plainMessage(pageCtx.component(desc), element.descriptionWidth))
                            }
                            add(builder.build())
                        }
                    }
                }
            }
        }
        baseBuilder.body(body)

        val visibleInputs = cfg.inputs.filter { it.view.passes(pageCtx, run = false) }
        val paperInputs = visibleInputs.map { buildPaperInput(it, pageCtx, session.draftValues) }
        baseBuilder.inputs(paperInputs)

        val bindings = LinkedHashMap<String, ButtonBinding>()
        val dialogType = when (kind) {
            DialogMenu.Kind.NOTICE -> {
                val btn = cfg.action ?: DialogButton(label = "Done", validate = false)
                val paperBtn = buildPaperButton(session.id, nextGen, "action", btn, pageCtx, validateDefault = true, bindings)
                DialogType.notice(paperBtn)
            }
            DialogMenu.Kind.CONFIRMATION -> {
                val yes = cfg.confirm ?: DialogButton(label = "&aConfirm", validate = true)
                val no = cfg.cancel ?: DialogButton(label = "&cCancel", validate = false)
                val yesBtn = buildPaperButton(session.id, nextGen, "confirm", yes, pageCtx, validateDefault = true, bindings)
                val noBtn = buildPaperButton(session.id, nextGen, "cancel", no, pageCtx, validateDefault = false, bindings, isCloseButton = true)
                DialogType.confirmation(yesBtn, noBtn)
            }
            DialogMenu.Kind.MULTI_ACTION -> {
                val actionButtons = mutableListOf<ActionButton>()
                if (cfg.buttons.isNotEmpty()) {
                    cfg.buttons.forEachIndexed { index, button ->
                        if (!button.view.passes(pageCtx, run = false)) return@forEachIndexed
                        actionButtons += buildPaperButton(session.id, nextGen, "btn/$index", button, pageCtx, validateDefault = true, bindings)
                    }
                } else {
                    for ([paperBtn, bound] in autoEntries) {
                        actionButtons += paperBtn
                        bindings[bound.first] = bound.second
                    }
                }
                val exitBtn = cfg.exit?.takeIf { it.view.passes(pageCtx, run = false) }?.let {
                    buildPaperButton(session.id, nextGen, "exit", it, pageCtx, validateDefault = false, bindings, isCloseButton = true)
                }
                if (actionButtons.isEmpty()) {
                    DialogType.notice(exitBtn ?: defaultDismissButton(session.id, nextGen, pageCtx, bindings))
                } else {
                    val builder = DialogType.multiAction(actionButtons).columns(cfg.columns)
                    if (exitBtn != null) builder.exitAction(exitBtn)
                    builder.build()
                }
            }
            DialogMenu.Kind.DIALOG_LIST -> {
                val actionButtons = mutableListOf<ActionButton>()
                cfg.dialogs.forEachIndexed { index, childName ->
                    val child = plugin.menus.menu(childName) ?: return@forEachIndexed
                    val label = child.menu.dialog?.externalTitle?.takeIf { it.isNotBlank() }
                        ?: child.menu.dialog?.title?.takeIf { it.isNotBlank() }
                        ?: child.menu.title
                    val slotKey = "child/$index"
                    bindings[slotKey] = ButtonBinding.OpenMenu(child.name, pageCtx)
                    actionButtons += ActionButton.builder(pageCtx.component(label))
                        .width(cfg.buttonWidth)
                        .action(DialogAction.customClick(buttonKey(session.id, nextGen, slotKey), null))
                        .build()
                }
                val exitBtn = cfg.exit?.takeIf { it.view.passes(pageCtx, run = false) }?.let {
                    buildPaperButton(session.id, nextGen, "exit", it, pageCtx, validateDefault = false, bindings, isCloseButton = true)
                }
                if (actionButtons.isEmpty()) {
                    DialogType.notice(exitBtn ?: defaultDismissButton(session.id, nextGen, pageCtx, bindings))
                } else {
                    val builder = DialogType.multiAction(actionButtons).columns(cfg.columns)
                    if (exitBtn != null) builder.exitAction(exitBtn)
                    builder.build()
                }
            }
            DialogMenu.Kind.SERVER_LINKS -> {
                val exitBtn = cfg.exit?.takeIf { it.view.passes(pageCtx, run = false) }?.let {
                    buildPaperButton(session.id, nextGen, "exit", it, pageCtx, validateDefault = false, bindings, isCloseButton = true)
                }
                DialogType.serverLinks(exitBtn, cfg.columns, cfg.buttonWidth)
            }
            DialogMenu.Kind.AUTO -> DialogType.notice()
        }

        session.renderState = RenderState(nextGen, visibleInputs, bindings)
        session.sendCount = nextGen

        val built = Dialog.create { factory ->
            factory.empty()
                .base(baseBuilder.build())
                .type(dialogType)
        }
        player.showDialog(built)
    }

    private fun collectAutoButtons(
        session: Session,
        gen: Int,
        cfg: DialogMenu,
        initialCtx: Context,
        out: MutableList<Pair<ActionButton, Pair<String, ButtonBinding>>>,
    ): Context {
        val menu = session.target.menu
        var pageCtx = initialCtx
        var hasPrev = false
        var hasNext = false
        val seen = Collections.newSetFromMap(IdentityHashMap<Item, Boolean>())
        val pagedSlots = session.target.pagedSlots.toSet()
        var idx = 0

        fun addItemButton(item: Item, itemCtx: Context, candidates: List<Pair<String, Item>>? = null) {
            val slotKey = "item/${idx++}"
            val label = item.name?.takeIf { it.isNotBlank() } ?: BedrockPlanner.humanMaterial(itemCtx.parse(item.material))
            val tooltip = item.lore.takeIf { it.isNotEmpty() }?.let { lines ->
                lines.map(itemCtx::component).reduce { acc, next -> acc.appendNewline().append(next) }
            }
            val builder = ActionButton.builder(itemCtx.component(label))
                .width(cfg.buttonWidth)
                .action(DialogAction.customClick(buttonKey(session.id, gen, slotKey), null))
            if (tooltip != null) builder.tooltip(tooltip)
            out += builder.build() to (slotKey to ButtonBinding.MenuItem(item, itemCtx, candidates))
        }

        val paged = menu.pages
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
                paged.empty?.let { addItemButton(it, pageCtx) }
            } else {
                val templates = session.target.pagedTemplates
                for ([slot, element] in layout.placed) {
                    val elCtx = pageCtx.with(element)
                    val template = templates.getValue(slot)
                    if (template !== paged.item && !template.view.passes(elCtx, run = false)) continue
                    addItemButton(template, elCtx)
                }
            }
        }

        for (slot in session.target.bySlot.keys.sorted()) {
            if (slot in pagedSlots) continue
            val candidates = session.target.bySlot[slot] ?: continue
            val item = candidates.firstOrNull { it.second.view.passes(pageCtx, run = false) }?.second ?: continue
            if (!seen.add(item)) continue
            if (cfg.skipFillers && BedrockPlanner.isFiller(item)) continue
            addItemButton(item, pageCtx, candidates)
        }
        for (slot in session.target.inventoryBySlot.keys.sorted()) {
            val candidates = session.target.inventoryBySlot[slot] ?: continue
            val item = candidates.firstOrNull { it.second.view.passes(pageCtx, run = false) }?.second ?: continue
            if (!seen.add(item)) continue
            if (cfg.skipFillers && BedrockPlanner.isFiller(item)) continue
            addItemButton(item, pageCtx, candidates)
        }

        if (hasPrev) {
            val slotKey = "page/prev"
            val btn = ActionButton.builder(pageCtx.component(cfg.prevButton))
                .width(cfg.buttonWidth)
                .action(DialogAction.customClick(buttonKey(session.id, gen, slotKey), null))
                .build()
            out += btn to (slotKey to ButtonBinding.TurnPage(-1))
        }
        if (hasNext) {
            val slotKey = "page/next"
            val btn = ActionButton.builder(pageCtx.component(cfg.nextButton))
                .width(cfg.buttonWidth)
                .action(DialogAction.customClick(buttonKey(session.id, gen, slotKey), null))
                .build()
            out += btn to (slotKey to ButtonBinding.TurnPage(1))
        }
        return pageCtx
    }

    private fun buildPaperInput(field: DialogInputField, ctx: Context, drafts: Map<String, String>): DialogInput = when (field) {
        is DialogInputField.Text -> {
            val initial = (drafts[field.id] ?: ctx.parse(field.initial)).take(field.maxLength)
            val builder = DialogInput.text(field.id, ctx.component(field.label))
                .width(field.width)
                .labelVisible(field.labelVisible)
                .initial(initial)
                .maxLength(field.maxLength)
            if (field.multiline || field.maxLines != null || field.height != null) {
                builder.multiline(TextDialogInput.MultilineOptions.create(field.maxLines, field.height))
            }
            builder.build()
        }
        is DialogInputField.Toggle -> {
            val checked = drafts[field.id]?.let { DialogValues.parseToggle(field, it) } ?: field.initial
            DialogInput.bool(field.id, ctx.component(field.label))
                .initial(checked)
                .onTrue(field.onTrue)
                .onFalse(field.onFalse)
                .build()
        }
        is DialogInputField.NumberRange -> {
            val initVal = drafts[field.id]?.toFloatOrNull()?.coerceIn(field.start, field.end)
                ?: field.initial?.coerceIn(field.start, field.end)
            val builder = DialogInput.numberRange(field.id, ctx.component(field.label), field.start, field.end)
                .width(field.width)
                .labelFormat(field.labelFormat)
            if (field.step != null) builder.step(field.step)
            if (initVal != null) builder.initial(initVal)
            builder.build()
        }
        is DialogInputField.SingleOption -> {
            val selectedId = drafts[field.id] ?: DialogValues.initialOption(field).id
            var pickedOne = false
            val entries = field.options.map { opt ->
                val isInitial = !pickedOne && opt.id == selectedId
                if (isInitial) pickedOne = true
                SingleOptionDialogInput.OptionEntry.create(opt.id, ctx.component(opt.display ?: opt.id), isInitial)
            }
            DialogInput.singleOption(field.id, ctx.component(field.label), entries)
                .width(field.width)
                .labelVisible(field.labelVisible)
                .build()
        }
    }

    private fun buildPaperButton(
        sessionId: Long,
        gen: Int,
        slotKey: String,
        button: DialogButton,
        ctx: Context,
        validateDefault: Boolean,
        bindings: MutableMap<String, ButtonBinding>,
        isCloseButton: Boolean = false,
    ): ActionButton {
        val builder = ActionButton.builder(ctx.component(button.label)).width(button.width)
        button.tooltip?.takeIf { it.isNotBlank() }?.let { builder.tooltip(ctx.component(it)) }
        val staticClick = button.click?.let { toPaperStaticAction(it, ctx) }
        if (staticClick != null && button.actions.isEmpty() && button.require == null) {
            builder.action(staticClick)
        } else {
            val shouldValidate = DialogPlanner.shouldValidate(button, validateDefault)
            bindings[slotKey] = ButtonBinding.Explicit(button, ctx, shouldValidate, isCloseButton)
            builder.action(DialogAction.customClick(buttonKey(sessionId, gen, slotKey), null))
        }
        return builder.build()
    }

    private fun defaultDismissButton(sessionId: Long, gen: Int, ctx: Context, bindings: MutableMap<String, ButtonBinding>): ActionButton {
        bindings["dismiss"] = ButtonBinding.Dismiss(ctx)
        return ActionButton.builder(Component.text("Close"))
            .width(150)
            .action(DialogAction.customClick(buttonKey(sessionId, gen, "dismiss"), null))
            .build()
    }

    private fun showActionPicker(player: Player, session: Session, item: Item, itemCtx: Context, choices: List<ClickChoice>, candidates: List<Pair<String, Item>>?) {
        val nextGen = session.sendCount + 1
        val label = item.name?.takeIf { it.isNotBlank() } ?: BedrockPlanner.humanMaterial(itemCtx.parse(item.material))
        val body = item.lore.takeIf { it.isNotEmpty() }?.let { lines ->
            listOf(DialogBody.plainMessage(lines.map(itemCtx::component).reduce { a, b -> a.appendNewline().append(b) }))
        }.orEmpty()
        val bindings = LinkedHashMap<String, ButtonBinding>()
        val buttons = choices.mapIndexed { i, choice ->
            val key = "pick/$i"
            bindings[key] = ButtonBinding.Choice(choice, item, itemCtx, candidates)
            ActionButton.builder(itemCtx.component(choice.label))
                .width(session.dialog.buttonWidth)
                .action(DialogAction.customClick(buttonKey(session.id, nextGen, key), null))
                .build()
        }
        val backKey = "pick/back"
        bindings[backKey] = ButtonBinding.TurnPage(0)
        val back = ActionButton.builder(Component.text("Back"))
            .width(120)
            .action(DialogAction.customClick(buttonKey(session.id, nextGen, backKey), null))
            .build()
        session.renderState = RenderState(nextGen, [], bindings)
        session.sendCount = nextGen
        val built = Dialog.create { factory ->
            factory.empty()
                .base(DialogBase.builder(itemCtx.component(label))
                    .canCloseWithEscape(true)
                    .afterAction(toPaperAfterAction(session.dialog.afterAction))
                    .body(body)
                    .build())
                .type(DialogType.multiAction(buttons).columns(1).exitAction(back).build())
        }
        player.showDialog(built)
    }

    @EventHandler
    fun onClick(event: PlayerCustomClickEvent) {
        val key = event.identifier
        if (key.namespace() != NAMESPACE) return
        val [sessionId, gen, slotKey] = parseButtonKey(key.value()) ?: return
        val player = (event.commonConnection as? PlayerGameConnection)?.player ?: return
        val view = event.dialogResponseView
        val current = sessions[player.uniqueId] ?: return
        val state = current.renderState
        if (current.id != sessionId || state.gen != gen) return

        // Snapshot raw values on the netty thread before dispatching to the player's Folia region thread.
        val rawValues = extractRaw(state.renderedInputs, view)
        player.scheduler.run(plugin, { handleClick(player, current, gen, slotKey, rawValues) }, null)
    }

    private fun handleClick(player: Player, session: Session, gen: Int, slotKey: String, rawValues: Map<String, String?>) {
        if (sessions[player.uniqueId] !== session) return
        val state = session.renderState
        if (state.gen != gen) return
        if (!player.isOnline || player.isDead) return
        if (plugin.menus.menu(session.name)?.menu != session.target.menu) {
            close(player)
            return
        }
        val cfg = session.dialog
        if (!plugin.menus.allowClick(player)) {
            when (cfg.afterAction) {
                DialogMenu.AfterAction.WAIT_FOR_RESPONSE -> render(player, session, error = null)
                DialogMenu.AfterAction.CLOSE -> {
                    sessions.remove(player.uniqueId, session)
                    session.cancelTimeout()
                }
                DialogMenu.AfterAction.NONE -> Unit
            }
            return
        }
        val binding = state.bindings[slotKey] ?: return
        val sentBefore = session.sendCount

        when (binding) {
            is ButtonBinding.TurnPage -> {
                if (binding.delta == 0) render(player, session, error = null)
                else turn(player, relative = true, value = binding.delta)
                return
            }
            is ButtonBinding.Dismiss -> {
                sessions.remove(player.uniqueId, session)
                session.cancelTimeout()
                if (cfg.afterAction == DialogMenu.AfterAction.WAIT_FOR_RESPONSE) try { player.closeDialog() } catch (_: Throwable) {}
                plugin.actions.run(session.target.menu.onClose, binding.ctx)
                return
            }
            is ButtonBinding.OpenMenu -> {
                sessions.remove(player.uniqueId, session)
                session.cancelTimeout()
                plugin.menus.open(player, binding.menuName)
                return
            }
            is ButtonBinding.Choice -> {
                val stillShown = if (binding.candidates != null) stillPicksItem(binding.candidates, binding.item, binding.ctx)
                else binding.item === session.target.menu.pages?.empty || binding.item.view.stillHolds(binding.ctx)
                if (!stillShown) {
                    render(player, session, error = null)
                    return
                }
                try {
                    if (binding.choice.handler.require.passes(binding.ctx, run = true)) plugin.actions.run(binding.choice.handler.actions, binding.ctx)
                } finally {
                    finishAfterAction(player, session, sentBefore, isCloseButton = false)
                }
                return
            }
            is ButtonBinding.MenuItem -> {
                val stillShown = if (binding.candidates != null) stillPicksItem(binding.candidates, binding.item, binding.ctx)
                else binding.item === session.target.menu.pages?.empty || binding.item.view.stillHolds(binding.ctx)
                if (!stillShown) {
                    render(player, session, error = null)
                    return
                }
                val choices = BedrockPlanner.choicesFor(binding.item)
                if (choices.isEmpty()) {
                    finishAfterAction(player, session, sentBefore, isCloseButton = false)
                } else if (choices.size == 1) {
                    val chosen = choices.first()
                    try {
                        if (chosen.handler.require.passes(binding.ctx, run = true)) plugin.actions.run(chosen.handler.actions, binding.ctx)
                    } finally {
                        finishAfterAction(player, session, sentBefore, isCloseButton = false)
                    }
                } else {
                    showActionPicker(player, session, binding.item, binding.ctx, choices, binding.candidates)
                }
                return
            }
            is ButtonBinding.Explicit -> {
                val bound = if (state.renderedInputs.isEmpty()) {
                    DialogValues.Result.Valid(emptyMap())
                } else {
                    DialogValues.bind(
                        fields = state.renderedInputs,
                        rawById = rawValues,
                        parse = binding.ctx::parse,
                        messages = plugin.messageConfig.data.input,
                        filler = plugin.filler,
                        validate = binding.validate,
                    )
                }
                when (bound) {
                    is DialogValues.Result.Invalid -> {
                        session.draftValues = bound.drafts
                        render(player, session, error = bound.error)
                        return
                    }
                    is DialogValues.Result.Valid -> {
                        val actionCtx = binding.ctx.with(bound.scope)
                        val openGateHolds = session.target.menu.open.passes(binding.ctx, run = false)
                        if (!openGateHolds) {
                            finishAfterAction(player, session, sentBefore, isCloseButton = true)
                            session.target.menu.open?.let { plugin.actions.run(it.deny, binding.ctx) }
                            return
                        }
                        try {
                            if (binding.button.view.stillHolds(binding.ctx) && binding.button.require.passes(actionCtx, run = true)) {
                                binding.button.click?.let { runStaticAction(plugin, actionCtx, it) }
                                plugin.actions.run(binding.button.actions, actionCtx)
                            }
                        } finally {
                            finishAfterAction(player, session, sentBefore, isCloseButton = binding.isCloseButton)
                        }
                    }
                }
            }
        }
    }

    private fun finishAfterAction(player: Player, session: Session, sentBefore: Int, isCloseButton: Boolean) {
        // Another menu or refreshed dialog replaced this one during action execution.
        if (sessions[player.uniqueId] !== session || session.sendCount != sentBefore) return
        val stillInDialog = plugin.menus.view(player) == null && plugin.bedrockForms.session(player) == null
        when (session.dialog.afterAction) {
            DialogMenu.AfterAction.NONE -> {
                if (isCloseButton) {
                    sessions.remove(player.uniqueId, session)
                    session.cancelTimeout()
                    if (stillInDialog) try { player.closeDialog() } catch (_: Throwable) {}
                    plugin.actions.run(session.target.menu.onClose, session.opened.with(session.pageValues))
                }
            }
            DialogMenu.AfterAction.WAIT_FOR_RESPONSE -> {
                sessions.remove(player.uniqueId, session)
                session.cancelTimeout()
                // Always clear the client's waiting screen if actions did not open another dialog or inventory.
                if (stillInDialog) try { player.closeDialog() } catch (_: Throwable) {}
                if (isCloseButton) plugin.actions.run(session.target.menu.onClose, session.opened.with(session.pageValues))
            }
            DialogMenu.AfterAction.CLOSE -> {
                sessions.remove(player.uniqueId, session)
                session.cancelTimeout()
                if (isCloseButton) plugin.actions.run(session.target.menu.onClose, session.opened.with(session.pageValues))
            }
        }
    }

    private fun Session.cancelTimeout() {
        timeoutTask?.cancel()
        timeoutTask = null
    }

    companion object {
        private const val NAMESPACE = "xalimenu"
        private const val PREFIX = "dmenu/"

        internal fun buttonKey(sessionId: Long, gen: Int, slotKey: String): Key = Key.key(NAMESPACE, "$PREFIX$sessionId/$gen/$slotKey")

        internal fun parseButtonKey(path: String): Triple<Long, Int, String>? {
            if (!path.startsWith(PREFIX)) return null
            val rest = path.removePrefix(PREFIX)
            val firstSlash = rest.indexOf('/')
            if (firstSlash <= 0) return null
            val sessionId = rest.substring(0, firstSlash).toLongOrNull() ?: return null
            val afterSession = rest.substring(firstSlash + 1)
            val secondSlash = afterSession.indexOf('/')
            if (secondSlash <= 0) return null
            val gen = afterSession.substring(0, secondSlash).toIntOrNull() ?: return null
            val slotKey = afterSession.substring(secondSlash + 1)
            if (slotKey.isEmpty()) return null
            return Triple(sessionId, gen, slotKey)
        }

        private fun toPaperAfterAction(afterAction: DialogMenu.AfterAction): DialogBase.DialogAfterAction = when (afterAction) {
            DialogMenu.AfterAction.CLOSE -> DialogBase.DialogAfterAction.CLOSE
            DialogMenu.AfterAction.NONE -> DialogBase.DialogAfterAction.NONE
            DialogMenu.AfterAction.WAIT_FOR_RESPONSE -> DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE
        }

        private fun extractRaw(fields: List<DialogInputField>, view: DialogResponseView?): Map<String, String?> {
            if (view == null || fields.isEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String?>(fields.size)
            for (field in fields) {
                out[field.id] = when (field) {
                    is DialogInputField.Text -> view.getText(field.id)
                    is DialogInputField.Toggle -> view.getBoolean(field.id)?.toString() ?: view.getText(field.id)
                    is DialogInputField.NumberRange -> view.getFloat(field.id)?.takeIf { it.isFinite() }?.toString()
                        ?: view.getText(field.id)?.take(64)
                    is DialogInputField.SingleOption -> view.getText(field.id)
                }
            }
            return out
        }

        private fun toPaperStaticAction(staticAction: DialogStaticAction, ctx: Context): DialogAction? {
            val value = ctx.parse(staticAction.value).trim()
            if (value.isEmpty()) return null
            return when (staticAction.action) {
                DialogStaticAction.ActionKind.OPEN_URL -> {
                    if (value.startsWith("https://", ignoreCase = true) || value.startsWith("http://", ignoreCase = true)) {
                        DialogAction.staticAction(ClickEvent.openUrl(value))
                    } else null
                }
                DialogStaticAction.ActionKind.COPY_TO_CLIPBOARD -> DialogAction.staticAction(ClickEvent.copyToClipboard(value))
                DialogStaticAction.ActionKind.SUGGEST_COMMAND -> DialogAction.staticAction(ClickEvent.suggestCommand(value))
                DialogStaticAction.ActionKind.RUN_COMMAND -> {
                    val cleaned = value.filterNot { it.isISOControl() }
                    if (cleaned.isNotEmpty()) DialogAction.staticAction(ClickEvent.runCommand(cleaned)) else null
                }
                // SHOW_DIALOG routes through customClick -> MenuManager.open so gates, on-open and live placeholders run.
                DialogStaticAction.ActionKind.SHOW_DIALOG -> null
            }
        }

        /**
         * Executes a [DialogStaticAction] server-side (used for `SHOW_DIALOG` on Java and for all static actions on
         * Bedrock forms and legacy Java inventory fallbacks).
         */
        fun runStaticAction(plugin: XaliMenu, ctx: Context, staticAction: DialogStaticAction) {
            val value = ctx.parse(staticAction.value).trim()
            if (value.isEmpty()) return
            val player = ctx.player
            when (staticAction.action) {
                DialogStaticAction.ActionKind.OPEN_URL -> {
                    if (value.startsWith("https://", ignoreCase = true) || value.startsWith("http://", ignoreCase = true)) {
                        player.sendMessage(Component.text(value, NamedTextColor.AQUA).clickEvent(ClickEvent.openUrl(value)))
                    }
                }
                DialogStaticAction.ActionKind.COPY_TO_CLIPBOARD ->
                    player.sendMessage(Component.text(value, NamedTextColor.YELLOW).clickEvent(ClickEvent.copyToClipboard(value)))
                DialogStaticAction.ActionKind.SUGGEST_COMMAND ->
                    player.sendMessage(Component.text(value, NamedTextColor.YELLOW).clickEvent(ClickEvent.suggestCommand(value)))
                DialogStaticAction.ActionKind.RUN_COMMAND -> {
                    val cleaned = value.filterNot { it.isISOControl() }.trim().removePrefix("/")
                    if (cleaned.isNotEmpty()) player.performCommand(cleaned)
                }
                DialogStaticAction.ActionKind.SHOW_DIALOG -> plugin.menus.open(player, value)
            }
        }
    }
}
