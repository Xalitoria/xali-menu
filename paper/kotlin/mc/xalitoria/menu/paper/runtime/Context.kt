package mc.xalitoria.menu.paper.runtime

import com.xalitoria.util.message.toComponent
import com.xalitoria.util.paper.placeholder.placeholderable
import com.xalitoria.util.strings.verbatim
import mc.xalitoria.menu.paper.hook.ItemsAdderTags
import mc.xalitoria.menu.paper.hook.NexoTags
import me.clip.placeholderapi.PlaceholderAPI
import net.kyori.adventure.text.Component
import net.xalitoria.menu.Action
import net.xalitoria.menu.ActionsAborted
import net.xalitoria.menu.MenuContext
import org.bukkit.entity.Player
import java.util.concurrent.ConcurrentHashMap
import java.util.function.UnaryOperator

/** PlaceholderAPI and util player placeholders behind seams, so what depends on them can run without a server. */
object Placeholders {
    var resolver: (Player?, String) -> String = { player, text -> PlaceholderAPI.setPlaceholders(player, text) }
    var playerResolver: (Player?, String) -> String = { player, text ->
        if (player == null || "{player_" !in text) text else player.placeholderable.setPlaceholders(text)
    }
}

private const val PERCENT_SHIELD = '\u0000'
private val ARGUMENT = Regex("\\{([^{}]+)}")
private val ALL_DYNAMIC = Regex("""%[^%\s]+%|\{([^{}]+)}""")

/** Whether [text] contains a util player placeholder (`{player_...}`). */
internal fun hasPlayerPlaceholder(text: String): Boolean = "{player_" in text

/** Whether [text] has a placeholder in it, of PlaceholderAPI (`%name%`) or an argument (`{name}`): what it comes to is known when it is used. */
fun hasPlaceholder(text: String): Boolean = '%' in text || ARGUMENT.containsMatchIn(text)

/**
 * Lock-free-read, bounded two-generation cache: when [current] reaches [limit], it becomes [previous] and a fresh
 * generation starts, preventing clear-all cache cliffs while promoting warm hits back into [current].
 */
internal class TwoGenCache<K : Any, V : Any>(private val limit: Int) {
    init {
        require(limit > 0) { "cache limit must be positive, got $limit" }
    }

    @Volatile
    private var current = ConcurrentHashMap<K, V>()

    @Volatile
    private var previous = ConcurrentHashMap<K, V>()

    private val rotateLock = Any()

    operator fun get(key: K): V? {
        val cur = current
        cur[key]?.let { return it }
        val hit = previous[key] ?: return null
        if (cur.size < limit) cur.putIfAbsent(key, hit)
        return hit
    }

    fun put(key: K, value: V) {
        var cur = current
        if (cur.size >= limit) cur = rotate()
        cur.putIfAbsent(key, value)
    }

    fun clear() {
        synchronized(rotateLock) {
            current = ConcurrentHashMap()
            previous = ConcurrentHashMap()
        }
    }

    private fun rotate(): ConcurrentHashMap<K, V> = synchronized(rotateLock) {
        val cur = current
        if (cur.size < limit) return cur
        val fresh = ConcurrentHashMap<K, V>()
        previous = cur
        current = fresh
        fresh
    }
}

/** Rendered text that has no placeholder in it, which is every title and lore line that never changes. */
private const val MAX_STATIC_TEXT = 4096
private const val MAX_RENDERED_TEXT = 4096
private const val MAX_CACHED_TEXT_LENGTH = 512
private val STATIC = TwoGenCache<String, Component>(MAX_STATIC_TEXT)
private val RENDERED = TwoGenCache<String, Component>(MAX_RENDERED_TEXT)
private val VERBATIM = UnaryOperator<String> { it.verbatim() }

/** Clears the cached static and rendered [Component] maps (called on reload or resource pack update). */
fun clearTextCache() {
    STATIC.clear()
    RENDERED.clear()
}

