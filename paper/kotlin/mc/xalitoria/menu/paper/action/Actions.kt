package mc.xalitoria.menu.paper.action

import com.xalitoria.util.message.fail
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.MenuClicks
import mc.xalitoria.menu.paper.runtime.formatConsoleCommand
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.xalitoria.menu.Action
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.Variables
import net.xalitoria.menu.model.DurationAsString
import net.xalitoria.menu.model.Within
import net.xalitoria.menu.model.WithinRange
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import kotlin.random.Random
import kotlin.time.Duration
import net.kyori.adventure.sound.Sound as AdventureSound
import net.xalitoria.menu.Scope as VariableScope
import net.xalitoria.menu.Variable as StoredVariable

/**
 * The actions XaliMenu comes with. Text may hold colors (legacy codes, hex, CMI gradients, MiniMessage) and placeholders:
 * PlaceholderAPI's, and `{name}` for the menu's arguments.
 */
object Actions {
    fun register(registry: TypeRegistry) {
        registry.action<Player>()
        registry.action<Console>()
        registry.action<Chat>()
        registry.action<Message>()
        registry.action<Broadcast>()
        registry.action<ActionBar>()
        registry.action<Json>()
        registry.action<Open>()
        registry.action<Close>()
        registry.action<Refresh>()
        registry.action<Page>()
        registry.action<Connect>()
        registry.action<Money>()
        registry.action<Experience>()
        registry.action<Permission>()
        registry.action<Sound>()
        registry.action<Delay>()
        registry.action<Chance>()
        registry.action<Stop>()
        registry.action<Variable>()
        Flow.register(registry)
        Inventory.register(registry)
        Effects.register(registry)
        Social.register(registry)
    }

    /** The viewer runs [command]. */
    @Serializable @SerialName("player")
    data class Player(val command: String) : Action {
        override fun run(ctx: MenuContext) {
            val cleaned = ctx.parse(command).filterNot { it.isISOControl() }.trim().removePrefix("/")
            if (cleaned.isNotEmpty()) ctx.player.performCommand(cleaned)
        }
    }

    /** The console runs [command]. */
    @Serializable @SerialName("console")
    data class Console(val command: String) : Action {
        override fun run(ctx: MenuContext) = ctx.console(formatConsoleCommand(command, ctx))
    }

    /** The viewer says [text] in chat (leading `/` is rejected so chat actions cannot execute commands). */
    @Serializable @SerialName("chat")
    data class Chat(val text: String) : Action {
        override fun run(ctx: MenuContext) {
            val cleaned = ctx.parse(text).filterNot { it.isISOControl() }
            if (cleaned.isNotEmpty() && !cleaned.trimStart().startsWith('/')) ctx.player.chat(cleaned)
        }
    }

    /** Sends [text] to the viewer in chat. Colors, placeholders and `{name}` arguments are allowed. */
    @Serializable @SerialName("message")
    data class Message(val text: String) : Action {
        override fun run(ctx: MenuContext) = ctx.player.sendMessage(ctx.component(text))
    }

    /** Sends [text] in chat to every player on the server. */
    @Serializable @SerialName("broadcast")
    data class Broadcast(val text: String) : Action {
        override fun run(ctx: MenuContext) {
            ctx.player.server.broadcast(ctx.component(text))
        }
    }

    /** Shows [text] above the hotbar of the viewer. */
    @Serializable @SerialName("actionbar")
    data class ActionBar(val text: String) : Action {
        override fun run(ctx: MenuContext) = ctx.player.sendActionBar(ctx.component(text))
    }

