package mc.xalitoria.menu.paper.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.arguments.BoolArgumentType.getBool
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.arguments.StringArgumentType.getString
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.xalitoria.util.paper.suggestMatching
import com.xalitoria.util.paper.visiblePlayerNames
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.info
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.message.warn
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import net.xalitoria.menu.Scope
import net.xalitoria.menu.Variable
import org.bukkit.command.CommandSender
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import kotlin.time.Duration

/**
 * `/xvar get|set|rem|inc|dec|mul|div <name> ...` for the global variables and `/xvarp <player> get|set|...` for the
 * personal ones of a player, who may be offline if they have been on the server. `set` takes a time after the value
 * (`30m`, `1h`, `2d`) to make the variable expire, and `true`/`false` after that for whether to replace one that exists.
 */
object VariableCommand {
    private val plugin get() = XaliMenu.INSTANCE
    private val variables get() = plugin.variables
    private val msg get() = plugin.messageConfig.data.commands.variable
    private val noPermission get() = plugin.messageConfig.data.commands.noPermission

    private fun <T : ArgumentBuilder<CommandSourceStack, T>> T.executor(block: CommandContext<CommandSourceStack>.(CommandSender) -> Unit): T =
        executes { ctx ->
            val sender = ctx.source.sender
            if (sender.hasPermission(Permissions.ADMIN)) ctx.block(sender) else sender fail noPermission
            Command.SINGLE_SUCCESS
        }

    fun register(registrar: Commands) {
        literal("xvar")
            .requires { it.sender.hasPermission(Permissions.ADMIN) }
            .executor { it send msg.help() }
            .also { root -> operations { _, _ -> Scope.Global }.forEach(root::then) }
            .let { registrar.register(it.build(), "Reads and changes global variables", listOf("var")) }

        literal("xvarp")
            .requires { it.sender.hasPermission(Permissions.ADMIN) }
            .executor { it send msg.help() }
            .then(argument("player", StringArgumentType.word())
                .suggests { ctx, builder -> builder.suggestMatching(plugin.server.visiblePlayerNames(ctx.source.sender)) }
                .executor { it send msg.help() }
                .also { node ->
                    operations { ctx, notify ->
                        val name = getString(ctx, "player")
                        val id = plugin.server.getPlayerExact(name)?.uniqueId ?: plugin.server.getOfflinePlayerIfCached(name)?.uniqueId
                        if (id == null && notify) ctx.source.sender fail msg.unknownPlayer(plugin.filler, name)
                        id?.let(Scope::Player)
                    }.forEach(node::then)
                }
            )
            .let { registrar.register(it.build(), "Reads and changes the variables of a player", listOf("varp")) }
    }

    /** The subcommands, which act on what [scope] says (null if it has already told the sender why there is none). */
    private fun operations(scope: (CommandContext<CommandSourceStack>, Boolean) -> Scope?): List<ArgumentBuilder<CommandSourceStack, *>> {
        fun name() = argument("name", StringArgumentType.word())
            .suggests { ctx, builder -> builder.suggestMatching(scope(ctx, false)?.let(variables::names).orEmpty()) }

        /** Runs [action] on the variable [label] if there is a scope and the variable's store is ready. */
        fun run(ctx: CommandContext<CommandSourceStack>, sender: CommandSender, label: String, action: (Scope) -> Unit) {
            val owner = scope(ctx, true) ?: return
            if (!variables.isAvailable(label)) sender fail msg.unavailable(plugin.filler, label) else action(owner)
        }

        fun numeric(cmd: String, change: (BigDecimal, BigDecimal) -> BigDecimal) = literal(cmd)
            .then(name()
                .then(argument("amount", StringArgumentType.word()).executor { sender ->
                    val label = getString(this, "name")
                    val rawAmount = getString(this, "amount")
                    val amount = Variable.parseNumber(rawAmount)
                    run(this, sender, label) { owner ->
                        if (amount == null) sender fail msg.notANumber(plugin.filler, rawAmount)
                        else if (variables.change(owner, label) { change(it, amount) }) sender pass msg.changed(plugin.filler, label, variables[owner, label]?.value.orEmpty())
                        else sender fail msg.notANumber(plugin.filler, label)
                    }
                })
            )

        fun set(ctx: CommandContext<CommandSourceStack>, sender: CommandSender, time: String?, replace: Boolean) {
            val label = getString(ctx, "name")
            val value = getString(ctx, "value")
            val duration = time?.let(Duration::parseOrNull)
            if (time != null && (duration == null || !duration.isPositive())) return sender fail msg.invalidTime(plugin.filler, time)
            debug("{0} sets {1} to '{2}' (expiry {3}, replace {4})", sender.name, label, value, time, replace)
            run(ctx, sender, label) { owner ->
                val expiry = duration?.let { Instant.now().plusMillis(it.inWholeMilliseconds) }
                if (variables.set(owner, label, value, expiry, replace)) sender pass msg.set(plugin.filler, label, value)
                else sender warn msg.kept(plugin.filler, label)
            }
        }

        val get = literal("get")
            .then(name().executor { sender ->
                val label = getString(this, "name")
                run(this, sender, label) { owner ->
                    val value = variables[owner, label]?.value
                    if (value == null) sender warn msg.unset(plugin.filler, label) else sender info msg.got(plugin.filler, label, value)
                }
            })

        val set = literal("set")
            .then(name()
                .then(argument("value", StringArgumentType.string())
                    .executor { set(this, it, null, replace = true) }
                    .then(argument("time", StringArgumentType.word())
                        .executor { set(this, it, getString(this, "time"), replace = true) }
                        .then(argument("replace", BoolArgumentType.bool()).executor {
                            set(this, it, getString(this, "time"), getBool(this, "replace"))
                        })
                    )
                )
            )

        val rem = literal("rem")
            .then(name().executor { sender ->
                val label = getString(this, "name")
                run(this, sender, label) { owner ->
                    if (variables.remove(owner, label)) sender pass msg.removed(plugin.filler, label) else sender warn msg.missing(plugin.filler, label)
                }
            })

        return listOf(
            get, set, rem,
            numeric("inc") { a, b -> a + b },
            numeric("dec") { a, b -> a - b },
            numeric("mul") { a, b -> (a * b).setScale(8, RoundingMode.HALF_UP) },
            numeric("div") { a, b -> if (b.signum() == 0) throw ArithmeticException("division by zero") else a.divide(b, 8, RoundingMode.HALF_UP) },
        )
    }
}