/** Whether [text] contains any `{key}` whose `key` is in [values] (ignoring `{#...}` CMI color/gradient tags). */
internal fun hasMatchingArg(text: String, values: Map<String, String>): Boolean {
    if (values.isEmpty()) return false
    var open = text.indexOf('{')
    var close = -1
    while (open >= 0) {
        val next = open + 1
        if (next >= text.length) return false
        if (close < next) {
            close = text.indexOf('}', next)
            if (close < 0) return false
        }
        val nextOpen = text.indexOf('{', next)
        if (nextOpen in 0 until close) {
            open = nextOpen
            continue
        }
        if (close > next && text[next] != '#' && text.substring(next, close) in values) return true
        open = nextOpen
    }
    return false
}

/** What a [Context] needs done that depends on the running plugin: the scheduling, and the opening and closing of menus. */
interface Host {
    fun run(actions: List<Action>, ctx: Context)
    fun runLater(player: Player, ticks: Long, task: () -> Unit)
    fun console(command: String)
    fun open(player: Player, menu: String, args: List<String>)
    fun close(player: Player)
    fun refresh(player: Player)

    /** Moves the open menu's page by [delta] if [relative], otherwise to page [value] (from 1). */
    fun page(player: Player, relative: Boolean, value: Int)
}

/**
 * The [MenuContext] of the plugin: the [player] viewing a [menu], and the [args] typed after its command. [scope] holds the
 * values that go into `{name}` besides the args: the page of a paged menu, and the element being drawn.
 */
