import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.catalog.Catalogs
import mc.xalitoria.menu.paper.format.MenuFormat
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.PageState
import mc.xalitoria.menu.paper.runtime.Placeholders
import mc.xalitoria.menu.paper.runtime.layoutPage
import mc.xalitoria.menu.paper.runtime.numbered
import mc.xalitoria.menu.paper.runtime.sortElements
import mc.xalitoria.menu.paper.util.legacy
import net.xalitoria.menu.Action
import net.xalitoria.menu.Catalog
import net.xalitoria.menu.CatalogType
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import net.xalitoria.menu.model.Pages
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.lang.reflect.Proxy
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Paging {
    private fun elements(vararg values: String) = values.map { mapOf("name" to it) }

    @Test
    fun `pages are counted from the total`() {
        assertEquals(1, PageState(0, 7, 0).pages, "an empty list still has a page")
        assertEquals(1, PageState(7, 7, 0).pages)
        assertEquals(2, PageState(8, 7, 0).pages)
        assertEquals(3, PageState(15, 7, 0).pages)
    }

    @Test
    fun `a requested page that does not exist becomes the nearest`() {
        assertEquals(0, PageState(10, 5, -3).page)
        assertEquals(1, PageState(10, 5, 9).page)
        assertEquals(0, PageState(0, 5, 4).page)
        assertEquals(5, PageState(10, 5, 1).from)
    }

    @Test
    fun `text sees pages from one`() {
        assertEquals(
            mapOf(
                "page"      to "2",
                "pages"     to "3",
                "total"     to "12",
                "page_next" to "3",
                "page_prev" to "1",
            ),
            PageState(12, 5, 1).values(),
        )
        assertEquals("1", PageState(12, 5, 0).values()["page_prev"], "stays on the first page at the start")
        assertEquals("3", PageState(12, 5, 2).values()["page_next"], "stays on the last page at the end")
    }

    @Test
    fun `sorting is by number when both are numbers`() {
        val list = elements("10", "9", "100")
        assertEquals(listOf("9", "10", "100"), sortElements(list, "name", false).map { it["name"] })
        assertEquals(listOf("100", "10", "9"), sortElements(list, "name", true).map { it["name"] })
    }

    @Test
    fun `sorting by text ignores case and keeps the order of equal ones`() {
        val list = [mapOf("n" to "bob", "id" to "1"), mapOf("n" to "Alice", "id" to "2"), mapOf("n" to "BOB", "id" to "3")]
        assertEquals(listOf("2", "1", "3"), sortElements(list, "n", false).map { it["id"] })
        assertEquals(listOf("1", "3", "2"), sortElements(list, "n", true).map { it["id"] })
    }

    @Test
    fun `an element without the value stays last`() {
        val list = [mapOf("id" to "x"), mapOf("n" to "b"), mapOf("n" to "a")]
        assertEquals(listOf("a", "b", null), sortElements(list, "n", false).map { it["n"] })
        assertEquals(listOf("b", "a", null), sortElements(list, "n", true).map { it["n"] })
        assertEquals(list, sortElements(list, null, false))
    }

    @Test
    fun `layout page top-k selection matches full sort across mixed numbers decimals ties and missing fields`() {
        val pool = [
            "0", "-0", "+0", "00010", "10", "9", "100", "-50", "+42",
            "10.0", "10.5", "-0.25", ".5", "1e3", "999999999999999999", "1000000000000000000", "1234567890123456789012345",
            "bob", "BOB", "Alice", "alice", "12a", "-", "+", ".", "NaN", "Infinity", "",
        ]
        val rng = Random(42)
        val slots = (10..21).toList() // 12 slots per page
        for (size in intArrayOf(1, 15, 250, 1_200)) {
            val rows = List(size) { i ->
                if (rng.nextInt(10) == 0) {
                    mapOf("id" to i.toString()) // missing sort key
                } else {
                    mapOf("id" to i.toString(), "v" to pool[rng.nextInt(pool.size)])
                }
            }
            for (desc in booleanArrayOf(false, true)) {
                val expectedAll = sortElements(rows, "v", desc)
                val pages = maxOf(1, (size + slots.size - 1) / slots.size)
                val testPages = listOf(0, 1, 2, pages / 2, pages - 2, pages - 1, pages + 5).distinct()
                for (req in testPages) {
                    val got = layoutPage(rows, slots, "v", desc, req, null)
                    val state = PageState(expectedAll.size, slots.size, req)
                    assertEquals(state, got.state)
                    val from = state.from
                    val count = minOf(slots.size, expectedAll.size - from)
                    val expectedPlaced = (0 until count).map { i ->
                        val idx = from + i
                        slots[i] to (expectedAll[idx] + ("index" to (idx + 1).toString()))
                    }
                    assertEquals(expectedPlaced, got.placed, "mismatch for size=$size desc=$desc req=$req")
                }
            }
        }
        // Also verify all-missing rows hit the top-k path cleanly.
        val allMissing = List(500) { mapOf("id" to it.toString()) }
        val missingPage = layoutPage(allMissing, slots, "v", descending = true, requested = 1, listable = null)
        assertEquals((12 until 24).map { it.toString() }, missingPage.placed.map { it.second.getValue("id") })
    }

    @Test
    fun `elements are numbered from one`() {
        assertEquals(listOf("1", "2"), numbered(elements("a", "b")).map { it["index"] })
    }

    private fun numbers(count: Int) = (1..count).map { mapOf("value" to it.toString()) }

    @Test
    fun `unlisted elements are dropped before the pages are cut`() {
        // Of 1..10 the odd ones are listed: 5 elements, 2 to a page. A gate applied after paging would leave short pages.
        val layout = layoutPage(numbers(10), [10, 11], null, false, 0) { it.getValue("value").toInt() % 2 == 1 }
        assertEquals(3, layout.state.pages)
        assertEquals(5, layout.state.total)
        assertEquals(listOf(10 to "1", 11 to "3"), layout.placed.map { it.first to it.second["value"] })
        val last = layoutPage(numbers(10), [10, 11], null, false, 2) { it.getValue("value").toInt() % 2 == 1 }
        assertEquals(listOf(10 to "9"), last.placed.map { it.first to it.second["value"] })
    }

    @Test
    fun `the index is the place in the listed elements`() {
        val layout = layoutPage(numbers(6), [0, 1], "value", true, 1) { it.getValue("value").toInt() != 5 }
        // Sorted 6 4 3 2 1 (5 is not listed), so the second page holds 3 and 2, at places 3 and 4.
        assertEquals(listOf("3" to "3", "4" to "2"), layout.placed.map { it.second.getValue("index") to it.second.getValue("value") })
    }

    @Test
    fun `a page beyond the end is the last one`() {
        val layout = layoutPage(numbers(5), [0, 1], null, false, 99) { true }
        assertEquals(2, layout.state.page)
        assertEquals(listOf("5"), layout.placed.map { it.second["value"] })
    }

    @Test
    fun `nothing listed is empty`() {
        val layout = layoutPage(numbers(3), [0, 1], null, false, 4) { false }
        assertTrue(layout.empty)
        assertEquals(0, layout.state.page)
        assertEquals("1", layout.state.values()["pages"])
        assertTrue(layoutPage([], [0], null, false, 0) { true }.empty)
    }

    @Test
    fun `MiniMessage comes out as legacy text with hex kept`() {
        assertEquals("§x§1§2§3§4§5§6text §c§lbold text", ctx().legacy("<color:#123456>text <red><bold>bold text</bold>"))
    }

    @Test
    fun `a title is colored by the color library`() {
        val ctx = ctx("%rank%" to "&aVIP", args = mapOf("who" to "&cSteve"))
        assertEquals("§x§f§f§0§0§0§0Hi", ctx.legacy("&#ff0000Hi"))
        assertEquals("§aPlayers §7(2/5)", ctx.legacy("&aPlayers &7(2/5)"))
        assertEquals("§aVIP §7Steve", ctx.legacy("%rank% &7{who}"), "colors typed in an argument are taken out")
    }

    // The catalogs, against a context that answers placeholders from a table.

    private val host = object : Host {
        override fun run(actions: List<Action>, ctx: Context) = Unit
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    private fun ctx(vararg placeholders: Pair<String, String>, args: Map<String, String> = emptyMap()): Context {
        val values = mapOf(*placeholders)
        Placeholders.resolver = { _, text -> values.entries.fold(text) { acc, (key, value) -> acc.replace(key, value) } }
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player
        return Context(player, "test", args, host)
    }

    @Test
    fun `values lists entries and pieces of text`() {
        val ctx = ctx("%list%" to "red; green ;;blue")
        assertEquals(listOf("x", "red", "green", "blue"), Catalogs.Values(list = ["x"], text = "%list%", separator = ";").elements(ctx).map { it["value"] })
        assertEquals(listOf("red", " green ", "blue"), Catalogs.Values(text = "%list%", separator = ";", trim = false).elements(ctx).map { it["value"] })
    }

    @Test
    fun `the separator of values is not a pattern`() {
        assertEquals(listOf("a", "b"), Catalogs.Values(text = "a.b", separator = ".").elements(ctx()).map { it["value"] })
        assertFailsWith<IllegalArgumentException> { Catalogs.Values(separator = "") }
    }

    @Test
    fun `range includes both ends`() {
        assertEquals(listOf("1", "2", "3"), Catalogs.Range("1", "3").elements(ctx()).map { it["value"] })
        assertEquals(listOf("1", "3", "5"), Catalogs.Range("1", "5", step = 2).elements(ctx()).map { it["value"] })
        assertEquals(listOf("3", "2", "1"), Catalogs.Range("1", "3", descending = true).elements(ctx()).map { it["value"] })
        assertEquals(listOf("4", "5"), Catalogs.Range("%from%", "5").elements(ctx("%from%" to "4")).map { it["value"] })
        assertEquals(emptyList(), Catalogs.Range("5", "1").elements(ctx()))
        assertEquals(emptyList(), Catalogs.Range("x", "1").elements(ctx()), "a start that isn't a number gives nothing")
        assertFailsWith<IllegalArgumentException> { Catalogs.Range("1", "2", step = 0) }
    }

    @Test
    fun `range is limited`() {
        assertEquals(Catalogs.LIMIT, Catalogs.Range("1", "999999999").elements(ctx()).size)
    }

    @Test
    fun `the element is in scope for text`() {
        val base = ctx(args = mapOf("who" to "Steve"))
        val element = base.with(mapOf("name" to "Alex", "who" to "Alex"))
        assertEquals("Alex and Alex", element.parse("{name} and {who}"), "the more local value counts")
        assertEquals("Steve", base.parse("{who}"), "the menu's own context is untouched")
        assertEquals("{name}", base.parse("{name}"))
        assertEquals("AB", element.with(mapOf("name" to "B")).parse("A{name}"))
    }

    @Test
    fun `an element value cannot start a placeholder`() {
        assertEquals("show secretx", ctx("%secret%" to "leaked").with(mapOf("name" to "%secret%\nx")).parse("show {name}"), "the % and the line break are taken out, nothing is looked up")
    }

    @Test
    fun `text with a scope is not kept for reuse`() {
        // The same text must give the value of each element, not whatever it was first asked with.
        val base = ctx()
        assertEquals("a", base.with(mapOf("name" to "a")).parse("{name}"))
        assertEquals("b", base.with(mapOf("name" to "b")).parse("{name}"))
    }

    @Test
    fun `the context asked for carries the actions the page needs`() {
        val calls = mutableListOf<String>()
        val recording = object : Host by host {
            override fun page(player: Player, relative: Boolean, value: Int) {
                calls += "${if (relative) "by" else "to"} $value"
            }
        }
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player
        val ctx: MenuContext = Context(player, "test", emptyMap(), recording)
        Actions.Page(by = 1).run(ctx)
        Actions.Page(by = -2).run(ctx)
        Actions.Page(to = "first").run(ctx)
        Actions.Page(to = "last").run(ctx)
        Actions.Page(to = "4").run(ctx)
        assertEquals(listOf("by 1", "by -2", "to 1", "to ${Int.MAX_VALUE}", "to 4"), calls)
        assertFailsWith<IllegalArgumentException> { Actions.Page(to = "soon").run(ctx) }
    }

    @Test
    fun `page needs exactly one of by and to`() {
        assertFailsWith<IllegalArgumentException> { Actions.Page() }
        assertFailsWith<IllegalArgumentException> { Actions.Page(by = 1, to = "last") }
    }

    // Reading the menu file.

    @Test
    fun `a paged menu is read`() {
        val menu = Registry.format.decode("""
            title = "Players"
            size = 54
            pages {
              catalog { type = players, include-self = false }
              slots = [10, 11, 12]
              sort = name
              descending = true
              item {
                material = "head:{name}"
                name = "&e{name}"
                view.require = [{ condition { type = permission, node = "see.{name}" } }]
                click.left.actions = [{ type = player, command = "msg {name} hi" }]
              }
              empty { material = barrier, name = "&cNobody" }
            }
            items.next {
              material = arrow
              slot = 53
              name = "Page {page} of {pages}"
              click.any.actions = [{ type = page, by = 1 }]
            }
        """.trimIndent())
        val pages = menu.pages!!
        assertEquals(Catalogs.Players(includeSelf = false), pages.catalog)
        assertEquals([10, 11, 12], pages.slots)
        assertEquals("name", pages.sort)
        assertTrue(pages.descending)
        assertEquals("head:{name}", pages.item?.material)
        assertEquals("barrier", pages.empty?.material)
        assertEquals([Actions.Page(by = 1)], menu.items.getValue("next").click.any?.actions)
    }

    @Test
    fun `a paged menu is written and read back`() {
        val menu = Menu(
            title = "Numbers",
            pages = Pages(
                catalog = Catalogs.Range("1", "100", step = 3),
                slots = [0, 1, 2],
                item = Item(material = "stone", name = "{value}"),
                sort = "value",
            ),
        )
        assertEquals(menu, Registry.format.decode(Registry.format.encode(menu)))
    }

    @Test
    fun `a paged menu needs slots without repeats`() {
        val item = Item(material = "stone")
        assertFailsWith<IllegalArgumentException> { Pages(Catalogs.Worlds, [], item) }
        assertFailsWith<IllegalArgumentException> { Pages(Catalogs.Worlds, [1, 1], item) }
        assertFailsWith<Exception> {
            Registry.format.decode("title = x\npages { catalog { type = worlds }, slots = [], item { material = stone } }")
        }
    }

    // Catalogs of other plugins.

    private val owner = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { proxy, method, args ->
        when (method.name) {
            "equals" -> proxy === args[0]
            "hashCode" -> 1
            else -> null
        }
    } as Plugin

    private class Homes(val count: Int) : Catalog {
        override fun elements(ctx: MenuContext) = (1..count).map { mapOf("name" to "home$it") }
    }

    private val menu = """
        title = x
        pages { catalog { type = "test:homes", count = 3 }, slots = [0, 1], item { material = stone } }
    """.trimIndent()

    @Test
    fun `a catalog of another plugin is read from menu files`() {
        val registry = TypeRegistry().also { Catalogs.register(it); Actions.register(it) }
        assertFailsWith<Exception> { MenuFormat(registry.module, registry.externalNames).decode(menu) }

        registry.addCatalog(owner, "test:homes", CatalogType { Homes(it.int("count", 1)) })
        assertEquals(setOf("test:homes"), registry.externalNames)
        val catalog = MenuFormat(registry.module, registry.externalNames).decode(menu).pages!!.catalog
        assertEquals(3, (catalog as Homes).count)

        assertTrue(registry.removeAll(owner))
        assertEquals(emptySet(), registry.externalNames)
        assertFailsWith<Exception> { MenuFormat(registry.module, registry.externalNames).decode(menu) }
    }

    @Test
    fun `catalogs say what their elements hold`() {
        val registry = TypeRegistry().also { Catalogs.register(it) }
        assertEquals(setOf("name", "uuid"), registry.catalogInfo.getValue("players").keys)
        assertEquals(setOf("name", "environment"), registry.catalogInfo.getValue("worlds").keys)
        assertEquals(setOf("value"), registry.catalogInfo.getValue("range").keys)

        registry.addCatalog(owner, "test:homes", CatalogType { Homes(1) }, mapOf("name" to "home1", "world" to "world"))
        assertEquals(mapOf("name" to "home1", "world" to "world"), registry.catalogInfo["test:homes"])
        registry.addCatalog(owner, "test:other", CatalogType { Homes(1) })
        assertEquals(emptyMap(), registry.catalogInfo["test:other"], "a catalog that says nothing is still listed")
        registry.addCatalog(owner, "test:warps", CatalogType { Homes(1) }, mapOf("name" to "spawn"), mapOf("world" to "world_nether", "limit" to "10"))
        assertEquals(mapOf("world" to "world_nether", "limit" to "10"), registry.catalogSettings["test:warps"])
        assertEquals(setOf("test:warps"), registry.catalogSettings.keys, "only a catalog that described its settings is listed")

        registry.removeAll(owner)
        assertEquals(setOf("players", "worlds", "values", "range", "menus", "inventory", "entities"), registry.catalogInfo.keys, "what a plugin said goes with it")
        assertEquals(emptyMap(), registry.catalogSettings)
    }

    @Test
    fun `entities is read with its settings`() {
        val catalog = Registry.format.decode(
            "title = x\npages { catalog { type = entities, radius = 16.5, types = [villager, zombie], named-only = true, include-players = true }, slots = [0], item { material = paper, name = \"{name} ({distance}m)\" } }"
        ).pages!!.catalog
        assertEquals(Catalogs.Entities(radius = 16.5, types = ["villager", "zombie"], namedOnly = true, includePlayers = true), catalog)
        assertEquals(setOf("type", "name", "uuid", "distance", "x", "y", "z", "world"), Registry.registry.catalogInfo.getValue("entities").keys)
        assertFailsWith<IllegalArgumentException> { Catalogs.Entities(radius = 0.0) }
        assertFailsWith<IllegalArgumentException> { Catalogs.Entities(radius = 200.0) }
    }

    @Test
    fun `inventory is read with its settings`() {
        val catalog = Registry.format.decode("title = x\npages { catalog { type = inventory, armor = true }, slots = [0], item { material = \"{material}\" } }").pages!!.catalog
        assertEquals(Catalogs.Inventory(armor = true), catalog)
        assertEquals(setOf("slot", "material", "amount", "name"), Registry.registry.catalogInfo.getValue("inventory").keys)
    }

    @Test
    fun `menus lists the loaded menus and is empty without the plugin`() {
        val catalog = Registry.format.decode("title = x\npages { catalog { type = menus, include-self = true }, slots = [0], item { material = stone } }").pages!!.catalog
        assertEquals(Catalogs.Menus(includeSelf = true), catalog)
        assertEquals(emptyList(), Catalogs.Menus().elements(ctx()), "no plugin is running in a test, so there is nothing to list")
    }

    @Test
    fun `a catalog name can be taken only once`() {
        val registry = TypeRegistry().also { Catalogs.register(it) }
        registry.addCatalog(owner, "test:homes", CatalogType { Homes(1) })
        assertFailsWith<IllegalArgumentException> { registry.addCatalog(owner, "test:homes", CatalogType { Homes(1) }) }
        assertFailsWith<IllegalArgumentException> { registry.addCatalog(owner, "homes", CatalogType { Homes(1) }) }
        assertFailsWith<IllegalArgumentException> { registry.addCatalog(null, Catalogs.Worlds::class, Catalogs.Worlds.serializer()) }
    }
}
