import mc.xalitoria.menu.paper.runtime.ItemFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/** How big the stack of an item is: the menu file's `amount`, or the size an item source gave it. */
class ItemAmount {
    @Test
    fun `an amount that is left out keeps the size of the source's stack`() {
        assertEquals(32, ItemFactory.shownAmount(1, 32))
        assertEquals(32, ItemFactory.shownAmount(null, 32))
        assertEquals(1, ItemFactory.shownAmount(1, 1))
    }

    @Test
    fun `an amount that is written decides`() {
        assertEquals(5, ItemFactory.shownAmount(5, 1))
        assertEquals(5, ItemFactory.shownAmount(5, 32))
    }

    @Test
    fun `the size stays within what a stack can show`() {
        assertEquals(99, ItemFactory.shownAmount(500, 1))
        assertEquals(1, ItemFactory.shownAmount(-3, 1))
        assertEquals(99, ItemFactory.shownAmount(null, 120))
    }
}