class Context(
    override val player: Player,
    override val menu: String? = null,
    override val args: Map<String, String> = emptyMap(),
    private val host: Host,
    private val scope: Map<String, String> = emptyMap(),
) : MenuContext {
    /** What `{name}` is filled in from; the more local a value, the more it counts. */
    private val values: Map<String, String> = if (scope.isEmpty()) args else args + scope

    /** This context with [more] values in scope, such as the element of a paged menu that a slot shows. */
    fun with(more: Map<String, String>): Context = if (more.isEmpty()) this else Context(player, menu, args, host, scope + more)

    override fun parse(text: String): String = parse(text, UnaryOperator.identity<String>())

    override fun parse(text: String, escape: UnaryOperator<String>): String {
        val hadPercent = '%' in text
        val hasPlayer = hasPlayerPlaceholder(text)
        // Fast path: only util `{player_...}` placeholders and no menu args or PAPI `%`.
        if (!hadPercent && values.isEmpty()) return if (hasPlayer) Placeholders.playerResolver(player, text) else text
        // One pass over `{...}`, so an argument cannot trigger another argument or `{player_...}`, and vice versa.
        var shielded = false
        val canShield = hadPercent && PERCENT_SHIELD !in text
        val result = if ('{' !in text || (values.isEmpty() && !hasPlayer)) {
            text
        } else {
            ARGUMENT.replace(text) { match ->
                val key = match.groupValues[1]
                val argVal = values[key]
                if (argVal != null) {
                    escape.apply(clean(argVal))
                } else if (hasPlayer && key.startsWith("player_")) {
                    val expanded = Placeholders.playerResolver(player, match.value)
                    if (hadPercent && expanded != match.value && '%' in expanded) {
                        if (canShield) {
                            shielded = true
                            expanded.filter { it != PERCENT_SHIELD }.replace('%', PERCENT_SHIELD)
                        } else {
                            expanded.filter { it != '%' }
                        }
                    } else {
                        expanded
                    }
                } else {
                    match.value
                }
            }
        }
        if (!hadPercent || '%' !in result) return result
        val afterPapi = Placeholders.resolver(player, result)
        return if (shielded) afterPapi.replace(PERCENT_SHIELD, '%') else afterPapi
    }

    /**
     * Like [parse], but applies [escape] to **every** expanded value — `{name}`, `{player_...}`, and `%placeholder%` —
     * used where placeholders sit inside structured formats like JSON components.
     */
    internal fun parseEscapingAll(text: String, escape: (String) -> String): String {
        if ('{' !in text && '%' !in text) return text
        return ALL_DYNAMIC.replace(text) { match ->
            val raw = match.value
            if (raw.startsWith("%")) {
                var shielded = false
                val canShield = PERCENT_SHIELD !in raw
                val withArgs = if ('{' !in raw || (values.isEmpty() && !hasPlayerPlaceholder(raw))) {
                    raw
                } else {
                    ARGUMENT.replace(raw) { argMatch ->
                        val key = argMatch.groupValues[1]
                        val argVal = values[key]
                        val resolved = when {
                            argVal != null -> clean(argVal)
                            key.startsWith("player_") -> Placeholders.playerResolver(player, argMatch.value)
                            else -> argMatch.value
                        }
                        if (resolved != argMatch.value && '%' in resolved) {
                            if (canShield) {
                                shielded = true
                                resolved.filter { it != PERCENT_SHIELD }.replace('%', PERCENT_SHIELD)
                            } else {
                                resolved.filter { it != '%' }
                            }
                        } else {
                            resolved
                        }
                    }
                }
                val afterPapi = if ('%' in withArgs) Placeholders.resolver(player, withArgs) else withArgs
                val final = if (shielded) afterPapi.replace(PERCENT_SHIELD, '%') else afterPapi
                if (final == raw) raw else escape(final)
            } else {
                val key = match.groupValues[1]
                val argVal = values[key]
                when {
                    argVal != null -> escape(clean(argVal))
                    key.startsWith("player_") -> {
                        val expanded = Placeholders.playerResolver(player, raw)
                        if (expanded == raw) raw else escape(expanded)
                    }
                    else -> raw
                }
            }
        }
    }

    /** The result of a text that cannot change (no placeholder, no argument) is kept, and repeated expanded text reuses its component. */
    override fun component(text: String): Component {
        val dynamic = '%' in text || hasPlayerPlaceholder(text) || hasMatchingArg(text, values)
        if (!dynamic) {
            STATIC[text]?.let { return it }
            var expanded = text
            if (NexoTags.has(expanded)) expanded = NexoTags.expand(expanded)
            if (ItemsAdderTags.has(expanded)) expanded = ItemsAdderTags.expand(expanded)
            val built = expanded.toComponent()
            if (text.length <= MAX_CACHED_TEXT_LENGTH) STATIC.put(text, built)
            return built
        }
        var expanded = text
        if (NexoTags.has(expanded)) expanded = NexoTags.expand(expanded)
        if (ItemsAdderTags.has(expanded)) expanded = ItemsAdderTags.expand(expanded)
        val stillDynamic = expanded === text || '%' in expanded || hasPlayerPlaceholder(expanded) || hasMatchingArg(expanded, values)
        val parsed = if (stillDynamic) parse(expanded, VERBATIM) else expanded
        if (parsed.length <= MAX_CACHED_TEXT_LENGTH) {
            RENDERED[parsed]?.let { return it }
            val built = parsed.toComponent()
            RENDERED.put(parsed, built)
            return built
        }
        return parsed.toComponent()
    }

    /** An argument is typed by a player: it must not be able to start a placeholder, or put a line break in a command. */
    private fun clean(value: String): String = value.filter { it != '%' && !it.isISOControl() }

    override fun run(actions: List<Action>) = host.run(actions, this)

    override fun abort(): Nothing = throw ActionsAborted()

    override fun runLater(ticks: Long, task: Runnable) = host.runLater(player, ticks) { task.run() }

    override fun console(command: String) = host.console(command)

    override fun open(menu: String, args: List<String>) = host.open(player, menu, args)

    override fun open(menu: String) = open(menu, emptyList())

    override fun close() = host.close(player)

    override fun refresh() = host.refresh(player)

    override fun pageBy(delta: Int) = host.page(player, relative = true, delta)

    override fun pageTo(page: Int) = host.page(player, relative = false, page)
}