    /** A component written as JSON, shown to the viewer or, with [broadcast], to everyone. */
    @Serializable @SerialName("json")
    data class Json(val json: String, val broadcast: Boolean = false) : Action {
        override fun run(ctx: MenuContext) {
            val escapeJson: (String) -> String = { value ->
                buildString(value.length) {
                    for (ch in value) when (ch) {
                        '\\' -> append("\\\\")
                        '"' -> append("\\\"")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\t' -> append("\\t")
                        else -> if (!ch.isISOControl()) append(ch)
                    }
                }
            }
            val rendered = (ctx as? Context)?.parseEscapingAll(json, escapeJson) ?: ctx.parse(json, escapeJson)
            val component = GsonComponentSerializer.gson().deserialize(rendered)
            if (broadcast) ctx.player.server.broadcast(component) else ctx.player.sendMessage(component)
        }
    }

    /** Opens the menu [menu], handing it [args] for its own `args`. Both [menu] and [args] may contain placeholders. */
    @Serializable @SerialName("open")
    data class Open(val menu: String, val args: List<String> = []) : Action {
        override fun run(ctx: MenuContext) = ctx.open(ctx.parse(menu), args.map(ctx::parse))
    }

    /** Closes the menu of the viewer. */
    @Serializable @SerialName("close")
    data object Close : Action {
        override fun run(ctx: MenuContext) = ctx.close()
    }

    /** Draws the open menu again, so items that depend on placeholders or requirements are re-evaluated. */
    @Serializable @SerialName("refresh")
    data object Refresh : Action {
        override fun run(ctx: MenuContext) = ctx.refresh()
    }

    /**
     * Turns the pages of a paged menu: [by] pages forward (negative: back), or [to] page `first`, `last` or a number from 1,
     * which may be a placeholder or `{name}` argument. It stops at the first and the last page. One of the two is needed.
     */
    @Serializable @SerialName("page")
    data class Page(val by: Int? = null, val to: String? = null) : Action {
        init {
            require((by == null) != (to == null)) { "page takes either 'by' or 'to'" }
        }

        override fun run(ctx: MenuContext) {
            if (by != null) return ctx.pageBy(by)
            when (val target = ctx.parse(to!!).trim().lowercase()) {
                "first" -> ctx.pageTo(1)
                "last" -> ctx.pageTo(Int.MAX_VALUE)
                else -> ctx.pageTo(target.toIntOrNull() ?: throw IllegalArgumentException("'$target' isn't a page"))
            }
        }
    }

    /** Sends the viewer to another server of the proxy, closing any open menu first so in-flight clicks cannot run during the transfer. */
    @Serializable @SerialName("connect")
    data class Connect(val server: String) : Action {
        override fun run(ctx: MenuContext) {
            XaliMenu.INSTANCE.menus.detachAndClose(ctx.player)
            val bytes = ByteArrayOutputStream().also {
                DataOutputStream(it).apply {
                    writeUTF("Connect")
                    writeUTF(ctx.parse(server))
                }
            }
            ctx.player.sendPluginMessage(XaliMenu.INSTANCE, "BungeeCord", bytes.toByteArray())
        }
    }

    /**
     * Pays [amount] to the viewer, or with [take] charges it. [amount] may be a placeholder. [currency] picks one of
     * the economy's currencies (VaultUnlocked has several); without it the default one is used.
     */
    @Serializable @SerialName("money")
    data class Money(val amount: String, val take: Boolean = false, val currency: String? = null) : Action {
        override fun run(ctx: MenuContext) {
            val raw = ctx.parse(amount)
            val value = MenuClicks.positiveDecimal(raw) ?: run {
                debug("Money amount '{0}' is not positive for {1}", raw, ctx.player.name)
                ctx.abort()
            }
            val economy = XaliMenu.economy
            val done = when {
                economy == null -> false
                take -> economy.withdraw(ctx.player, value, currency)
                else -> economy.deposit(ctx.player, value, currency)
            }
            if (!done) {
                debug("Could not {0} {1} for {2}", if (take) "take" else "give", value, ctx.player.name)
                ctx.abort()
            }
        }
    }

