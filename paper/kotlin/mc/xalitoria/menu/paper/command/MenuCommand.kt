package mc.xalitoria.menu.paper.command

import com.xalitoria.util.message.verbatim
import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.typesafe.config.ConfigRenderOptions
import com.xalitoria.util.bukkit.getPlayer
import com.xalitoria.util.bukkit.suggestMatching
import com.xalitoria.util.message.*
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import mc.xalitoria.menu.paper.deluxemenus.BukkitMaterials
import mc.xalitoria.menu.paper.deluxemenus.DeluxeMenusImporter
import mc.xalitoria.menu.paper.editor.EditorLink
import mc.xalitoria.menu.paper.editor.EditorMenus
import mc.xalitoria.menu.paper.editor.EditorPush
import mc.xalitoria.menu.paper.editor.EditorRelay
import mc.xalitoria.menu.paper.extension.Extensions
import mc.xalitoria.menu.paper.format.MenuFormat
import mc.xalitoria.menu.paper.runtime.Clients
import mc.xalitoria.menu.paper.runtime.MenuManager
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.nio.file.Path
import kotlin.io.path.isDirectory

/**
 * `/xmenu import deluxemenus [overwrite] [folder]` converts the menus of a DeluxeMenus folder (`plugins/DeluxeMenus`
 * unless a folder is given) into `menus/<name>.conf`. A menu that already has a file is kept as it is unless
 * `overwrite` comes before the folder. `/xmenu reload` reads the configuration and the messages again.
 */
object MenuCommand {
    private val plugin get() = XaliMenu.INSTANCE
    private val cmdMsg get() = plugin.messageConfig.data.commands
    private val msg get() = cmdMsg.importer
    private val menuMsg get() = cmdMsg.menu
    private val toolMsg get() = cmdMsg.tools

    fun register(registrar: Commands) {
        registrar.register(builder().build(), "Manages XaliMenu's menus", listOf("xmenu", "menu"))
    }

