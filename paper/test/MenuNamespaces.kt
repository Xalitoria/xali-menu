import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.runtime.MenuNames
import mc.xalitoria.menu.paper.runtime.MenuRegistrations
import mc.xalitoria.menu.paper.runtime.MenuSources
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Namespaces: the folders of `menus/`, the folders plugins register, and what happens when two want the same one. */
class MenuNamespaces {
    private val server: Path = Files.createTempDirectory("xm-namespaces")
    private val menus: Path = server.resolve("XaliMenu/menus").also { it.createDirectories() }
    private val registrations = MenuRegistrations()
    private val sources = MenuSources({ menus }, { server }, registrations)

    @AfterTest
    fun clean() {
        server.toFile().deleteRecursively()
    }

    private fun menu(path: Path) {
        path.parent.createDirectories()
        path.writeText("title = \"x\"\n")
    }

    private fun ids() = sources.all().map { it.id }

    @Test
    fun `a menu in the root has no namespace`() {
        menu(menus.resolve("hub.conf"))
        assertEquals(listOf("hub"), ids())
        assertEquals("", sources.all().single().namespace)
    }

    @Test
    fun `a folder of menus is a namespace`() {
        menu(menus.resolve("shop/food.conf"))
        menu(menus.resolve("shop/tools/pick.conf"))
        menu(menus.resolve("hub.conf"))
        assertEquals(setOf("hub", "shop/tools:pick", "shop:food"), ids().toSet())
    }

    @Test
    fun `hidden folders and other files are not menus`() {
        menu(menus.resolve(".backup/old.conf"))
        menus.resolve("notes.txt").writeText("x")
        menus.resolve("hub.conf.bak").writeText("x")
        menu(menus.resolve("hub.conf"))
        assertEquals(listOf("hub"), ids())
    }

    @Test
    fun `a plugin's folder is its namespace`() {
        val owner = Any()
        val folder = server.resolve("XaliCrates/menus")
        menu(folder.resolve("history.conf"))
        menu(folder.resolve("admin/keys.conf"))
        registrations.addFolder(owner, "xalicrates", folder)
        assertEquals(setOf("xalicrates:history", "xalicrates/admin:keys"), ids().toSet())
        assertEquals("xalicrates", sources.namespaceOf(owner, "xalicrates"))
    }

    @Test
    fun `a registered file is one menu`() {
        val file = server.resolve("Shop/gui.conf")
        menu(file)
        menu(server.resolve("Shop/other.conf"))
        registrations.addFile(Any(), "shop", file)
        assertEquals(listOf("shop:gui"), ids())
    }

    @Test
    fun `what a plugin registered goes with it`() {
        val owner = Any()
        menu(server.resolve("A/m.conf"))
        registrations.addFolder(owner, "a", server.resolve("A"))
        assertEquals(listOf("a:m"), ids())
        assertTrue(registrations.removeAll(owner))
        assertEquals(emptyList(), ids())
        assertFalse(registrations.removeAll(owner))
    }

    @Test
    fun `the type registry takes it away with the rest`() {
        val registry = TypeRegistry()
        val owner = Any()
        menu(server.resolve("A/m.conf"))
        registry.menuRegistrations.addFolder(owner, "a", server.resolve("A"))
        val read = MenuSources({ menus }, { server }, registry.menuRegistrations)
        assertEquals(listOf("a:m"), read.all().map { it.id })
        assertTrue(registry.removeAll(owner), "there was something to take away")
        assertEquals(emptyList(), read.all())
    }

    @Test
    fun `two places wanting the same namespace are called by their folders`() {
        val first = Any()
        val second = Any()
        menu(server.resolve("One/menus/a.conf"))
        menu(server.resolve("Two/menus/a.conf"))
        registrations.addFolder(first, "shared", server.resolve("One/menus"))
        assertEquals("shared", sources.namespaceOf(first, "shared"))
        registrations.addFolder(second, "shared", server.resolve("Two/menus"))
        assertEquals("One/menus", sources.namespaceOf(first, "shared"))
        assertEquals("Two/menus", sources.namespaceOf(second, "shared"))
        assertEquals(setOf("One/menus:a", "Two/menus:a"), ids().toSet())
    }

