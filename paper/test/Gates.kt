import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.Placeholders
import mc.xalitoria.menu.paper.runtime.passes
import net.xalitoria.menu.Action
import net.xalitoria.menu.Condition
import net.xalitoria.menu.model.Check
import net.xalitoria.menu.model.Gate
import org.bukkit.entity.Player
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Gates {
    private val ran = mutableListOf<Action>()

    /** Records the actions a gate runs instead of running them. */
    private val host = object : Host {
        override fun run(actions: List<Action>, ctx: Context) { ran += actions }
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    private fun player(permissions: Set<String> = emptySet()): Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            if (method.name == "hasPermission") args[0] in permissions else null
        } as Player

    private fun ctx(vararg placeholders: Pair<String, String>, player: Player = player(), args: Map<String, String> = emptyMap()): Context {
        val values = mapOf(*placeholders)
        Placeholders.resolver = { _, text -> values.entries.fold(text) { acc, (key, value) -> acc.replace(key, value) } }
        return Context(player, "test", args, host)
    }

    @AfterTest
    fun clear() = ran.clear()

    private fun check(condition: Condition, deny: List<Action> = [], pass: List<Action> = [], optional: Boolean = false) =
        Check(condition, optional, pass, deny)

    @Test
    fun `evaluates built-in conditions`() {
        val ctx = ctx("%level%" to "12", "%rank%" to "VIP", "%name%" to "Steve", player = player(setOf("shop.use")))
        fun holds(condition: Condition) = condition.test(ctx)

        assertTrue(holds(Conditions.Permission("shop.use")))
        assertFalse(holds(Conditions.Permission("shop.admin")))
        assertTrue(holds(Conditions.Compare("%level%", Conditions.Compare.Op.GTE, "12")))
        assertFalse(holds(Conditions.Compare("%level%", Conditions.Compare.Op.LT, "12")))
        assertTrue(holds(Conditions.Compare("%level%", Conditions.Compare.Op.NEQ, "11")))
        assertFalse(holds(Conditions.Compare("%rank%", Conditions.Compare.Op.GT, "1")), "not a number never holds")
        assertTrue(holds(Conditions.Text("%rank%", Conditions.Text.Op.EQUALS_IGNORE_CASE, "vip")))
        assertFalse(holds(Conditions.Text("%rank%", Conditions.Text.Op.EQUALS, "vip")))
        assertTrue(holds(Conditions.Text("%name%", Conditions.Text.Op.CONTAINS, "tev")))
        assertTrue(holds(Conditions.Regex("%name%", "[A-Z][a-z]+")))
        assertFalse(holds(Conditions.Regex("%name%", "[a-z]+")))
        assertFalse(holds(Conditions.Regex("%name%", "(")), "a broken pattern never holds")
        assertTrue(holds(Conditions.Not(Conditions.Permission("shop.admin"))))
        assertFalse(holds(Conditions.Never))
        assertFalse(holds(Conditions.Money("1")), "no economy, no money")
    }

    @Test
    fun `menu arguments fill text`() {
        assertTrue(Conditions.Permission("kick.{target}").test(ctx(args = mapOf("target" to "Alex"), player = player(setOf("kick.Alex")))))
    }

    @Test
    fun `every required check must hold and the first failure ends it`() {
        val ctx = ctx(player = player(setOf("a", "c")))
        val gate = Gate(
            [
                check(Conditions.Permission("a"), pass = [Actions.Message("a ok")]),
                check(Conditions.Permission("b"), deny = [Actions.Message("no b")]),
                check(Conditions.Permission("c"), pass = [Actions.Message("c ok")]),
            ],
            deny = [Actions.Close],
        )
        assertFalse(gate.passes(ctx, run = true))
        assertEquals(listOf(Actions.Message("a ok"), Actions.Message("no b"), Actions.Close), ran)
    }

    @Test
    fun `optional checks do not fail the gate`() {
        val ctx = ctx(player = player(setOf("a")))
        val gate = Gate([check(Conditions.Permission("a")), check(Conditions.Permission("b"), optional = true)], pass = [Actions.Refresh])
        assertTrue(gate.passes(ctx, run = true))
        assertEquals(listOf<Action>(Actions.Refresh), ran)
    }

    @Test
    fun `a minimum counts the checks that hold`() {
        val ctx = ctx(player = player(setOf("b", "c")))
        val checks = ["a", "b", "c"].map { check(Conditions.Permission(it), optional = true, deny = [Actions.Message("no $it")]) }
        assertTrue(Gate(checks, minimum = 2).passes(ctx, run = true))
        assertEquals(listOf<Action>(Actions.Message("no a")), ran, "all are looked at")
        assertFalse(Gate(checks, minimum = 3).passes(ctx, run = false))
    }

    @Test
    fun `a check that is not optional must hold whatever the minimum`() {
        val ctx = ctx(player = player(setOf("b", "c")))
        val optional = ["b", "c"].map { check(Conditions.Permission(it), optional = true) }
        assertFalse(Gate([check(Conditions.Permission("a"))] + optional, minimum = 1).passes(ctx, run = false), "'a' is missing")
        assertTrue(Gate(optional + check(Conditions.Permission("b")), minimum = 3).passes(ctx, run = false))
    }

    @Test
    fun `stop at success skips the rest`() {
        val ctx = ctx(player = player(setOf("a", "b")))
        val gate = Gate(
            [
                check(Conditions.Permission("a"), optional = true, pass = [Actions.Message("a")]),
                check(Conditions.Permission("b"), optional = true, pass = [Actions.Message("b")]),
            ],
            minimum = 1,
            stopAtSuccess = true,
        )
        assertTrue(gate.passes(ctx, run = true))
        assertEquals(listOf<Action>(Actions.Message("a")), ran)
    }

    @Test
    fun `stop at success still evaluates later required checks`() {
        val ctx = ctx(player = player(setOf("a")))
        val gate = Gate(
            [
                check(Conditions.Permission("a"), optional = true, pass = [Actions.Message("a")]),
                check(Conditions.Permission("b"), optional = false, deny = [Actions.Message("no b")]),
            ],
            minimum = 1,
            stopAtSuccess = true,
            deny = [Actions.Close],
        )
        assertFalse(gate.passes(ctx, run = true), "a required check after minimum is met must still be evaluated")
        assertEquals(listOf<Action>(Actions.Message("a"), Actions.Message("no b"), Actions.Close), ran)
    }

    @Test
    fun `deciding what to show runs nothing`() {
        val ctx = ctx()
        assertFalse(Gate([check(Conditions.Never, deny = [Actions.Close])], deny = [Actions.Close]).passes(ctx, run = false))
        assertEquals(emptyList(), ran)
        assertTrue((null as Gate?).passes(ctx, run = true))
    }
}