    private fun builder(): LiteralArgumentBuilder<CommandSourceStack> = Commands
        .literal("xalimenu")
        .requires { it.sender.hasPermission(Permissions.ADMIN) }
        .executes { ctx -> ctx.source.sender.help(invokedLabel(ctx)); Command.SINGLE_SUCCESS }
        .then(Commands
            .literal("reload")
            .executes { ctx ->
                val sender = ctx.source.sender
                if (!sender.allowed()) return@executes Command.SINGLE_SUCCESS
                debug("{0} reloaded the configuration", sender.name)
                val failure = plugin.reload()
                if (failure == null) sender pass cmdMsg.reload.pass
                else sender fail cmdMsg.reload.fail(plugin.filler, failure)
                Command.SINGLE_SUCCESS
            }
            .then(anyMenuArgument().executes { ctx -> reloadOne(ctx, StringArgumentType.getString(ctx, "menu")) })
        )
        .then(Commands
            .literal("info")
            .then(menuArgument().executes { ctx -> info(ctx, StringArgumentType.getString(ctx, "menu")) })
        )
        .then(Commands
            .literal("validate")
            .executes { ctx -> validate(ctx, null) }
            .then(anyMenuArgument().executes { ctx -> validate(ctx, StringArgumentType.getString(ctx, "menu")) })
        )
        .then(Commands
            .literal("inspect")
            .executes { ctx -> inspect(ctx, ctx.source.sender as? Player) }
            .then(Commands
                .argument("player", ArgumentTypes.player())
                .executes { ctx -> inspect(ctx, ctx.getPlayer("player")) }
            )
        )
        .then(Commands
            .literal("client")
            .executes { ctx -> client(ctx, ctx.source.sender as? Player) }
            .then(Commands
                .argument("player", ArgumentTypes.player())
                .executes { ctx -> client(ctx, ctx.getPlayer("player")) }
            )
        )
        .then(Commands
            .literal("list")
            .executes { ctx ->
                val sender = ctx.source.sender
                if (!sender.allowed()) return@executes Command.SINGLE_SUCCESS
                val names = plugin.menus.names
                if (names.isEmpty()) sender info menuMsg.listEmpty
                else sender info menuMsg.list(plugin.filler, names.size, names.joinToString())
                Command.SINGLE_SUCCESS
            }
        )
        .then(Commands
            .literal("open")
            .then(Commands
                .argument("menu", MenuIdArgument)
                .suggests { _, builder -> builder.suggestMatching(plugin.menus.names) }
                .executes { ctx -> open(ctx, StringArgumentType.getString(ctx, "menu"), target = null, args = emptyList()) }
                .then(Commands
                    .argument("player", ArgumentTypes.player())
                    .executes { ctx -> open(ctx, StringArgumentType.getString(ctx, "menu"), ctx.getPlayer("player"), emptyList()) }
                    .then(Commands
                        .argument("args", StringArgumentType.greedyString())
                        .executes { ctx ->
                            val raw = StringArgumentType.getString(ctx, "args").trim().split(' ').filter { it.isNotEmpty() }
                            open(ctx, StringArgumentType.getString(ctx, "menu"), ctx.getPlayer("player"), raw)
                        }
                    )
                )
            )
        )
        .then(Commands
            .literal("edit")
            .executes { ctx -> edit(ctx, null, autoReload = false) }
            .then(Commands.literal("stop").executes { ctx -> stopEditing(ctx) })
            .then(Commands.literal("--auto-reload")
                .executes { ctx -> edit(ctx, null, autoReload = true) }
                .then(menuArgument().executes { ctx -> edit(ctx, StringArgumentType.getString(ctx, "menu"), autoReload = true) })
            )
            .then(menuArgument()
                .executes { ctx -> edit(ctx, StringArgumentType.getString(ctx, "menu"), autoReload = false) }
                .then(Commands.literal("--auto-reload").executes { ctx -> edit(ctx, StringArgumentType.getString(ctx, "menu"), autoReload = true) })
            )
        )
        .then(Commands
            .literal("share")
            .executes { ctx -> share(ctx, null, false) }
            .then(Commands.literal("stop").executes { ctx -> stopSharing(ctx) })
            .then(Commands.literal("readonly")
                .executes { ctx -> share(ctx, null, true) }
                .then(menuArgument().executes { ctx -> share(ctx, StringArgumentType.getString(ctx, "menu"), true) })
            )
            .then(menuArgument().executes { ctx -> share(ctx, StringArgumentType.getString(ctx, "menu"), false) })
        )
        .then(Commands
            .literal("edits")
            .executes { ctx -> edits(ctx) }
            .then(Commands.literal("inspect").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes { ctx -> inspectEdit(ctx, IntegerArgumentType.getInteger(ctx, "id")) }))
            .then(Commands.literal("apply").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes { ctx -> applyEdit(ctx, IntegerArgumentType.getInteger(ctx, "id")) }))
            .then(Commands.literal("drop").then(Commands.argument("id", IntegerArgumentType.integer(1)).executes { ctx -> dropEdit(ctx, IntegerArgumentType.getInteger(ctx, "id")) }))
        )
        .then(Commands
            .literal("push")
            .then(menuArgument()
                .then(Commands.argument("target", StringArgumentType.greedyString())
                    .executes { ctx -> pushMenu(ctx, StringArgumentType.getString(ctx, "menu"), StringArgumentType.getString(ctx, "target")) }
                )
            )
        )
        .then(Commands
            .literal("extensions")
            .executes { ctx -> listExtensions(ctx) }
            .then(Commands.literal("list").executes { ctx -> listExtensions(ctx) })
            .then(Commands
                .literal("info")
                .then(Commands
                    .argument("extension", StringArgumentType.word())
                    .suggests { _, builder -> builder.suggestMatching(plugin.extensions.entries.map { it.identifier }) }
                    .executes { ctx -> extensionInfo(ctx, StringArgumentType.getString(ctx, "extension")) }
                )
            )
            .then(Commands.literal("reload").executes { ctx -> reloadExtensions(ctx) })
        )
        .then(Commands
            .literal("import")
            .then(Commands
                .literal("deluxemenus")
                .executes { import(it, folder = null, overwrite = false) }
                .then(folder(overwrite = false))
                .then(Commands
                    .literal("overwrite")
                    .executes { import(it, folder = null, overwrite = true) }
                    .then(folder(overwrite = true))
                )
            )
        )

    private val extensionMsg get() = cmdMsg.extensions

    private fun stateText(state: Extensions.State): String = when (state) {
        Extensions.State.Registered -> extensionMsg.stateRegistered
        is Extensions.State.Waiting -> extensionMsg.stateWaiting(plugin.filler, state.plugins.joinToString())
        Extensions.State.Skipped -> extensionMsg.stateSkipped
        is Extensions.State.Failed -> extensionMsg.stateFailed(plugin.filler, state.reason)
    }

    private fun listExtensions(ctx: CommandContext<CommandSourceStack>): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val entries = plugin.extensions.entries
        val problems = plugin.extensions.problems
        if (entries.isEmpty() && problems.isEmpty()) {
            sender info extensionMsg.none
            return Command.SINGLE_SUCCESS
        }
        sender info extensionMsg.header(plugin.filler, entries.size)
        for (entry in entries) sender info extensionMsg.line(plugin.filler, entry.identifier, entry.version, entry.author, stateText(entry.state))
        for ([file, reason] in problems) sender warn extensionMsg.problem(plugin.filler, file, reason)
        return Command.SINGLE_SUCCESS
    }

    private fun extensionInfo(ctx: CommandContext<CommandSourceStack>, id: String): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val entry = plugin.extensions.find(id)
        if (entry == null) {
            sender fail extensionMsg.unknown(plugin.filler, id)
            return Command.SINGLE_SUCCESS
        }
        sender info extensionMsg.infoHeader(plugin.filler, entry.identifier, entry.version, entry.author)
        when (val src = entry.source) {
            is Extensions.Source.Jar -> sender info extensionMsg.infoLine(plugin.filler, "file", src.label.verbatim())
            is Extensions.Source.PluginSource -> sender info extensionMsg.infoLine(plugin.filler, "plugin", src.plugin.name.verbatim())
        }
        if (entry.description.isNotBlank()) sender info extensionMsg.infoLine(plugin.filler, "about", entry.description.verbatim())
        sender info extensionMsg.infoLine(plugin.filler, "state", stateText(entry.state))
        val required = runCatching { entry.extension?.requiredPlugins.orEmpty() }.getOrDefault(emptyList())
        if (required.isNotEmpty()) sender info extensionMsg.infoLine(plugin.filler, "requires", required.joinToString().verbatim())
        val added = plugin.extensions.added(entry)
        sender info extensionMsg.infoLine(plugin.filler, "adds", if (added.isEmpty()) extensionMsg.addedNone else added.joinToString().verbatim())
        return Command.SINGLE_SUCCESS
    }

    /** The extensions are registered on the global thread, as their `register` is documented to be, and the menus are read again for what they added. */
    private fun reloadExtensions(ctx: CommandContext<CommandSourceStack>): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        debug("{0} reloaded the extensions", sender.name)
        plugin.server.globalRegionScheduler.run(plugin) {
            plugin.extensions.unload()
            val registered = plugin.extensions.load()
            plugin.menus.load()
            sender pass extensionMsg.reloaded(plugin.filler, registered, plugin.extensions.entries.size, plugin.extensions.problems.size)
        }
        return Command.SINGLE_SUCCESS
    }

    private fun menuArgument() = Commands
        .argument("menu", MenuIdArgument)
        .suggests { _, builder -> builder.suggestMatching(plugin.menus.names) }

    /** Suggests both loaded and failed menu ids (for `/xmenu reload <menu>` and `/xmenu validate <menu>`). */
    private fun anyMenuArgument() = Commands
        .argument("menu", MenuIdArgument)
        .suggests { _, builder -> builder.suggestMatching((plugin.menus.names + plugin.menus.failures.keys).distinct().sorted()) }

    private fun reloadOne(ctx: CommandContext<CommandSourceStack>, name: String): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        when (val result = plugin.menus.reload(name)) {
            MenuManager.Reread.NoFile -> sender fail toolMsg.noFile(plugin.filler, name)
            is MenuManager.Reread.Failed -> sender fail toolMsg.unreadable(plugin.filler, name, result.reason)
            is MenuManager.Reread.Done -> {
                sender pass toolMsg.reloadedOne(plugin.filler, name)
                sender.problems(name, result.problems)
            }
        }
        return Command.SINGLE_SUCCESS
    }

    private fun CommandSender.problems(name: String, problems: List<String>) {
        if (problems.isEmpty()) return
        this warn toolMsg.problems(plugin.filler, name, problems.size)
        problems.forEach { this info it.verbatim() }
    }

    private fun info(ctx: CommandContext<CommandSourceStack>, name: String): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val entry = plugin.menus.menu(name)
        if (entry == null) {
            sender fail menuMsg.unknown(plugin.filler, name)
            return Command.SINGLE_SUCCESS
        }
        val menu = entry.menu
        val frames = menu.animation?.frames?.size
        val kind = listOfNotNull(
            "dialog".takeIf { menu.dialog != null || menu.type.equals("dialog", ignoreCase = true) },
            "paged".takeIf { menu.pages != null },
            "animated".takeIf { frames != null },
            "bedrock".takeIf { menu.bedrock != null },
        ).ifEmpty { listOf("simple") }.joinToString(", ")
        sender info toolMsg.infoHeader(plugin.filler, entry.name, kind)
        fun line(label: String, value: Any?) {
            if (value != null) sender info toolMsg.infoLine(plugin.filler, label, value.toString())
        }
        line("title", menu.title)
        line("size", if (menu.type == "chest") "${menu.size} slots" else menu.type)
        line("commands", menu.commands.joinToString().ifEmpty { null })
        line("args", menu.args.joinToString().ifEmpty { null })
        line("items", "${menu.items.size} (${entry.bySlot.size} slots" + (if (entry.inventoryBySlot.isNotEmpty()) ", ${entry.inventoryBySlot.size} inventory slots" else "") + ")")
        menu.matrix?.let { if (it.cells.isNotEmpty() || it.map.isNotEmpty()) line("matrix", "${it.cells.size} rows, ${it.map.size} mapped keys") }
        line("refresh", menu.refresh)
        menu.pages?.let { line("pages", "${it.catalog::class.simpleName ?: "custom"}, ${it.listed().size} slots") }
        line("animation", frames?.let { "$it frames" + if (menu.animation!!.loop) ", looping" else "" })
        menu.bedrock?.let { b ->
            val target = b.menu?.let { "redirect -> $it" } ?: b.mode.name
            val scope = listOfNotNull(
                b.devices.takeIf { it.isNotEmpty() }?.joinToString("/", prefix = "devices="),
                b.inputs.takeIf { it.isNotEmpty() }?.joinToString("/", prefix = "inputs="),
                b.ui.takeIf { it.isNotEmpty() }?.joinToString("/", prefix = "ui="),
            ).joinToString(", ")
            line("bedrock", if (scope.isEmpty()) target else "$target ($scope)")
        }
        menu.dialog?.let { d ->
            val effective = d.effectiveKind(menu.items.isNotEmpty() || menu.pages != null)
            val details = listOfNotNull(
                "${d.inputs.size} inputs".takeIf { d.inputs.isNotEmpty() },
                "${d.buttons.size} buttons".takeIf { d.buttons.isNotEmpty() },
                "bedrock=${if (d.bedrockMapping) "auto" else "off"}",
                "fallback=${d.fallbackMenu?.let { "menu:$it" } ?: d.fallback.name.lowercase()}",
            ).joinToString(", ")
            line("dialog", "$effective ($details)")
        }
        line("open-with", menu.openWith.joinToString { it::class.simpleName.orEmpty() }.ifEmpty { null })
        line("open gate", menu.open?.let { "${it.require.size} checks" })
        return Command.SINGLE_SUCCESS
    }

    private fun validate(ctx: CommandContext<CommandSourceStack>, name: String?): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val manager = plugin.menus
        if (name != null) {
            val entry = manager.menu(name)
            val failedKey = mc.xalitoria.menu.paper.runtime.MenuNames.resolve(manager.failures.keys, name)
            when {
                failedKey != null -> {
                    val reason = manager.failures.getValue(failedKey)
                    sender fail (if (entry != null) toolMsg.unreadable(plugin.filler, failedKey, reason) else toolMsg.failed(plugin.filler, failedKey, reason))
                }
                entry == null -> sender fail menuMsg.unknown(plugin.filler, name)
                else -> manager.problemsOf(entry).let { found ->
                    if (found.isEmpty()) sender pass toolMsg.noProblems(plugin.filler, entry.name) else sender.problems(entry.name, found)
                }
            }
            return Command.SINGLE_SUCCESS
        }
        var bad = 0
        for ([failed, reason] in manager.failures) {
            bad++
            val keptOld = manager.menu(failed) != null
            sender fail (if (keptOld) toolMsg.unreadable(plugin.filler, failed, reason) else toolMsg.failed(plugin.filler, failed, reason))
        }
        for (entry in manager.menus.sortedBy { it.name }) {
            val found = manager.problemsOf(entry)
            if (found.isNotEmpty()) bad++
            sender.problems(entry.name, found)
        }
        val total = (manager.menus.map { it.name } + manager.failures.keys).distinct().size
        sender info toolMsg.validated(plugin.filler, total, bad)
        return Command.SINGLE_SUCCESS
    }

    private fun inspect(ctx: CommandContext<CommandSourceStack>, target: Player?): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        if (target == null) {
            sender fail menuMsg.playerOnly
            return Command.SINGLE_SUCCESS
        }
        val view = plugin.menus.view(target)
        val dialogSession = if (view == null) plugin.dialogMenus.session(target) else null
        val fallbackSession = if (view == null && dialogSession == null) plugin.dialogFallbacks.session(target) else null
        val bedrockSession = if (view == null && dialogSession == null && fallbackSession == null) plugin.bedrockForms.session(target) else null
        if (view == null && dialogSession == null && fallbackSession == null && bedrockSession == null) {
            sender fail toolMsg.inspectClosed(plugin.filler, target.name)
            return Command.SINGLE_SUCCESS
        }
        if (dialogSession != null) {
            val profile = Clients.profile(target)
            val kind = dialogSession.dialog.effectiveKind(dialogSession.target.menu.items.isNotEmpty() || dialogSession.target.menu.pages != null)
            sender info toolMsg.inspectHeader(plugin.filler, target.name, dialogSession.name)
            sender info "client: ${profile.edition.name.lowercase()} (${profile.os.name.lowercase()}, ${profile.input.name.lowercase()}, ${profile.ui.name.lowercase()})".verbatim()
            sender info "java dialog: $kind, ${dialogSession.renderedInputs.size} inputs, page ${dialogSession.page + 1}".verbatim()
            return Command.SINGLE_SUCCESS
        }
        if (fallbackSession != null) {
            val profile = Clients.profile(target)
            sender info toolMsg.inspectHeader(plugin.filler, target.name, fallbackSession.name)
            sender info "client: ${profile.edition.name.lowercase()} (${profile.os.name.lowercase()}, ${profile.input.name.lowercase()}, ${profile.ui.name.lowercase()})".verbatim()
            sender info "legacy dialog fallback chest: ${fallbackSession.drafts.size} inputs, page ${fallbackSession.page + 1}".verbatim()
            return Command.SINGLE_SUCCESS
        }
        if (bedrockSession != null) {
            val profile = Clients.profile(target)
            sender info toolMsg.inspectHeader(plugin.filler, target.name, bedrockSession.name)
            sender info "client: ${profile.edition.name.lowercase()} (${profile.os.name.lowercase()}, ${profile.input.name.lowercase()}, ${profile.ui.name.lowercase()})".verbatim()
            val mapped = if (bedrockSession.mappedDialog != null) " (auto-mapped from dialog)" else ""
            sender info "bedrock form: ${bedrockSession.presentation::class.simpleName}$mapped, page ${bedrockSession.page + 1}".verbatim()
            return Command.SINGLE_SUCCESS
        }
        // The view belongs to the player's region thread; the report is made there and sent from there.
        target.scheduler.run(plugin, {
            val lines = buildList {
                val p = view!!.profile
                add("client: ${p.edition.name.lowercase()} (${p.os.name.lowercase()}, ${p.input.name.lowercase()}, ${p.ui.name.lowercase()})")
                addAll(view.inspect())
            }
            sender info toolMsg.inspectHeader(plugin.filler, target.name, view!!.name)
            lines.take(toolMsg.inspectShown).forEach { sender info it.verbatim() }
            if (lines.size > toolMsg.inspectShown) {
                sender info toolMsg.inspectMore(plugin.filler, lines.size - toolMsg.inspectShown)
                plugin.logger.info(lines.joinToString("\n"))
            }
        }, null)
        return Command.SINGLE_SUCCESS
    }

    private fun client(ctx: CommandContext<CommandSourceStack>, target: Player?): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        if (target == null) {
            sender fail menuMsg.playerOnly
            return Command.SINGLE_SUCCESS
        }
        val profile = Clients.profile(target)
        val dialogs = if (Clients.dialogs(target)) "yes" else if (profile.isBedrock && plugin.bedrockForms.available) "bedrock form" else "no"
        sender info toolMsg.clientInfo(plugin.filler,
            target.name,
            profile.edition.name.lowercase(),
            "${profile.os.name.lowercase()}/${profile.device.name.lowercase()}",
            profile.input.name.lowercase(),
            profile.ui.name.lowercase(),
            dialogs,
        )
        return Command.SINGLE_SUCCESS
    }

    /**
     * Prints the link to the web editor. Uses the direct HTTP endpoint if `editor.enabled` is on, otherwise opens a short
     * 12-character end-to-end encrypted relay session (default: `https://menu.xali.to/relay`), falling back to an offline
     * `#data=` link only when both are disabled. Saved menus write to disk without reloading until `/xmenu reload` unless
     * [autoReload] (`--auto-reload`) is set.
     */
    private fun edit(ctx: CommandContext<CommandSourceStack>, requested: String?, autoReload: Boolean): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        // A bare name that only one namespace has is the id of that menu: the editor lists and opens menus by id.
        val menu = requested?.let { plugin.editor.menus.resolve(it) ?: it }
        val messages = cmdMsg.edit
        val settings = plugin.config.data.editor
        val template = if (autoReload) messages.linkServerAutoReload else messages.linkServer
        val player = sender as? Player
        val ownerIp = player?.address?.address?.hostAddress
        val ownerUuid = player?.uniqueId
        if (plugin.editor.running) {
            val token = plugin.editor.sessions.create(sender.name, autoReload = autoReload, initialMenu = menu, ownerIp = ownerIp, ownerUuid = ownerUuid)
            val address = settings.publicUrl.ifBlank { "http://${settings.host}:${settings.port}" }
            val link = EditorLink.server(settings.site, address, token, menu)
            sender.sendMessage(linkMessage(template.replace("{minutes}", settings.sessionMinutes.toString()), link))
            return Command.SINGLE_SUCCESS
        }
        if (settings.relay.url.isNotBlank()) {
            plugin.server.asyncScheduler.runNow(plugin) {
                when (val started = plugin.relay.start(sender.name, menu, readOnly = false, shared = false, autoReload = autoReload, ownerIp = ownerIp, ownerUuid = ownerUuid)) {
                    is EditorRelay.Started.Failed -> sender fail messages.shareFailed(plugin.filler, started.reason)
                    is EditorRelay.Started.Ok -> sender.sendMessage(linkMessage(template.replace("{minutes}", settings.sessionMinutes.toString()), started.link))
                }
            }
            return Command.SINGLE_SUCCESS
        }
        if (menu == null) {
            sender fail messages.needsMenu
            return Command.SINGLE_SUCCESS
        }
        val json = plugin.editor.menus.read(menu)?.render(ConfigRenderOptions.concise())
        if (json == null) {
            sender fail menuMsg.unknown(plugin.filler, menu)
            return Command.SINGLE_SUCCESS
        }
        val link = EditorLink.data(settings.site, menu, json)
        if (link == null) {
            sender fail messages.tooBig(plugin.filler, menu)
            return Command.SINGLE_SUCCESS
        }
        sender.sendMessage(linkMessage(messages.linkData.replace("{menu}", menu.verbatim()), link))
        sender info messages.dataHint
        return Command.SINGLE_SUCCESS
    }

    private fun stopEditing(ctx: CommandContext<CommandSourceStack>): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val owner = sender.name.takeIf { sender is Player }
        val direct = plugin.editor.sessions.clearEdit(owner)
        plugin.server.asyncScheduler.runNow(plugin) { sender info cmdMsg.edit.editStopped(plugin.filler, direct + plugin.relay.stop(owner, shared = false)) }
        return Command.SINGLE_SUCCESS
    }

    /** Prints a shared link to the editor (via relay if configured, otherwise via the direct HTTP endpoint). Saves require admin approval. */
    private fun share(ctx: CommandContext<CommandSourceStack>, requested: String?, readOnly: Boolean): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val menu = requested?.let { plugin.editor.menus.resolve(it) ?: it }
        val messages = cmdMsg.edit
        val settings = plugin.config.data.editor
        val template = if (readOnly) messages.shareLinkReadOnly else messages.shareLink
        val player = sender as? Player
        val ownerIp = player?.address?.address?.hostAddress
        val ownerUuid = player?.uniqueId
        if (settings.relay.url.isNotBlank()) {
            // Opening a session is a request to the relay, which waits for an answer, so it is not made on the server's thread.
            plugin.server.asyncScheduler.runNow(plugin) {
                when (val started = plugin.relay.start(sender.name, menu, readOnly = readOnly, shared = true, ownerIp = ownerIp, ownerUuid = ownerUuid)) {
                    is EditorRelay.Started.Failed -> sender fail messages.shareFailed(plugin.filler, started.reason)
                    is EditorRelay.Started.Ok -> sender.sendMessage(linkMessage(template.replace("{minutes}", settings.sessionMinutes.toString()), started.link))
                }
            }
            return Command.SINGLE_SUCCESS
        }
        if (plugin.editor.running) {
            val token = plugin.editor.sessions.create(sender.name, shared = true, readOnly = readOnly, initialMenu = menu, ownerIp = ownerIp, ownerUuid = ownerUuid)
            val address = settings.publicUrl.ifBlank { "http://${settings.host}:${settings.port}" }
            val link = EditorLink.server(settings.site, address, token, menu)
            sender.sendMessage(linkMessage(template.replace("{minutes}", settings.sessionMinutes.toString()), link))
            return Command.SINGLE_SUCCESS
        }
        sender fail messages.shareOff
        return Command.SINGLE_SUCCESS
    }

    private fun stopSharing(ctx: CommandContext<CommandSourceStack>): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val owner = sender.name.takeIf { sender is Player }
        val direct = plugin.editor.sessions.clearShared(owner)
        plugin.server.asyncScheduler.runNow(plugin) { sender info cmdMsg.edit.shareStopped(plugin.filler, direct + plugin.relay.stop(owner, shared = true)) }
        return Command.SINGLE_SUCCESS
    }

    /** Lists the edits that came through shared links or failed IP verification. */
    private fun edits(ctx: CommandContext<CommandSourceStack>): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val messages = cmdMsg.edit
        val waiting = plugin.editor.pending.list()
        if (waiting.isEmpty()) { sender info messages.editsNone; return Command.SINGLE_SUCCESS }
        sender info messages.editsHeader(plugin.filler, waiting.size)
        val now = System.currentTimeMillis()
        for (edit in waiting) {
            val mins = (now - edit.at) / 60_000
            if (edit.reason == "shared link") {
                sender info messages.editsLine(plugin.filler, edit.id, edit.from, edit.name, edit.problems.size, mins)
            } else {
                sender info messages.editsLineReason(plugin.filler, edit.id, edit.from, edit.name, edit.problems.size, mins, edit.reason)
            }
            if (edit.privilegedTotal > 0 || edit.privilegedTruncated) {
                val preview = edit.privileged.take(5).joinToString("; ")
                val suffix = if (edit.privilegedTotal > 5) "; ... (+${edit.privilegedTotal - 5} more)" else ""
                sender warn messages.editsPrivileged(plugin.filler, edit.privilegedTotal, "$preview$suffix")
            }
        }
        return Command.SINGLE_SUCCESS
    }

    /** Shows the source IP, reason, problems, and any privileged actions of pending edit [id] without applying or dropping it. */
    private fun inspectEdit(ctx: CommandContext<CommandSourceStack>, id: Int): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val messages = cmdMsg.edit
        val edit = plugin.editor.pending.get(id)
        if (edit == null) { sender fail messages.editsUnknown(plugin.filler, id); return Command.SINGLE_SUCCESS }
        val mins = (System.currentTimeMillis() - edit.at) / 60_000
        sender info messages.editsInspectHeader(plugin.filler, edit.id, edit.name, edit.from, edit.reason, mins)
        edit.clientIp?.let { sender info messages.editsInspectIp(plugin.filler, it) }
        val scan = mc.xalitoria.menu.paper.editor.EditorGuard.scanPrivilegedActions(edit.menu, limit = 50)
        if (!scan.scannedAll) {
            sender warn "Scan could not inspect the entire menu (nesting or size limit reached); review the file manually before applying.".verbatim()
        } else if (scan.totalFound == 0) {
            sender pass messages.editsInspectClean
        } else {
            val preview = scan.actions.take(10).joinToString("; ")
            val suffix = if (scan.totalFound > 10) "; ... (+${scan.totalFound - 10} more)" else ""
            sender warn messages.editsPrivileged(plugin.filler, scan.totalFound, "$preview$suffix")
            for (action in scan.actions) sender info "  - $action".verbatim()
            if (scan.truncated) {
                sender warn "  ...and ${scan.totalFound - scan.actions.size} more privileged action(s) not shown.".verbatim()
            }
        }
        if (edit.problems.isNotEmpty()) sender.problems(edit.name, edit.problems)
        return Command.SINGLE_SUCCESS
    }

    /** Writes edit [id] over its menu, as a save of the editor does. */
    private fun applyEdit(ctx: CommandContext<CommandSourceStack>, id: Int): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val messages = cmdMsg.edit
        val edit = plugin.editor.pending.take(id)
        if (edit == null) { sender fail messages.editsUnknown(plugin.filler, id); return Command.SINGLE_SUCCESS }
        val scan = mc.xalitoria.menu.paper.editor.EditorGuard.scanPrivilegedActions(edit.menu)
        if (!scan.scannedAll) {
            sender fail messages.editsRefused(plugin.filler, id, "menu structure is too complex to verify privileged actions")
            return Command.SINGLE_SUCCESS
        }
        when (val result = plugin.editor.menus.save(edit.name, edit.menu, reload = true)) {
            is EditorMenus.Result.Refused -> { sender fail messages.editsRefused(plugin.filler, id, result.reason); return Command.SINGLE_SUCCESS }
            is EditorMenus.Result.Ok -> {
                val ipNote = edit.clientIp?.let { " (ip=$it)" }.orEmpty()
                plugin.logger.info("${sender.name} applied edit #$id of '${edit.name}' by ${edit.from} [${edit.reason}]$ipNote")
                sender pass messages.editsApplied(plugin.filler, id, edit.name, "")
                if (result.problems.isNotEmpty()) sender.problems(edit.name, result.problems)
            }
        }
        return Command.SINGLE_SUCCESS
    }

    private fun dropEdit(ctx: CommandContext<CommandSourceStack>, id: Int): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val edit = plugin.editor.pending.take(id)
        sender info (if (edit == null) cmdMsg.edit.editsUnknown(plugin.filler, id) else cmdMsg.edit.editsDropped(plugin.filler, id))
        return Command.SINGLE_SUCCESS
    }

    /** Pushes local menu [name] to another XaliMenu server using that target server's `/xmenu edit` or `/xmenu share` link/code. */
    private fun pushMenu(ctx: CommandContext<CommandSourceStack>, requested: String, rawTarget: String): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        val messages = cmdMsg.edit
        val menu = plugin.editor.menus.read(requested)
        if (menu == null) {
            sender fail menuMsg.unknown(plugin.filler, requested)
            return Command.SINGLE_SUCCESS
        }
        // The other server has its own folders and plugins: the menu goes there under its name, in the root, and not under a namespace.
        val name = (plugin.editor.menus.resolve(requested) ?: requested).substringAfterLast(':')
        val settings = plugin.config.data.editor
        val fallbackRelay = settings.relay.url.trim().ifEmpty { EditorRelay.defaultRelay(settings.site) }
        val target = EditorPush.parseTarget(rawTarget, fallbackRelay)
        if (target == null) {
            sender fail messages.pushInvalid
            return Command.SINGLE_SUCCESS
        }
        plugin.server.asyncScheduler.runNow(plugin) {
            when (val res = EditorPush.push(target, name, menu, sender.name)) {
                is EditorPush.Result.Saved -> {
                    sender pass (if (res.reloaded) messages.pushSavedReloaded(plugin.filler, name) else messages.pushSaved(plugin.filler, name))
                    if (res.problems.isNotEmpty()) sender.problems(name, res.problems)
                }
                is EditorPush.Result.Held -> {
                    sender info messages.pushHeld(plugin.filler, name, res.id, (res.reason ?: "approval required"))
                    if (res.problems.isNotEmpty()) sender.problems(name, res.problems)
                }
                is EditorPush.Result.Failed -> sender fail messages.pushFailed(plugin.filler, name, res.reason)
            }
        }
        return Command.SINGLE_SUCCESS
    }

    /**
     * [template] with `{link}` replaced by [link], which is added as plain text (its `&` and `=` must not be read as formatting)
     * and clicks open the address.
     */
    private fun linkMessage(template: String, link: String): Component {
        val before = template.substringBefore("{link}").toComponent()
        val after = template.substringAfter("{link}", "").toComponent()
        val address = Component.text(link, NamedTextColor.AQUA)
            .clickEvent(ClickEvent.openUrl(link))
            .hoverEvent(HoverEvent.showText(cmdMsg.edit.clickToOpen.toComponent()))
        return before.append(address).append(after)
    }

    /** Opens [menu] for [target], or for the sender if it is a player and no target is given. */
    private fun open(ctx: CommandContext<CommandSourceStack>, menu: String, target: Player?, args: List<String> = emptyList()): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS
        if (plugin.menus.menu(menu) == null) {
            sender fail menuMsg.unknown(plugin.filler, menu)
            return Command.SINGLE_SUCCESS
        }
        val player = target ?: sender as? Player
        if (player == null) {
            sender fail menuMsg.playerOnly
            return Command.SINGLE_SUCCESS
        }
        plugin.menus.open(player, menu, args)
        if (player !== sender) sender pass menuMsg.opened(plugin.filler, menu, player.name)
        return Command.SINGLE_SUCCESS
    }

    /** The rest of the line is the folder, so a path needs no quoting. */
    private fun folder(overwrite: Boolean) = Commands
        .argument("folder", StringArgumentType.greedyString())
        .executes { import(it, StringArgumentType.getString(it, "folder"), overwrite) }

    private fun invokedLabel(ctx: CommandContext<CommandSourceStack>): String =
        ctx.input.trimStart().removePrefix("/").substringBefore(' ').substringAfter(':').ifBlank { "xalimenu" }

    private fun CommandSender.help(label: String = "xalimenu") {
        if (allowed()) this send cmdMsg.help(plugin.filler, label)
    }

    /** Whether this sender may use the subcommands, telling them if not. */
    private fun CommandSender.allowed(): Boolean {
        if (hasPermission(Permissions.ADMIN)) return true
        debug("/xmenu denied for {0}: missing {1}", name, Permissions.ADMIN)
        this fail cmdMsg.noPermission
        return false
    }

    private fun import(ctx: CommandContext<CommandSourceStack>, folder: String?, overwrite: Boolean): Int {
        val sender = ctx.source.sender
        if (!sender.allowed()) return Command.SINGLE_SUCCESS

        val source = folder?.let(Path::of) ?: plugin.server.pluginsFolder.toPath().resolve("DeluxeMenus")
        if (!source.isDirectory()) {
            sender fail msg.notAFolder(plugin.filler, source.toString())
            return Command.SINGLE_SUCCESS
        }

        // Reading and converting the files is slow-ish disk work and touches no world, so it stays off the region threads.
        debug("{0} imports DeluxeMenus from {1} (overwrite={2})", sender.name, source, overwrite)
        plugin.scope.launch {
            try {
                import(sender, source, overwrite)
            } catch (e: Exception) {
                plugin.logger.fail("Importing from ${source.toString().verbatim()} failed", e)
                sender fail msg.failed(plugin.filler, (e.message ?: e::class.simpleName.orEmpty()))
            }
        }
        return Command.SINGLE_SUCCESS
    }

    private suspend fun import(sender: CommandSender, source: Path, overwrite: Boolean) = withContext(Dispatchers.IO) {
        val importer = DeluxeMenusImporter(MenuFormat(plugin.registry.module), BukkitMaterials)
        val report = importer.read(source)
        val target = plugin.dataPath.resolve("menus")
        val written = importer.write(report, target, overwrite)

        report.failures.forEach { sender fail it.verbatim() }
        if (report.menus.isEmpty()) {
            sender warn msg.nothing(plugin.filler, source.toString())
            return@withContext
        }
        sender pass msg.imported(plugin.filler, written.written.size, report.menus.size, target.toString())
        if (written.written.isNotEmpty()) plugin.menus.load()
        if (written.skipped.isNotEmpty()) {
            sender warn msg.kept(plugin.filler, written.skipped.size, written.skipped.joinToString { it.fileName.toString() })
        }

        val notes = report.menus.flatMap { imported -> imported.warnings.map { "${imported.name}: $it" } }
        if (notes.isNotEmpty()) {
            sender warn msg.notes(plugin.filler, notes.size)
            notes.take(msg.notesShown).forEach { sender info it.verbatim() }
            if (notes.size > msg.notesShown) sender info msg.more(plugin.filler, notes.size - msg.notesShown)
            plugin.logger.warn(msg.notes(plugin.filler, notes.size) + "\n" + notes.joinToString("\n") { "- ${it.verbatim()}" })
        }
    }
}
