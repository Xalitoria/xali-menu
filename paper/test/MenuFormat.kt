import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.catalog.Catalogs
import mc.xalitoria.menu.paper.condition.Conditions
import net.xalitoria.menu.model.Check
import net.xalitoria.menu.model.Clicks
import net.xalitoria.menu.model.Gate
import net.xalitoria.menu.model.Handler
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import net.xalitoria.menu.model.MenuMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class MenuFormat {
    private val menu = Menu(
        title = "&8Jobs",
        size = 27,
        commands = ["jobs", "jobs browse"],
        refresh = 5.seconds,
        open = Gate([Check(Conditions.Permission("jobs.open"), deny = [Actions.Message("&cNo")])]),
        items = mapOf(
            "miner" to Item(
                material = "diamond_pickaxe",
                slot = 10,
                name = "&aMiner",
                lore = ["&7Mine ores", "&7A line that is long enough to push the whole list past the width of one line"],
                enchants = mapOf("sharpness" to 2),
                view = Gate([Check(Conditions.Not(Conditions.Money("100")))]),
                click = Clicks(
                    left = Handler([Actions.Player("jobs join miner"), Actions.Delay(20, Actions.Close)]),
                    shiftRight = Handler([Actions.Sound("entity.player.levelup", scope = Actions.Sound.Scope.WORLD)]),
                ),
            ),
        ),
    )

    @Test
    fun `round-trip`() {
        val text = Registry.format.encode(menu, ["Imported"])
        assertTrue(text.startsWith("# Imported\n"))
        assertEquals(menu, Registry.format.decode(text))
    }

    @Test
    fun `a long list of numbers is filled in lines`() {
        val menu = Menu("T", items = mapOf("a" to Item("stone", slots = (10..37).toList())))
        val text = Registry.format.encode(menu)
        assertTrue(text.lines().none { it.length > 100 })
        assertTrue(text.lines().size < 16, "not a line for each number:\n$text")
        assertEquals(menu, Registry.format.decode(text))
    }

    @Test
    fun `a map of things is spread out and a plain thing stays on a line`() {
        val menu = Menu(
            "New menu", size = 27,
            items = mapOf("item0" to Item("stone", slot = 0), "item1" to Item("stone", slot = 2)),
        )
        val text = Registry.format.encode(menu)
        assertTrue("items {\n    item0 = { material = \"stone\", slot = 0 }\n    item1 = { material = \"stone\", slot = 2 }\n}\n" in text, text)
        assertEquals(menu, Registry.format.decode(text))
    }

    @Test
    fun `reads what people write`() {
        val read = Registry.format.decode("""
            title = "Hi"
            refresh = 1m 30s
            items.a {
              material = stone
              slot = 0
              click.any.actions = [ { type = close }, { type = open, menu = other } ]
            }
        """.trimIndent())
        assertEquals(54, read.size)
        assertEquals(90.seconds, read.refresh)
        assertEquals([Actions.Close, Actions.Open("other")], read.items.getValue("a").click.any?.actions)
    }
}

class MenuLayout {
    private val menu = Registry.format.decode("""
        title = "Hi"
        size = 27
        matrix {
          cells = ["#########", "#  o    #", "##### ###"]
          map { "#" = border, o = ok }
        }
        items {
          border { material = gray_stained_glass_pane, name = " " }
          ok { material = lime_wool, slot = 0 }
        }
    """.trimIndent())

    @Test
    fun `the matrix places items where their characters stand`() {
        assertEquals((0..8).toList() + listOf(9, 17) + (18..22).toList() + (24..26).toList(), menu.placed().getValue("border").slots)
    }

    @Test
    fun `an item keeps its own slots too`() {
        val ok = menu.placed().getValue("ok")
        assertEquals(0, ok.slot)
        assertEquals([12], ok.slots)
    }

    @Test
    fun `a menu without a matrix is left alone`() {
        val plain = Registry.format.decode("title = \"Hi\"\nitems.a { material = stone, slot = 3 }")
        assertTrue(plain.placed() === plain.items)
    }

    @Test
    fun `bad matrices are refused`() {
        assertTrue(runCatching { Menu(title = "x", matrix = MenuMatrix(cells = ["0123456789"])) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { Menu(title = "x", matrix = MenuMatrix(map = mapOf("ab" to "a")), items = mapOf("a" to Item(material = "stone"))) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { Menu(title = "x", matrix = MenuMatrix(map = mapOf("a" to "gone"))) }.exceptionOrNull() is IllegalArgumentException)
    }
}

class ExampleMenu {
    @Test
    fun `the bundled paged example reads`() {
        val menu = Registry.format.decode(javaClass.getResource("/example-pages.conf")!!.readText())
        val pages = menu.pages!!
        assertEquals(Catalogs.Players(), pages.catalog)
        assertEquals(28, pages.slots.size)
        assertTrue(pages.slots.all { it in 0 until menu.size }, "every slot is inside the menu")
        assertTrue(pages.slots.none { it in menu.items.values.flatMap { item -> listOfNotNull(item.slot) } }, "no button sits on a listed slot")
        assertEquals(setOf("prev", "info", "next"), menu.items.keys)
    }

    @Test
    fun `the bundled example reads`() {
        val menu = Registry.format.decode(javaClass.getResource("/example.conf")!!.readText())
        assertEquals(["xmenu-example"], menu.commands)
        assertEquals(5.seconds, menu.refresh)
        assertEquals(setOf("info", "vip", "novip", "close"), menu.items.keys)
        assertEquals(Conditions.Permission("xalimenu.example.vip"), menu.items.getValue("vip").view?.require?.single()?.condition)
    }
}