    /** Gives the viewer [amount] points of experience, or with [take] removes them. Aborts the list when the viewer has too few. */
    @Serializable @SerialName("experience")
    data class Experience(val amount: String, val take: Boolean = false) : Action {
        override fun run(ctx: MenuContext) {
            val raw = ctx.parse(amount)
            val value = MenuClicks.positiveInt(raw) ?: run {
                debug("Experience amount '{0}' is not a positive whole number for {1}", raw, ctx.player.name)
                ctx.abort()
            }
            val player = ctx.player
            if (take && player.calculateTotalExperiencePoints() < value) {
                debug("{0} has less than {1} experience", player.name, value)
                ctx.abort()
            }
            player.giveExp(if (take) -value else value)
        }
    }

    /** Gives the viewer [node], or with [take] removes it, through whatever provides Vault's permissions. */
    @Serializable @SerialName("permission")
    data class Permission(val node: String, val take: Boolean = false) : Action {
        override fun run(ctx: MenuContext) {
            if (XaliMenu.economy?.permission(ctx.player, ctx.parse(node), take) != true) {
                debug("No permission provider took {0} for {1}", node, ctx.player.name)
                ctx.abort()
            }
        }
    }

    /** Plays [sound] to the viewer, a sound key such as `entity.experience_orb.pickup`. */
    @Serializable @SerialName("sound")
    data class Sound(
        val sound: String,
        @WithinRange(min = 0.0)
        val volume: Float = 1f,
        @WithinRange(0.5, 2.0)
        val pitch: Float = 1f,
        val scope: Scope = Scope.PLAYER,
    ) : Action {
        /** Who hears the sound. */
        enum class Scope { PLAYER, WORLD, SERVER }

        override fun run(ctx: MenuContext) {
            val name = ctx.parse(sound)
            val trimmed = name.trim()
            val key = when {
                trimmed.isEmpty() -> null
                ':' in trimmed || '.' in trimmed -> runCatching { Key.key(trimmed.lowercase()) }.getOrNull()
                else -> {
                    val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT)
                    val direct = runCatching { Key.key(trimmed.lowercase()) }.getOrNull()
                    if (direct != null && registry.get(direct) != null) direct
                    else {
                        val dotted = runCatching { Key.key(trimmed.lowercase().replace('_', '.')) }.getOrNull()
                        if (dotted != null && registry.get(dotted) != null) dotted else dotted ?: direct
                    }
                }
            } ?: return debug("'{0}' isn't a sound", name)
            val sound = AdventureSound.sound(key, AdventureSound.Source.MASTER, volume, pitch)
            val player = ctx.player
            when (scope) {
                PLAYER -> player.playSound(sound)
                WORLD -> player.world.playSound(sound)
                SERVER -> player.server.playSound(sound)
            }
        }
    }

    /** Runs [action] after [ticks]. */
    @Serializable @SerialName("delay")
    data class Delay(@Within(min = 0) val ticks: Long, val action: Action) : Action {
        override fun run(ctx: MenuContext) = ctx.runLater(ticks) { ctx.run([action]) }
    }

    /** Runs [action] with a chance of [percent] (0 to 100). If it aborts, so does the list this is in. */
    @Serializable @SerialName("chance")
    data class Chance(@Within(0, 100) val percent: Double, val action: Action) : Action {
        override fun run(ctx: MenuContext) {
            if (Random.nextDouble() * 100 < percent) action.run(ctx)
        }
    }

    /** Ends the list of actions it is in; the ones after it do not run. Mostly for a `chance`. */
    @Serializable @SerialName("stop")
    data object Stop : Action {
        override fun run(ctx: MenuContext) = ctx.abort()
    }

    /**
     * Changes a variable. [op] says how: set it to [value], remove it, or change its number by [value]. It is a global
     * variable, or with [scope] `PLAYER` the personal one of the viewer, or of [player] (a name; may be a placeholder).
     * [expiry] makes a set variable last that long; with [replace] false a variable that already exists is kept. For numeric
     * operations (`INC`, `DEC`, `MUL`, `DIV`), optional [min] and [max] bounds are enforced atomically: if the result would
     * leave `[min, max]`, the variable is unchanged and the action list aborts (safe for shared stock on Folia). If the
     * variable's store is not ready yet the viewer is told so and nothing changes.
     */
    @Serializable @SerialName("variable")
    data class Variable(
        val name: String,
        val op: Op = Op.SET,
        val value: String = "",
        val scope: Scope = Scope.GLOBAL,
        val player: String? = null,
        @Serializable(with = DurationAsString::class)
        val expiry: Duration? = null,
        val replace: Boolean = true,
        val min: String? = null,
        val max: String? = null,
    ) : Action {
        /** Variable mutation operation applied by [Variable]. */
        enum class Op { SET, REMOVE, INC, DEC, MUL, DIV }

        /** Target variable store scope (`GLOBAL` or per-`PLAYER`). */
        enum class Scope { GLOBAL, PLAYER }

        override fun run(ctx: MenuContext) {
            val plugin = XaliMenu.INSTANCE
            execute(ctx, plugin.variables) { key ->
                ctx.player fail plugin.messageConfig.data.commands.variable.unavailable(plugin.filler, key)
            }
        }

        internal fun execute(ctx: MenuContext, variables: Variables, onUnavailable: (String) -> Unit) {
            val key = ctx.parse(name)
            if (!variables.isAvailable(key)) {
                onUnavailable(key)
                ctx.abort()
            }
            val owner: VariableScope = if (scope == Scope.GLOBAL) VariableScope.Global else {
                val named = player?.let(ctx::parse)?.trim()?.ifEmpty { null }
                val id = if (named == null) ctx.player.uniqueId
                else ctx.player.server.getPlayerExact(named)?.uniqueId ?: ctx.player.server.getOfflinePlayerIfCached(named)?.uniqueId
                    ?: run {
                        debug("Variable {0}: no player named {1}", key, named)
                        ctx.abort()
                    }
                VariableScope.Player(id)
            }
            val text = ctx.parse(value)
            val ok = when (op) {
                Op.SET -> {
                    val until = expiry?.let { Instant.now().plusMillis(it.inWholeMilliseconds) }
                    variables.set(owner, key, text, until, replace)
                }
                Op.REMOVE -> variables.remove(owner, key)
                else -> {
                    val amount = StoredVariable.parseNumber(text) ?: run {
                        debug("Variable {0}: '{1}' isn't a number", key, text)
                        ctx.abort()
                    }
                    if (op == Op.DIV && amount.signum() == 0) {
                        debug("Variable {0}: cannot divide by zero", key)
                        ctx.abort()
                    }
                    val floor = min?.let { bound ->
                        val parsed = ctx.parse(bound)
                        StoredVariable.parseNumber(parsed) ?: run {
                            debug("Variable {0}: min '{1}' isn't a number", key, parsed)
                            ctx.abort()
                        }
                    }
                    val ceiling = max?.let { bound ->
                        val parsed = ctx.parse(bound)
                        StoredVariable.parseNumber(parsed) ?: run {
                            debug("Variable {0}: max '{1}' isn't a number", key, parsed)
                            ctx.abort()
                        }
                    }
                    val change: (BigDecimal) -> BigDecimal = { current ->
                        val next = when (op) {
                            Op.INC -> current + amount
                            Op.DEC -> current - amount
                            Op.MUL -> (current * amount).setScale(PRECISION, RoundingMode.HALF_UP)
                            else -> current.divide(amount, PRECISION, RoundingMode.HALF_UP)
                        }
                        if (floor != null && next < floor || ceiling != null && next > ceiling) {
                            throw ArithmeticException("Variable $key result $next outside [$floor, $ceiling]")
                        }
                        next
                    }
                    variables.change(owner, key, change)
                }
            }
            if (!ok) {
                debug("Variable {0}: {1} failed", key, op)
                ctx.abort()
            }
        }
    }

    /** Decimal places a product or quotient of a variable is kept to. */
    private const val PRECISION = 8
}
