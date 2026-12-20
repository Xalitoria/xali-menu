package mc.xalitoria.menu.paper.runtime

import com.xalitoria.util.paper.runConsoleCommand
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.action.Effects
import mc.xalitoria.menu.paper.action.Flow
import mc.xalitoria.menu.paper.action.Inventory
import mc.xalitoria.menu.paper.action.Social
import net.xalitoria.menu.Action
import net.xalitoria.menu.ActionsAborted
import net.xalitoria.menu.MenuContext
import org.bukkit.entity.Player

/**
 * Runs the [Action]s of a click, open or close, and does for them what has to be done through the server's schedulers.
 * It is called on the player's region thread (Folia) and keeps to it: what has to happen elsewhere, the console's
 * commands, is handed to the scheduler that owns it.
 */
class ActionRunner(private val plugin: XaliMenu) : Host {
    override fun run(actions: List<Action>, ctx: Context) {
        attempt(actions, ctx)
    }

    /** Runs [actions] like [run]. @return whether they all ran to their end, with none aborting or failing */
    fun attempt(actions: List<Action>, ctx: Context): Boolean = runActions(actions, ctx) { action, reason -> failed(action, reason, ctx) }

    /** Runs the `then` of a slot that takes an item. @return whether the item stays taken, see [runDeposit] */
    fun settle(actions: List<Action>, ctx: Context): Boolean = runDeposit(actions, ctx, { action, reason -> failed(action, reason, ctx) }) {
        plugin.logger.warning("The item offered in menu '${ctx.menu}' by ${ctx.player.name} stays taken: actions before the one that failed had already run")
    }

    private fun failed(action: Action, reason: String?, ctx: Context) {
        plugin.logger.warning("Action ${action::class.simpleName} failed in menu '${ctx.menu}': $reason")
    }

    override fun runLater(player: Player, ticks: Long, task: () -> Unit) {
        player.scheduler.runDelayed(plugin, {
            if (!player.isOnline || player.isDead) return@runDelayed
            task()
        }, null, ticks.coerceAtLeast(1))
    }

    /** Folia has no main thread to run the console on; the global region is where console commands go. */
    override fun console(command: String) {
        if (command.isBlank() || command.any { it.isISOControl() }) {
            plugin.logger.warning("Refused to run blank or control-character console command")
            return
        }
        plugin.runConsoleCommand(command)
    }

    override fun open(player: Player, menu: String, args: List<String>) {
        // From a slot that takes an item, the window that is open is only replaced once the item has been taken.
        if (!plugin.deposits.afterSettling(player) { plugin.menus.open(player, menu, args) }) plugin.menus.open(player, menu, args)
    }

    override fun close(player: Player) {
        plugin.menus.nextOpenToken(player)
        player.scheduler.run(plugin, {
            plugin.dialogMenus.close(player)
            plugin.dialogFallbacks.close(player)
            plugin.bedrockForms.close(player)
            player.closeInventory()
        }, null)
    }

    override fun refresh(player: Player) {
        plugin.menus.view(player)?.draw(force = true)
            ?: if (!plugin.dialogMenus.refresh(player) && !plugin.dialogFallbacks.refresh(player)) plugin.bedrockForms.refresh(player) else Unit
    }

    override fun page(player: Player, relative: Boolean, value: Int) {
        plugin.menus.view(player)?.turn(relative, value)
            ?: if (!plugin.dialogMenus.turn(player, relative, value)) plugin.bedrockForms.turn(player, relative, value) else Unit
    }
}

/** How one action came out. */
private enum class Outcome { DONE, ABORTED, FAILED }

private fun step(action: Action, ctx: Context, failed: (Action, String?) -> Unit): Outcome = try {
    action.run(ctx)
    DONE
} catch (_: ActionsAborted) {
    ABORTED
} catch (e: Exception) {
    failed(action, e.message)
    FAILED
} catch (e: LinkageError) {
    // A plugin whose API this was built against is installed in another version.
    failed(action, "${e.message} is missing")
    FAILED
}

/**
 * Whether the actions after [action] may depend on it having taken or recorded something: one of these that fails ends
 * the list, as if it had aborted, so that what it was to pay for is not given anyway.
 */
private fun charges(action: Action): Boolean = when (action) {
    is Actions.Money, is Actions.Experience, is Actions.Permission, is Actions.Variable,
    is Effects.Levels, is Inventory.TakeItem, is Inventory.ClearItems, is Social.Group, is Social.Cooldown -> true
    is Actions.Chance -> charges(action.action)
    else -> false
}

/**
 * Runs [actions] in order. An action that fails is reported to [failed] and the rest still run, unless it is one that
 * takes something ([charges]); one that aborts ends the list. @return whether every action ran to its end: false when one
 * aborted or failed
 */
fun runActions(actions: List<Action>, ctx: Context, failed: (Action, String?) -> Unit): Boolean {
    var complete = true
    for (action in actions) {
        when (step(action, ctx, failed)) {
            DONE -> Unit
            ABORTED -> return false
            FAILED -> {
                complete = false
                if (charges(action)) return false
            }
        }
    }
    return complete
}

/**
 * Whether [action] can hand out a reward or cause an irreversible side effect (including scheduling one later or calling
 * an addon action). Once such an action has run in an `accept` slot's `then`, a later abort or failure must NOT return
 * the offered item, or the player would keep both the reward and what they offered.
 */
