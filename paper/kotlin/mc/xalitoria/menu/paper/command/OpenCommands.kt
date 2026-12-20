package mc.xalitoria.menu.paper.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.arguments.StringArgumentType.getString
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.xalitoria.util.paper.visiblePlayerNames
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.info
import com.xalitoria.util.message.warn
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.runtime.MenuArgs
import org.bukkit.command.CommandSender
import org.bukkit.command.PluginIdentifiableCommand
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture

/**
 * The commands that open menus: each one-word entry of a menu's `commands`, unless the menu sets `register = false`.
 * The rest are caught as the player types them (see [mc.xalitoria.menu.paper.runtime.MenuListener]). The words after the
 * label are the menu's `args`.
 */
object OpenCommands {
    private val plugin get() = XaliMenu.INSTANCE

    /** The labels registered, which Paper can only change when the server starts. */
    var registered: Set<String> = emptySet()
        private set

    fun register(registrar: Commands) {
        // Load extensions whose required plugins are already enabled so their shipped menus can claim Brigadier commands too.
        plugin.extensions.ensureLoaded()
        // Plugins and extensions may have registered folders of menus since the labels were first read.
        plugin.menus.scan()
        val labels = plugin.menus.registered()
        // Free labels another plugin already holds: Paper never replaces another plugin's command, and a menu command should win.
        val known = plugin.server.commandMap.knownCommands
        val replaced = labels.keys.filter { label ->
            val holder = known.remove(label) ?: return@filter false
            (holder as? PluginIdentifiableCommand)?.plugin.let { it != null && it != plugin }
        }
        if (replaced.isNotEmpty()) plugin.logger info "/${replaced.joinToString(", /")} now open XaliMenu's menus instead of another plugin's command."
        for ((key, value) in labels) {
            val node = literal(key)
                .executes { open(it.source, value, "") }
                .then(argument("args", StringArgumentType.greedyString())
                    .suggests { ctx, builder -> suggest(ctx.source.sender, value, builder) }
                    .executes { open(it.source, value, getString(it, "args")) }
                )
                .build()
            val taken = registrar.register(node, "Opens the menu $value", emptyList())
            if (key !in taken) plugin.logger warn "/$key could not be registered for the menu '$value'; it is still /xalimenu:$key."
        }
        registered = labels.keys
    }

    /** The words for the argument being typed; they replace only that word, not the ones before it. */
    private fun suggest(sender: CommandSender, menu: String, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
        val definition = plugin.menus.menu(menu)?.menu ?: return builder.buildFuture()
        val typed = builder.remaining
        val words = typed.split(' ')
        val offered = MenuArgs.suggestions(definition.args, definition.complete, words) { kind ->
            when (kind) {
                "@players" -> plugin.server.visiblePlayerNames(sender)
                "@worlds" -> plugin.server.worlds.map { it.name }
                else -> plugin.registry.completer(kind.removePrefix("@"))?.let { runCatching { it.suggest(sender) }.getOrNull() }.orEmpty()
            }
        }
        val word = builder.createOffset(builder.start + typed.length - words.last().length)
        offered.forEach(word::suggest)
        return word.buildFuture()
    }

    private fun open(source: CommandSourceStack, menu: String, args: String): Int {
        val player = source.sender as? Player ?: run {
            source.sender fail plugin.messageConfig.data.commands.menu.playerOnly
            return Command.SINGLE_SUCCESS
        }
        // Looked up again by name, so a menu reloaded since the command was registered is the one that opens.
        plugin.menus.open(player, menu, args.split(' ').filter { it.isNotEmpty() })
        return Command.SINGLE_SUCCESS
    }
}
