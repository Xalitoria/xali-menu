package mc.xalitoria.menu.paper.action

import net.xalitoria.menu.model.Within
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.condition.PlayerConditions
import mc.xalitoria.menu.paper.runtime.Clients
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Prompt
import mc.xalitoria.menu.paper.runtime.hasPlaceholder
import net.xalitoria.menu.Action
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.model.DurationAsString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val MAX_LENGTH = 1024

/** The actions that ask the viewer for something, and the ones for the groups and meta data of a permission plugin. */
object Social {
    fun register(registry: TypeRegistry) {
        registry.action<Input>()
        registry.action<Group>()
        registry.action<Meta>()
        registry.action<Cooldown>()
    }

    /**
     * Closes the menu and asks the viewer to type something. [mode] says where: a dialog with a text field on clients that
     * have them, an anvil's rename field on older ones (found through ViaVersion), or in chat. What they type is not said in
     * chat; it runs [then] as `{input}`. Typing [cancel] (or waiting longer than [timeout]) runs [onCancel] instead, and so do
     * the cancel button of the dialog and leaving the anvil. With [match], a regular expression the whole reply must fit,
     * anything else is turned down with [invalid] and the viewer may try again. [title] is what the dialog and the anvil are
     * called (the [prompt] when it is empty), [initial] what is already in the field, [submit] the label of the dialog's
     * confirm button, and [maxLength] how long the reply may be.
     */
    @Serializable @SerialName("input")
    data class Input(
        val prompt: String,
        val then: List<Action>,
        val mode: Mode = Mode.AUTO,
        val title: String = "",
        val initial: String = "",
        val submit: String = "Confirm",
        @Within(min = 1, max = 1024, strict = true)
        val maxLength: Int = 256,
        val cancel: String = "Cancel",
        val onCancel: List<Action> = [],
        @Serializable(with = DurationAsString::class)
        val timeout: Duration = 30.seconds,
        val match: String? = null,
        val invalid: String? = null,
    ) : Action {
        /**
         * `AUTO` uses a Bedrock form for Bedrock clients, a dialog for Java 1.21.6+, and an anvil for older Java
         * clients; `DIALOG`, `ANVIL`, `CHAT` and `FORM` ask for that channel directly.
         */
        enum class Mode { AUTO, DIALOG, ANVIL, CHAT, FORM }

        init {
            require(then.isNotEmpty()) { "input needs actions to run with the reply" }
            require(cancel.isNotBlank()) { "cancel can't be empty" }
            require(maxLength in 1..MAX_LENGTH) { "maxLength must be from 1 to $MAX_LENGTH" }
            require(hasPlaceholder(initial) || initial.length <= maxLength) { "initial is longer than maxLength" }
            match?.let { Regex(it) }
        }

        override fun run(ctx: MenuContext) {
            val plugin = XaliMenu.INSTANCE
            val canForm = Clients.isBedrock(ctx.player) && plugin.bedrockForms.available
            val channel = when (mode) {
                Mode.CHAT -> Prompt.Channel.CHAT
                Mode.ANVIL -> Prompt.Channel.ANVIL
                Mode.DIALOG -> if (Clients.dialogs(ctx.player)) Prompt.Channel.DIALOG else Prompt.Channel.ANVIL
                Mode.FORM -> if (canForm) Prompt.Channel.FORM else if (Clients.dialogs(ctx.player)) Prompt.Channel.DIALOG else Prompt.Channel.ANVIL
                Mode.AUTO -> when {
                    canForm && plugin.config.data.bedrock.inputForms -> Prompt.Channel.FORM
                    Clients.dialogs(ctx.player) -> Prompt.Channel.DIALOG
                    else -> Prompt.Channel.ANVIL
                }
            }
            val sourceMenu = ctx.menu?.let { plugin.menus.menu(it)?.menu }
            val asked = Prompt(
                ctx as Context, then, onCancel, cancel, match?.let(::Regex), invalid,
                channel, title.ifEmpty { prompt }, initial, submit, maxLength, sourceMenu,
            )
            ctx.close()
            plugin.inputs.ask(asked)
            var activePrompt = asked
            // The menu closes on the player's next tick, which would close a window opened before it.
            when (channel) {
                Prompt.Channel.CHAT -> ctx.player.sendMessage(ctx.component(prompt))
                Prompt.Channel.DIALOG -> ctx.runLater(1) { if (plugin.inputs.waiting(asked)) plugin.dialogs.show(asked) }
                Prompt.Channel.ANVIL -> ctx.runLater(1) { if (plugin.inputs.waiting(asked)) plugin.anvils.show(asked) }
                Prompt.Channel.FORM -> ctx.runLater(3) {
                    if (ctx.player.isOnline && plugin.inputs.waiting(asked) && !plugin.bedrockForms.showInput(asked)) {
                        // Fall back to chat if the Bedrock form could not be sent.
                        val fallback = Prompt(ctx, then, onCancel, cancel, match?.let(::Regex), invalid, Prompt.Channel.CHAT, title.ifEmpty { prompt }, initial, submit, maxLength, sourceMenu)
                        activePrompt = fallback
                        plugin.inputs.ask(fallback)
                        ctx.player.sendMessage(ctx.component(prompt))
                    }
                }
            }
            ctx.runLater((timeout.inWholeMilliseconds / 50).coerceAtLeast(1)) { plugin.inputs.expire(activePrompt) }
        }
    }