    @Test
    fun `a folder of menus and a plugin can want the same namespace`() {
        menu(menus.resolve("crates/mine.conf"))
        menu(menus.resolve("crates/deep/x.conf"))
        menu(server.resolve("XaliCrates/menus/history.conf"))
        registrations.addFolder(Any(), "crates", server.resolve("XaliCrates/menus"))
        // The folder of the menus folder goes by its path, and so do the folders below it, so that they still belong together.
        assertEquals(
            setOf("XaliMenu/menus/crates:mine", "XaliMenu/menus/crates/deep:x", "XaliCrates/menus:history"),
            ids().toSet(),
        )
    }

    @Test
    fun `the same namespace in another case is the same namespace`() {
        val first = Any()
        val second = Any()
        menu(server.resolve("A/m.conf"))
        menu(server.resolve("B/m.conf"))
        registrations.addFolder(first, "shop", server.resolve("A"))
        registrations.addFolder(second, "SHOP", server.resolve("B"))
        assertEquals(setOf("A:m", "B:m"), ids().toSet())
    }

    @Test
    fun `a plugin may register several places under one namespace`() {
        val owner = Any()
        menu(server.resolve("P/menus/a.conf"))
        menu(server.resolve("P/extra.conf"))
        registrations.addFolder(owner, "p", server.resolve("P/menus"))
        registrations.addFile(owner, "p", server.resolve("P/extra.conf"))
        assertEquals(setOf("p:a", "p:extra"), ids().toSet())
    }

    @Test
    fun `the first of two menus with one name is kept`() {
        val owner = Any()
        menu(server.resolve("P/a.conf"))
        menu(server.resolve("P/more/a.conf"))
        registrations.addFile(owner, "p", server.resolve("P/a.conf"))
        registrations.addFile(owner, "p", server.resolve("P/more/a.conf"))
        assertEquals(listOf("p:a"), ids())
        assertEquals(1, sources.problems.size)
    }

    @Test
    fun `a namespace is lower case letters digits and some signs`() {
        assertFailsWith<IllegalArgumentException> { registrations.addFolder(Any(), "bad:name", server) }
        assertFailsWith<IllegalArgumentException> { registrations.addFolder(Any(), "", server) }
        assertFailsWith<IllegalArgumentException> { registrations.addFolder(Any(), "a b", server) }
        registrations.addFolder(Any(), "Shop_2.x", server)
    }

    @Test
    fun `a name finds the menu by its id or by the name alone when that is unique`() {
        val ids = ["hub", "shop:food", "shop:tools", "xalicrates:history", "other:tools"]
        assertEquals("shop:food", MenuNames.resolve(ids, "shop:food"))
        assertEquals("shop:food", MenuNames.resolve(ids, "SHOP:Food"))
        assertEquals("shop:food", MenuNames.resolve(ids, "food"), "only one namespace has food")
        assertEquals("xalicrates:history", MenuNames.resolve(ids, "history"))
        assertEquals("hub", MenuNames.resolve(ids, "HUB"))
        assertNull(MenuNames.resolve(ids, "tools"), "two namespaces have tools, so it is neither")
        assertNull(MenuNames.resolve(ids, "nope:food"), "a namespace that is not there does not fall back to the name")
        assertNull(MenuNames.resolve(ids, "missing"))
    }

    @Test
    fun `a root menu wins an exact name over namespaced ones`() {
        assertEquals("tools", MenuNames.resolve(["tools", "shop:tools"], "tools"))
    }

    @Test
    fun `a folder that cannot be read leaves the rest alone`() {
        menu(menus.resolve("hub.conf"))
        menu(menus.resolve("locked/inside.conf"))
        menu(menus.resolve("open/fine.conf"))
        val locked = menus.resolve("locked")
        val permissions = Files.getPosixFilePermissions(locked)
        try {
            Files.setPosixFilePermissions(locked, emptySet())
            val found = ids().toSet()
            assertTrue("hub" in found && "open:fine" in found, "the readable menus are still found: $found")
        } finally {
            Files.setPosixFilePermissions(locked, permissions)
        }
    }
}
