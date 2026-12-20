import mc.xalitoria.menu.paper.catalog.Catalogs
import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.condition.PlayerConditions
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.ItemFactory
import mc.xalitoria.menu.paper.runtime.LoadedMenu
import mc.xalitoria.menu.paper.runtime.TwoGenCache
import mc.xalitoria.menu.paper.runtime.clearTextCache
import mc.xalitoria.menu.paper.runtime.hasMatchingArg
import mc.xalitoria.menu.paper.runtime.layoutPage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.xalitoria.menu.Action
import net.xalitoria.menu.ItemProperty
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.model.Animation
import net.xalitoria.menu.model.Book
import net.xalitoria.menu.model.DynamicBoolean
import net.xalitoria.menu.model.DynamicInt
import net.xalitoria.menu.model.Frame
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Matrix
import net.xalitoria.menu.model.Menu
import net.xalitoria.menu.model.Pages
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Regression tests for runtime caching and fast-path optimizations in XaliMenu. */
class Optimizations {
    private val plain = PlainTextComponentSerializer.plainText()

    private val dummyPlayer: Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player

    private val dummyHost = object : Host {
        override fun run(actions: List<Action>, ctx: Context) = Unit
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    @Test
    fun `has matching arg handles nested braces and CMI gradients`() {
        val values = mapOf("name" to "Alex", "page" to "2")
        assertTrue(hasMatchingArg("Hello {name}", values))
        assertTrue(hasMatchingArg("{{name}}", values), "double braces wrapping an argument")
        assertTrue(hasMatchingArg("prefix {outer {name}}", values), "unclosed outer brace before matching arg")
        assertTrue(hasMatchingArg("{unknown} {name}", values), "non-matching arg before matching arg")
        assertTrue(hasMatchingArg("{#a0a>}Hello {name}{#fff<}", values), "CMI gradient followed by arg")
        assertTrue(hasMatchingArg("{#bad {name}}", values), "CMI-like prefix with nested matching arg")

        assertFalse(hasMatchingArg("{#a0a>}Hello{#fff<}", values), "pure CMI gradient has no matching arg")
        assertFalse(hasMatchingArg("Hello {other}", values), "unknown arg is not matching")
        assertFalse(hasMatchingArg("Hello {}", values), "empty braces are not matching")
        assertTrue(hasMatchingArg("{} {name}", values), "empty braces before matching arg")
        assertFalse(hasMatchingArg("Hello {", values), "dangling open brace")
        assertFalse(hasMatchingArg("Hello {name}", emptyMap()), "empty values map")

        // Pathological nested open braces must run in linear time.
        val nestedHit = "{".repeat(50_000) + "name}"
        val nestedMiss = "{".repeat(50_000) + "x}"
        assertTrue(hasMatchingArg(nestedHit, values))
        assertFalse(hasMatchingArg(nestedMiss, values))
    }

    @Test
    fun `two gen cache promotes warm entries and avoids clear-all cliff`() {
        val cache = TwoGenCache<String, String>(limit = 3)
        cache.put("a", "1")
        cache.put("b", "2")
        cache.put("c", "3")
        // 4th insert rotates generation 1 -> previous; entries a/b/c remain warm.
        cache.put("d", "4")
        assertEquals("1", cache["a"], "warm entry in previous stays accessible and promotes to current")
        assertEquals("2", cache["b"])
        // Fill current (already has d, a, b -> size 3), next insert rotates again; unpromoted "c" is dropped, promoted "a"/"b" survive.
        cache.put("e", "5")
        assertEquals("1", cache["a"])
        assertEquals("2", cache["b"])
        assertEquals("4", cache["d"])
        assertEquals("5", cache["e"])
        assertEquals(null, cache["c"], "cold unpromoted entry was evicted after two rotations")
        cache.clear()
        assertEquals(null, cache["a"])
        assertEquals(null, cache["e"])
    }

    @Test
    fun `dynamic component cache reuses rendered output and skips oversized text`() {
        clearTextCache()
        val firstCtx = Context(dummyPlayer, "m", mapOf("name" to "Alex"), dummyHost)
        val secondCtx = Context(dummyPlayer, "m", mapOf("name" to "Alex"), dummyHost)
        val otherCtx = Context(dummyPlayer, "m", mapOf("name" to "Steve"), dummyHost)

        val comp1 = firstCtx.component("&aHello &f{name}")
        assertSame(comp1, secondCtx.component("&aHello &f{name}"), "identical expanded dynamic text reuses cached Component")
        assertNotSame(comp1, otherCtx.component("&aHello &f{name}"))
        assertEquals("Hello Steve", plain.serialize(otherCtx.component("&aHello &f{name}")))

        clearTextCache()
        assertNotSame(comp1, firstCtx.component("&aHello &f{name}"), "clearTextCache evicts dynamic rendered components")

        val hugeCtx = Context(dummyPlayer, "m", mapOf("name" to "x".repeat(600)), dummyHost)
        assertNotSame(hugeCtx.component("&7{name}"), hugeCtx.component("&7{name}"), "oversized rendered text bypasses cache")
    }

    @Test
    fun `static text cache substitutes nested braces and clears on reload`() {
        clearTextCache()
        val staticCtx = Context(dummyPlayer, "m", emptyMap(), dummyHost)
        val first = staticCtx.component("{#a0a>}Static Title{#fff<}")
        assertSame(first, staticCtx.component("{#a0a>}Static Title{#fff<}"), "static text with CMI gradients reuses cached Component")

        val argCtx = Context(dummyPlayer, "m", mapOf("name" to "Alex"), dummyHost)
        assertEquals("{Alex}", plain.serialize(argCtx.component("{{name}}")))
        assertEquals("Hi {outer Alex}", plain.serialize(argCtx.component("Hi {outer {name}}")))
        assertEquals("{Steve}", plain.serialize(Context(dummyPlayer, "m", mapOf("name" to "Steve"), dummyHost).component("{{name}}")))

        clearTextCache()
        assertNotSame(first, staticCtx.component("{#a0a>}Static Title{#fff<}"), "clearTextCache evicts cached static components")
    }

    @Test
    fun `is static item classifies vanilla and dynamic items`() {
        assertTrue(ItemFactory.isStaticItem(Item(material = "stone", name = "&aPlain", lore = ["&7Line 1"])))
        assertTrue(ItemFactory.isStaticItem(Item(material = "minecraft:diamond_sword", name = "{#a0a>}Blade{#fff<}")))
        assertTrue(ItemFactory.isStaticItem(Item(material = "stone", amount = DynamicInt(4), glow = DynamicBoolean(true))))

        assertFalse(ItemFactory.isStaticItem(Item(material = "head:Steve")), "head source is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "nexo:ruby")), "custom item source is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "hdb:123")), "hdb source is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "%player_item%")), "placeholder material is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "{mat}")), "arg material is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "player_head", skull = "Steve")), "skull is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", nbt = "{a:1}")), "nbt is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", name = "Hi %player_name%")), "PAPI name is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", name = "Hi {name}")), "arg name is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", name = "{#a0a>}Hi {name}{#fff<}")), "gradient + arg is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", itemName = "{item}")), "arg item-name is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", lore = ["ok", "Page {page}"])), "arg lore is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", amount = DynamicInt("%player_level%"))), "dynamic amount is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", glow = DynamicBoolean("%player_is_op%"))), "dynamic glow is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", damage = DynamicInt("{dmg}"))), "dynamic damage is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", maxStackSize = DynamicInt("{s}"))), "dynamic max-stack-size is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", model = DynamicInt("{m}"))), "dynamic model is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", unbreakable = DynamicBoolean("{u}"))), "dynamic unbreakable is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", hideTooltip = DynamicBoolean("{h}"))), "dynamic hide-tooltip is not static")
        assertFalse(ItemFactory.isStaticItem(Item(material = "written_book", book = Book(pages = ["Hello {player}"]))), "dynamic book is not static")

        val customProp = object : ItemProperty {
            override fun apply(item: ItemStack, ctx: MenuContext) = Unit
        }
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", properties = mapOf("x:p" to customProp))), "custom property is not static")
    }

    @Test
    fun `page dependent items tracks all menu items including templates and empty`() {
        val staticBorder = Item(material = "gray_stained_glass_pane", slot = 0, name = " ")
        val nextBtn = Item(material = "arrow", slot = 53, name = "&aPage {page_next}")
        val invCounter = Item(material = "paper", inventorySlots = [4], name = "&7Total: {total}")
        val frameIndicator = Item(material = "lime_wool", slot = 8, name = "%xmenu_page%")
        val templateItem = Item(material = "player_head", name = "&e{name}", lore = ["&7#{index} of {total}"])
        val emptyItem = Item(material = "barrier", name = "&c0 / {pages}")

        val loaded = LoadedMenu("paged", Menu(
            title = "Paged ({page}/{pages})",
            size = 54,
            items = mapOf(
                "border" to staticBorder,
                "next"   to nextBtn,
                "inv"    to invCounter,
            ),
            pages = Pages(
                catalog = Catalogs.Worlds,
                slots = [10, 11],
                item = templateItem,
                empty = emptyItem,
            ),
            animation = Animation([Frame(items = mapOf("ind" to frameIndicator))]),
        ))
        assertFalse(staticBorder in loaded.pageDependentItems)
        assertTrue(nextBtn in loaded.pageDependentItems)
        assertTrue(invCounter in loaded.pageDependentItems)
        assertTrue(frameIndicator in loaded.pageDependentItems)
        assertTrue(templateItem in loaded.pageDependentItems, "paged item template referencing {total} must refresh when pageValues change")
        assertTrue(emptyItem in loaded.pageDependentItems, "paged empty item referencing {pages} must refresh when pageValues change")

        val matrixStatic = Item(material = "stone", name = "{name}")
        val matrixDynamic = Item(material = "diamond", name = "{name} ({page}/{pages})")
        val loadedMatrix = LoadedMenu("matrix", Menu(
            title = "Matrix",
            size = 27,
            pages = Pages(
                catalog = Catalogs.Worlds,
                matrix = Matrix(
                    cells = ["ab"],
                    templates = mapOf("a" to matrixStatic, "b" to matrixDynamic),
                ),
            ),
        ))
        assertFalse(matrixStatic in loadedMatrix.pageDependentItems)
        assertTrue(matrixDynamic in loadedMatrix.pageDependentItems, "paged matrix templates referencing {page} must be tracked")
    }

    @Test
    fun `layout page with null filter skips filtering and numbers only visible slice`() {
        val items = (1..20).map { mapOf("n" to it.toString()) }
        val page2 = layoutPage(items, [10, 11, 12], "n", descending = true, requested = 1, listable = null)
        assertEquals(7, page2.state.pages)
        assertEquals(20, page2.state.total)
        assertEquals(1, page2.state.page)
        assertEquals(
            listOf(
                Triple(10, "17", "4"),
                Triple(11, "16", "5"),
                Triple(12, "15", "6"),
            ),
            page2.placed.map { Triple(it.first, it.second.getValue("n"), it.second.getValue("index")) },
        )
    }

    @Test
    fun `regex condition cache handles valid invalid and dynamic patterns`() {
        val ctx = Context(dummyPlayer, "m", mapOf("pat" to "^[a-z]+$", "val" to "hello"), dummyHost)
        val cond = Conditions.Regex("{val}", "{pat}")
        assertTrue(cond.test(ctx))
        assertTrue(cond.test(ctx), "second evaluation hits regex cache")
        assertFalse(cond.test(Context(dummyPlayer, "m", mapOf("pat" to "^[a-z]+$", "val" to "123"), dummyHost)))
        assertFalse(cond.test(Context(dummyPlayer, "m", mapOf("pat" to "[unclosed", "val" to "abc"), dummyHost)), "invalid regex returns false without throwing")
    }

    @Test
    fun `cooldown variable normalization reuses compiled regex`() {
        assertEquals("cooldown_daily_reward_1", PlayerConditions.variable(" daily-reward:1 "))
        assertEquals("cooldown_abc_XYZ_09", PlayerConditions.variable("abc/XYZ.09"))
    }
}