    /** Puts the viewer in the permission group [name], or with [take] takes them out of it, through Vault. */
    @Serializable @SerialName("group")
    data class Group(val name: String, val take: Boolean = false) : Action {
        override fun run(ctx: MenuContext) {
            if (XaliMenu.economy?.group(ctx.player, ctx.parse(name), take) != true) {
                debug("No permission provider changed the group {0} of {1}", name, ctx.player.name)
                ctx.abort()
            }
        }
    }

    /**
     * Sets the LuckPerms meta [key] of the viewer to [value], or without a value removes it. LuckPerms has to be installed.
     * It is done through its command, which does the saving and the telling of other servers.
     */
    @Serializable @SerialName("meta")
    data class Meta(val key: String, val value: String? = null) : Action {
        override fun run(ctx: MenuContext) {
            val server = ctx.player.server
            if (!server.pluginManager.isPluginEnabled("LuckPerms")) {
                debug("LuckPerms isn't installed, so the meta {0} of {1} stays", key, ctx.player.name)
                ctx.abort()
            }
            val name = ctx.player.name
            val meta = ctx.parse(key).trim()
            require(meta.isNotEmpty() && meta.none { it.isWhitespace() }) { "'$meta' isn't a meta key" }
            ctx.console(if (value == null) "lp user $name meta unset $meta" else "lp user $name meta set $meta ${quote(ctx.parse(value))}")
        }
    }

    /**
     * Starts the cooldown [key] for the viewer (or for everybody with [scope] `GLOBAL`), which the `cooldown` condition
     * with the same key holds off until [duration] has passed. Without a [duration] it never ends, which makes a thing
     * that can be done once. The state is the variable `cooldown_<key>`, so it is kept where the variables are. With
     * [replace] false (the default), starting an already-running cooldown aborts in one atomic step, preventing two
     * players on different Folia regions from claiming the same `GLOBAL` cooldown at once; set [replace] true to reset
     * or extend an active cooldown.
     */
    @Serializable @SerialName("cooldown")
    data class Cooldown(
        val key: String,
        @Serializable(with = DurationAsString::class)
        val duration: Duration? = null,
        val scope: PlayerConditions.VariableExists.Scope = PlayerConditions.VariableExists.Scope.PLAYER,
        val replace: Boolean = false,
    ) : Action {
        init {
            require(key.isNotBlank()) { "a cooldown needs a key" }
            require(duration == null || duration.isPositive()) { "duration must be positive" }
        }

        override fun run(ctx: MenuContext) {
            val variables = XaliMenu.INSTANCE.variables
            val name = PlayerConditions.variable(ctx.parse(key))
            val owner = if (scope == PlayerConditions.VariableExists.Scope.GLOBAL) net.xalitoria.menu.Scope.Global
            else net.xalitoria.menu.Scope.Player(ctx.player.uniqueId)
            val until = duration?.let { java.time.Instant.now().plusMillis(it.inWholeMilliseconds) }
            if (!variables.isAvailable(name) || !variables.set(owner, name, "1", until, replace)) {
                debug("Could not start the cooldown {0} for {1}", name, ctx.player.name)
                ctx.abort()
            }
        }
    }

    /** [value] as one argument of a command: in quotes if it has a space, with quotes and backslashes taken out. */
    fun quote(value: String): String {
        val clean = value.replace("\\", "").replace("\"", "").filter { !it.isISOControl() }
        return if (clean.any { it.isWhitespace() } || clean.isEmpty()) "\"$clean\"" else clean
    }
}