internal fun commitsDeposit(action: Action): Boolean = when (action) {
    is Actions.Message, is Actions.Broadcast, is Actions.ActionBar, is Actions.Json, is Actions.Sound,
    is Actions.Open, is Actions.Close, is Actions.Refresh, is Actions.Page, is Actions.Stop,
    is Effects.ShowTitle, is Effects.ShowBossBar, is Effects.OpenBook, is Effects.ShowParticle,
    is Flow.Log, is Inventory.TakeItem, is Inventory.ClearItems, is Social.Cooldown -> false
    is Actions.Money -> !action.take
    is Actions.Experience -> !action.take
    is Effects.Levels -> !action.take
    is Actions.Permission -> !action.take
    is Social.Group -> !action.take
    is Actions.Chance -> commitsDeposit(action.action)
    is Actions.Delay -> commitsDeposit(action.action)
    is Flow.All -> action.actions.any(::commitsDeposit)
    is Flow.Pick -> action.actions.any(::commitsDeposit)
    is Flow.RunFor -> action.actions.any(::commitsDeposit)
    else -> true
}

/**
 * Runs the `then` of a slot that takes an item. The first action that aborts or fails ends it. @return whether the item
 * stays taken: after a full run, and after an abort or failure that came after an action that can hand out a reward
 * ([commitsDeposit]) had already run, since returning the item then would hand out both ([kept] is told). An abort or
 * failure before any such action ran returns the item.
 */
fun runDeposit(actions: List<Action>, ctx: Context, failed: (Action, String?) -> Unit, kept: () -> Unit): Boolean {
    var committed = false
    for (action in actions) {
        when (step(action, ctx, failed)) {
            DONE -> if (commitsDeposit(action)) committed = true
            ABORTED, FAILED -> return committed.also { if (it) kept() }
        }
    }
    return true
}

private val CONSOLE_DYNAMIC = Regex("""\{([^{}]+)}|%([^%\s]+)%""")

private fun validateConsoleValue(value: String, inDouble: Boolean, inSingle: Boolean, inBracket: Boolean, ctx: MenuContext) {
    if (inDouble || inSingle) {
        if (value.any { it == '\\' || it.isISOControl() || (inDouble && it == '"') || (inSingle && it == '\'') }) ctx.abort()
    } else {
        if (value.isEmpty() || value.startsWith("@") || value.any {
                it.isWhitespace() || it == '"' || it == '\'' || it == '\\' || it == ';' ||
                    it == '{' || it == '}' || it == '[' || it == ']' || it.isISOControl() ||
                    (inBracket && (it == ',' || it == '=' || it == '!' || it == '#'))
            }
        ) {
            ctx.abort()
        }
    }
}

/**
 * Formats an administrator-authored console command [template] with [ctx] while preventing player-supplied `{name}`
 * and `%placeholder%` values from altering command structure (splitting tokens, breaking out of double or single SNBT quotes,
 * injecting selector/component parameters inside `[...]`, injecting control characters, or introducing target selectors
 * like `@a`). Aborts the action list if an unsafe value is encountered.
 */
fun formatConsoleCommand(template: String, ctx: MenuContext): String {
    val inDoubleQuotes = BooleanArray(template.length)
    val inSingleQuotes = BooleanArray(template.length)
    val inBrackets = BooleanArray(template.length)
    var doubleQuoted = false
    var singleQuoted = false
    var nestedDouble = false
    var escaped = false
    var bracketDepth = 0
    for (i in template.indices) {
        val ch = template[i]
        inDoubleQuotes[i] = doubleQuoted || nestedDouble
        inSingleQuotes[i] = singleQuoted
        inBrackets[i] = bracketDepth > 0
        if (escaped) {
            escaped = false
        } else if (ch == '\\' && (doubleQuoted || singleQuoted)) {
            escaped = true
        } else if (singleQuoted) {
            if (ch == '\'') {
                singleQuoted = false
                nestedDouble = false
            } else if (ch == '"') {
                nestedDouble = !nestedDouble
            }
        } else if (doubleQuoted) {
            if (ch == '"') doubleQuoted = false
        } else {
            when (ch) {
                '"' -> doubleQuoted = true
                '\'' -> singleQuoted = true
                '[' -> bracketDepth++
                ']' -> if (bracketDepth > 0) bracketDepth--
            }
        }
    }

    val out = StringBuilder(template.length)
    var cursor = 0
    for (match in CONSOLE_DYNAMIC.findAll(template)) {
        if (match.range.first > cursor) out.append(template, cursor, match.range.first)
        val raw = match.value
        val inDouble = inDoubleQuotes[match.range.first]
        val inSingle = inSingleQuotes[match.range.first]
        val inBracket = inBrackets[match.range.first]
        if (raw.startsWith("{")) {
            var resolvedArg = false
            var argValue = ""
            val expanded = ctx.parse(raw) { value ->
                resolvedArg = true
                argValue = value
                value
            }
            if (!resolvedArg) {
                if (expanded != raw) validateConsoleValue(expanded, inDouble, inSingle, inBracket, ctx)
                out.append(expanded)
            } else {
                validateConsoleValue(argValue, inDouble, inSingle, inBracket, ctx)
                out.append(argValue)
            }
        } else {
            val expanded = ctx.parse(raw)
            if (expanded != raw) validateConsoleValue(expanded, inDouble, inSingle, inBracket, ctx)
            out.append(expanded)
        }
        cursor = match.range.last + 1
    }
    if (cursor < template.length) out.append(template, cursor, template.length)
    val command = out.toString()
    if (command.isBlank() || command.any { it.isISOControl() }) ctx.abort()
    return command
}
