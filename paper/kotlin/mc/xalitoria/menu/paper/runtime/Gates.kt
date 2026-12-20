package mc.xalitoria.menu.paper.runtime

import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.condition.Logic
import net.xalitoria.menu.Condition
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.model.Gate

/**
 * Whether this gate lets [ctx]'s player through; no gate always does. With [run], the actions of the checks and of the
 * gate itself are run as they pass or fail. That is for opening a menu and for clicks; deciding which item to show
 * must not run anything, since it is asked again on every refresh.
 *
 * A check that is not optional must hold, and the first that does not ends the matter. An optional one that fails is let
 * through, unless the `minimum` is more than the checks that held (optional ones count, and non-optional ones too).
 */
fun Gate?.passes(ctx: MenuContext, run: Boolean): Boolean {
    if (this == null) return true
    val minimum = minimum
    var passed = 0
    var failed = false
    for (check in require) {
        if (check.optional && stopAtSuccess && minimum != null && passed >= minimum) continue
        if (check.condition.test(ctx)) {
            passed++
            if (run) ctx.run(check.pass)
        } else {
            if (run) ctx.run(check.deny)
            if (!check.optional) {
                failed = true
                break
            }
        }
    }
    val ok = !failed && passed >= (minimum ?: 0)
    if (run) ctx.run(if (ok) pass else deny)
    return ok
}

/**
 * How each check of this gate comes out for [ctx]'s player, for a person working out why something is or is not shown.
 * Nothing is run. A gate that is not there has no checks.
 */
fun Gate?.explain(ctx: MenuContext): List<String> = this?.require.orEmpty().map { check ->
    val result = if (check.condition.test(ctx)) "holds" else "FAILS"
    "$result${if (check.optional) " (optional)" else ""}: ${check.condition}"
}

/**
 * Whether this `view` gate still lets what it showed be used. Random `chance` conditions that passed at render time
 * are treated as already satisfied instead of re-rolling, while every deterministic condition in the same gate is
 * still verified. Runs nothing.
 */
fun Gate?.stillHolds(ctx: MenuContext): Boolean {
    if (this == null) return true
    val minimum = minimum
    var passed = 0
    var failed = false
    for (check in require) {
        if (check.optional && stopAtSuccess && minimum != null && passed >= minimum) continue
        if (check.condition.stillHoldsCondition(ctx)) {
            passed++
        } else if (!check.optional) {
            failed = true
            break
        }
    }
    return !failed && passed >= (minimum ?: 0)
}

private fun Condition.stillHoldsCondition(ctx: MenuContext): Boolean = when (this) {
    is Logic.Chance -> true
    is Logic.And -> conditions.all { it.stillHoldsCondition(ctx) }
    is Logic.Or -> conditions.any { it.stillHoldsCondition(ctx) }
    is Logic.OneOf -> {
        if (conditions.any { it.isRandom() }) true
        else {
            var holding = 0
            var result = true
            for (c in conditions) {
                if (c.stillHoldsCondition(ctx) && ++holding > 1) {
                    result = false
                    break
                }
            }
            result && holding == 1
        }
    }
    is Logic.AtLeast -> {
        if (count == 0) true
        else {
            var holding = 0
            for (c in conditions) if (c.stillHoldsCondition(ctx) && ++holding >= count) break
            holding >= count
        }
    }
    is Conditions.Not -> if (condition.isRandom()) true else !condition.stillHoldsCondition(ctx)
    else -> test(ctx)
}

/** Whether what this gate says can differ from one asking to the next with nothing changed: it has a `chance` in it. */
fun Gate?.isRandom(): Boolean = this?.require.orEmpty().any { it.condition.isRandom() }

private fun Condition.isRandom(): Boolean = when (this) {
    is Logic.Chance -> true
    is Logic.And -> conditions.any { it.isRandom() }
    is Logic.Or -> conditions.any { it.isRandom() }
    is Logic.OneOf -> conditions.any { it.isRandom() }
    is Logic.AtLeast -> conditions.any { it.isRandom() }
    is Conditions.Not -> condition.isRandom()
    else -> false
}
