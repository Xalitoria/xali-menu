import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.action.Inventory
import mc.xalitoria.menu.paper.condition.Logic
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.commitsDeposit
import mc.xalitoria.menu.paper.runtime.isRandom
import mc.xalitoria.menu.paper.runtime.runActions
import mc.xalitoria.menu.paper.runtime.runDeposit
import mc.xalitoria.menu.paper.runtime.stillHolds
import mc.xalitoria.menu.paper.runtime.stillPicksItem
import net.xalitoria.menu.Action
import net.xalitoria.menu.Condition
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.Scope
import net.xalitoria.menu.Variable
import net.xalitoria.menu.Variables
import net.xalitoria.menu.model.Check
import net.xalitoria.menu.model.Gate
import net.xalitoria.menu.model.Item
import org.bukkit.entity.Player
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Instant
import java.util.function.UnaryOperator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Abort {
    private val log = mutableListOf<String>()

    private val host = object : Host {
        override fun run(actions: List<Action>, ctx: Context) { runActions(actions, ctx) { _, reason -> log += "failed: $reason" } }
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    private val ctx = Context(Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player, "test", emptyMap(), host)

    private fun step(name: String) = object : Action {
        override fun run(ctx: MenuContext) {
            log += name
        }
    }

    private val boom = object : Action {
        override fun run(ctx: MenuContext) = error("boom")
    }

    @Test
    fun `stop ends the list`() {
        ctx.run([step("a"), Actions.Stop, step("b")])
        assertEquals(listOf("a"), log)
    }

    @Test
    fun `the run says whether every action ran to its end`() {
        val failed: (Action, String?) -> Unit = { _, _ -> }
        assertEquals(true, runActions([step("a"), step("b")], ctx, failed))
        assertEquals(true, runActions([], ctx, failed))
        assertEquals(false, runActions([step("a"), Actions.Stop, step("b")], ctx, failed), "an abort is no success")
        assertEquals(false, runActions([step("a"), boom, step("b")], ctx, failed), "nor is a failure, though the rest ran")
        assertEquals(listOf("a", "b", "a", "a", "b"), log.filterNot { it.startsWith("failed") })
    }

    @Test
    fun `a failing action does not end the list`() {
        ctx.run([step("a"), boom, step("b")])
        assertEquals(listOf("a", "failed: boom", "b"), log)
    }

    /** Throws, since the player here has no inventory: an action that takes something and could not. */
    private val brokenTake = Inventory.TakeItem(material = "gold_ingot")

    @Test
    fun `a failing action that takes something ends the list`() {
        ctx.run([step("a"), brokenTake, step("reward")])
        ctx.run([Actions.Chance(100.0, brokenTake), step("reward")])
        assertEquals(listOf("a"), log.filterNot { it.startsWith("failed") })
    }

    @Test
    fun `the item of a slot that takes one is never returned after something else ran`() {
        var kept = 0
        fun settle(vararg actions: Action) = runDeposit(actions.toList(), ctx, { _, _ -> log += "failed" }) { kept++ }

        assertEquals(true, settle(step("a"), step("b")), "a full run keeps the item")
        assertEquals(false, settle(Actions.Close, Actions.Stop, step("b")), "an abort after a non-granting action returns it")
        assertEquals(false, settle(boom, step("reward")), "so does a failure before anything else ran")
        assertEquals(0, kept)
        assertEquals(true, settle(step("reward"), Actions.Stop, step("later")), "an abort after a granting action keeps the item")
        assertEquals(1, kept)
        assertEquals(true, settle(step("reward"), boom, step("later")), "after a granting action ran, a failure keeps the item")
        assertEquals(2, kept)
        assertEquals(true, settle(Actions.Delay(2, Inventory.GiveItem(Item(material = "emerald"))), Actions.Stop), "a scheduled reward before an abort keeps the item")
        assertEquals(3, kept)
        assertEquals(listOf("a", "b", "failed", "reward", "reward", "failed"), log)

        assertFalse(commitsDeposit(Actions.Message("hi")))
        assertFalse(commitsDeposit(Actions.Money("10", take = true)))
        assertFalse(commitsDeposit(Inventory.TakeItem(material = "stick")))
        assertTrue(commitsDeposit(Actions.Money("10", take = false)))
        assertTrue(commitsDeposit(Inventory.GiveItem(Item(material = "emerald"))))
        assertTrue(commitsDeposit(Actions.Delay(2, Inventory.GiveItem(Item(material = "emerald")))))
        assertFalse(commitsDeposit(Actions.Delay(2, Actions.Message("hi"))))
    }

    @Test
    fun `chance sibling does not disable view recheck on shown item`() {
        var allowed = true
        val chanceSibling = Item(material = "paper", view = Gate(require = [Check(Logic.Chance(0.0))]))
        val once = Item(material = "gold_block", view = Gate(require = [Check(object : Condition { override fun test(ctx: MenuContext) = allowed })]))
        val higherNonRandom = Item(material = "diamond", view = Gate(require = [Check(object : Condition { override fun test(ctx: MenuContext) = !allowed })]))

        val withChance = ["bonus" to chanceSibling, "once" to once]
        assertTrue(stillPicksItem(withChance, once, ctx), "shown item passes while its gate holds")
        allowed = false
        assertFalse(stillPicksItem(withChance, once, ctx), "chance sibling must not keep a hidden item clickable")
        assertTrue(stillPicksItem(withChance, chanceSibling, ctx), "a random item itself still stands")

        val withHigher = ["top" to higherNonRandom, "once" to once]
        allowed = true
        assertTrue(stillPicksItem(withHigher, once, ctx))
        allowed = false
        assertFalse(stillPicksItem(withHigher, once, ctx), "higher-priority non-random item superseding it blocks click")
    }

    @Test
    fun `a gate with a chance in it is not asked again`() {
        fun gate(condition: Condition) = Gate(require = [Check(condition)])
        assertTrue(gate(Logic.Chance(50.0)).isRandom())
        assertTrue(gate(Logic.And([Logic.Or([Logic.Chance(1.0)])])).isRandom())
        assertFalse(gate(Logic.And([])).isRandom())
        assertFalse((null as Gate?).isRandom())
        assertTrue(gate(Logic.Chance(0.0)).stillHolds(ctx), "what a chance showed stands")
        assertFalse(gate(Logic.Or([])).stillHolds(ctx), "a gate that no longer holds does not")

        var cooldownReady = false
        val combined = Gate(require = [Check(Logic.Chance(50.0)), Check(object : Condition { override fun test(ctx: MenuContext) = cooldownReady })])
        assertFalse(combined.stillHolds(ctx), "a chance check must not bypass deterministic conditions in the same gate")
        cooldownReady = true
        assertTrue(combined.stillHolds(ctx), "when deterministic sibling holds, chance gate still holds without re-rolling")
    }

    @Test
    fun `a chance that aborts ends the outer list`() {
        ctx.run([step("a"), Actions.Chance(100.0, Actions.Stop), step("b")])
        assertEquals(listOf("a"), log)
    }

    @Test
    fun `a chance that misses runs nothing`() {
        ctx.run([Actions.Chance(0.0, Actions.Stop), step("b")])
        assertEquals(listOf("b"), log)
    }

    @Test
    fun `failed variable writes abort dependent actions`() {
        var available = false
        val store = HashMap<String, String>()
        val fakeVars = object : Variables {
            override fun get(scope: Scope, name: String): Variable? = store[name]?.let { Variable(name, it, null) }
            override fun set(scope: Scope, name: String, value: String, expiry: Instant?, replace: Boolean): Boolean {
                if (!available) return false
                if (!replace && name in store) return false
                store[name] = value
                return true
            }
            override fun set(scope: Scope, name: String, value: String): Boolean = set(scope, name, value, null, true)
            override fun remove(scope: Scope, name: String): Boolean = available && store.remove(name) != null
            override fun change(scope: Scope, name: String, change: UnaryOperator<BigDecimal>): Boolean {
                if (!available) return false
                val cur = store[name]?.let(Variable::parseNumber) ?: BigDecimal.ZERO
                val next = try {
                    change.apply(cur)
                } catch (_: ArithmeticException) {
                    return false
                }
                store[name] = Variable.format(next)
                return true
            }
            override fun isAvailable(name: String): Boolean = available
        }
        fun varStep(action: Actions.Variable) = object : Action {
            override fun run(ctx: MenuContext) = action.execute(ctx, fakeVars) { log += "unavailable:$it" }
        }

        // Unavailable store must abort dependent actions.
        ctx.run([varStep(Actions.Variable("claimed", value = "1")), step("reward")])
        assertEquals(listOf("unavailable:claimed"), log)
        log.clear()

        // First set succeeds and runs reward; second set with replace=false fails and aborts reward.
        available = true
        ctx.run([varStep(Actions.Variable("claimed", value = "1", replace = false)), step("reward")])
        ctx.run([varStep(Actions.Variable("claimed", value = "1", replace = false)), step("reward")])
        assertEquals(listOf("reward"), log)
        log.clear()

        // Invalid number and division by zero abort dependent actions.
        ctx.run([varStep(Actions.Variable("n", op = Actions.Variable.Op.INC, value = "abc")), step("reward")])
        ctx.run([varStep(Actions.Variable("n", op = Actions.Variable.Op.DIV, value = "0")), step("reward")])
        assertEquals(emptyList(), log)

        // Atomic min/max bounds reject out-of-bounds changes and abort dependent actions.
        store["stock"] = "1"
        ctx.run([varStep(Actions.Variable("stock", op = Actions.Variable.Op.DEC, value = "1", min = "0")), step("first")])
        ctx.run([varStep(Actions.Variable("stock", op = Actions.Variable.Op.DEC, value = "1", min = "0")), step("second")])
        assertEquals(listOf("first"), log)
        assertEquals("0", store["stock"])
        log.clear()
        ctx.run([varStep(Actions.Variable("stock", op = Actions.Variable.Op.INC, value = "5", max = "4")), step("over")])
        assertEquals(emptyList(), log)
        assertEquals("0", store["stock"])
    }
}
