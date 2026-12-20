import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.action.Social
import mc.xalitoria.menu.paper.runtime.Deferred
import mc.xalitoria.menu.paper.runtime.hasPlaceholder
import mc.xalitoria.menu.paper.runtime.reserving
import net.xalitoria.menu.model.Accept
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The slots that take an item from the player: how they are written. What is taken is checked live (`live/bot/deposit.js`). */
class Deposits {
    @Test
    fun `an accept is read and written back`() {
        val menu = Registry.format.decode("""
            title = "Bank"
            size = 27
            items {
              slot {
                material = air, slot = 13
                accept {
                  material = diamond, amount = 2, name = "Shiny", model = 4
                  then = [ { type = message, text = "Deposited {amount} {item}" } ]
                  reject = [ { type = message, text = "Not that" } ]
                }
              }
            }
        """.trimIndent())
        val accept = menu.items.getValue("slot").accept!!
        assertEquals("diamond", accept.material)
        assertEquals(2, accept.amount)
        assertEquals("Shiny", accept.name)
        assertEquals(4, accept.model)
        assertEquals(1, accept.then.size)
        assertEquals(1, accept.reject.size)
        assertEquals(menu, Registry.format.decode(Registry.format.encode(menu, [])))
    }

    @Test
    fun `an item takes nothing unless it says so`() {
        assertNull(Item("stone", slot = 0).accept)
    }

    @Test
    fun `an accept needs actions and a sane amount`() {
        assertFailsWith<IllegalArgumentException> { Accept([]) }
        assertFailsWith<IllegalArgumentException> { Accept([Actions.Close], amount = 0) }
        assertFailsWith<IllegalArgumentException> { Accept([Actions.Close], amount = 100) }
        assertEquals(1, Accept([Actions.Close]).amount)
    }

    @Test
    fun `what is put off runs in order and only while a deposit goes on`() {
        val deferred = Deferred()
        val id = UUID.randomUUID()
        val log = mutableListOf<String>()
        assertFalse(deferred.defer(id) { log += "never" }, "nothing is kept when no deposit is going on")
        deferred.begin(id)
        assertTrue(deferred.defer(id) { log += "first" })
        assertTrue(deferred.defer(id) { log += "second" })
        assertFalse(deferred.defer(UUID.randomUUID()) { log += "other player" }, "another player has none")
        deferred.end(id).forEach { it() }
        assertEquals(listOf("first", "second"), log)
        assertTrue(deferred.end(id).isEmpty(), "it ends once")
        assertFalse(deferred.defer(id) { log += "late" })
    }

    @Test
    fun `a deposit inside another waits for the outermost`() {
        val deferred = Deferred()
        val id = UUID.randomUUID()
        val log = mutableListOf<String>()
        deferred.begin(id)
        deferred.defer(id) { log += "outer" }
        deferred.begin(id)
        deferred.defer(id) { log += "inner" }
        assertTrue(deferred.end(id).isEmpty(), "the inner one ends without letting anything go")
        assertTrue(deferred.defer(id) { log += "still going" }, "the outer one still puts things off")
        deferred.end(id).forEach { it() }
        assertEquals(listOf("outer", "inner", "still going"), log)
        assertTrue(deferred.end(id).isEmpty())
    }

    @Test
    fun `a placeholder is a percent name or an argument`() {
        assertTrue(hasPlaceholder("%player_name%"))
        assertTrue(hasPlaceholder("{want}"))
        assertTrue(hasPlaceholder("a {x} b"))
        assertFalse(hasPlaceholder("diamond"))
        assertFalse(hasPlaceholder("{"), "a lone brace is no argument")
        assertFalse(hasPlaceholder("{}"))
    }

    @Test
    fun `an initial text that can't fit is refused unless it is a template`() {
        assertFailsWith<IllegalArgumentException> { Social.Input("?", [Actions.Close], initial = "too long", maxLength = 5) }
        Social.Input("?", [Actions.Close], initial = "fits", maxLength = 5)
        Social.Input("?", [Actions.Close], initial = "{player} was here", maxLength = 5)
    }

    @Test
    fun `a menu and its items are equal with the same accept`() {
        val item = Item("air", slot = 4, accept = Accept([Actions.Close]))
        assertEquals(Menu("T", items = mapOf("a" to item)), Menu("T", items = mapOf("a" to item.copy())))
    }

    @Test
    fun `the item is taken before the actions run so they cannot give it back`() {
        val log = mutableListOf<String>()
        assertTrue(reserving(take = { "diamond".also { log += "take" } }, restore = { log += "restore $it" }) {
            // Whatever the actions do (close the window, move the stack), the item is already gone.
            log += "run"
            true
        })
        assertEquals(listOf("take", "run"), log)
    }

    @Test
    fun `an item that cannot be taken runs nothing`() {
        var ran = false
        assertFalse(reserving(take = { null }, restore = { error("nothing to give back") }) { ran = true; true })
        assertFalse(ran, "no reward for an item that is not there")
    }

    @Test
    fun `an item is given back when the actions abort or fail`() {
        val back = mutableListOf<String>()
        assertFalse(reserving(take = { "gold" }, restore = { back += it }) { false })
        assertEquals(listOf("gold"), back)
        assertFailsWith<IllegalStateException> { reserving(take = { "iron" }, restore = { back += it }) { error("boom") } }
        assertEquals(listOf("gold", "iron"), back, "a failure gives it back too, and is not hidden")
    }
}
