import fixture.shared.Seen
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.extension.Extensions
import mc.xalitoria.menu.paper.extension.Extensions.State
import mc.xalitoria.menu.paper.format.MenuFormat
import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.MenuExtension
import org.bukkit.entity.Player
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.io.File
import java.lang.reflect.Proxy
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.logging.Logger
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Extension jars, read from a folder: the jars are made here out of the classes of `fixture/ext/<name>`, which the plugin's own
 * loader is not allowed to see, so that they are really loaded from the jar by the extension's loader.
 */
class ExtensionLoading {
    /** Hides the fixtures from the loader the extensions get as their parent, as the plugin's loader does not have them. */
    private object Hiding : ClassLoader(Extensions::class.java.classLoader) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (name.startsWith("fixture.ext.") || name.startsWith("fixture.dep.")) throw ClassNotFoundException(name)
            return super.loadClass(name, resolve)
        }
    }

    private val classes = File(Seen::class.java.protectionDomain.codeSource.location.toURI())

    private val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { proxy, method, args ->
        when (method.name) {
            "equals" -> proxy === args[0]
            "hashCode" -> 1
            else -> null
        }
    } as Plugin

    private lateinit var folder: Path

    private inner class FakeHost : Extensions.Host {
        val enabled = HashMap<String, ClassLoader>()
        val listening = ArrayList<Listener>()
        val released = ArrayList<AutoCloseable>()
        val fired = ArrayList<String>()
        override val plugin: Plugin get() = this@ExtensionLoading.plugin
        override val folder: Path get() = this@ExtensionLoading.folder
        override val logger: Logger = Logger.getLogger("ExtensionLoading").also { it.useParentHandlers = false }
        override val parent: ClassLoader get() = Hiding
        override fun enabledPlugins(): Map<String, ClassLoader> = enabled
        override fun listen(listener: Listener) { listening += listener }
        override fun unlisten(listener: Listener) { listening -= listener }
        override fun fire(name: String, player: Player, values: Map<String, String>): Boolean { fired += name; return true }
        override fun release(loader: AutoCloseable) { released += loader; loader.close() }
    }

    private val registry = TypeRegistry().also {
        Actions.register(it)
        Conditions.register(it)
    }
    private val host = FakeHost()
    /** What the menus say the namespace of an owner is; nothing, until a test says. */
    private var namespaces: (Any, String) -> String? = { _, _ -> null }
    private var menuIds: (Any, String) -> String? = { _, _ -> null }
    private val extensions = Extensions(
        host = host,
        registry = registry,
        namespaceOf = { owner, namespace -> namespaces(owner, namespace) },
        menuIdOf = { owner, name -> menuIds(owner, name) },
    )

    @BeforeTest
    fun setUp() {
        Seen.reset()
        folder = Files.createTempDirectory("extensions")
    }

    @AfterTest
    fun tearDown() {
        extensions.unload()
        folder.toFile().deleteRecursively()
    }

    /** Writes `<name>.jar` into the folder with the classes of the packages under `fixture/ext`, and the services file if one is given. */
    private fun jar(name: String, vararg packages: String, services: List<String>? = null, into: Path = folder) {
        into.createDirectories()
        JarOutputStream(Files.newOutputStream(into.resolve("$name.jar"))).use { out ->
            for (pack in packages) {
                val dir = File(classes, pack)
                for (file in dir.walkTopDown().filter { it.isFile && it.extension == "class" }) {
                    out.putNextEntry(JarEntry(file.relativeTo(classes).invariantSeparatorsPath))
                    out.write(file.readBytes())
                    out.closeEntry()
                }
            }
            if (services != null) {
                out.putNextEntry(JarEntry("META-INF/services/net.xalitoria.menu.MenuExtension"))
                out.write(services.joinToString("\n").toByteArray())
                out.closeEntry()
            }
        }
    }

    private val menu = """
        title = "x"
        items.a {
          material = stone
          slot = 0
          "plain:badge" { label = "gold" }
          click.any {
            require = { require = [{ condition = { type = "plain:yes" } }] }
            actions = [{ type = "plain:ping", n = 4 }]
          }
        }
    """.trimIndent()

    private fun decodes(): Boolean = runCatching { MenuFormat(registry.module, registry.externalNames, registry.activatorNames, registry.propertyNames).decode(menu) }.isSuccess

    @Test
    fun `the folder is made when it is not there`() {
        folder.toFile().deleteRecursively()
        assertEquals(0, extensions.load())
        assertTrue(folder.exists())
        assertEquals(emptyList(), extensions.entries)
    }

    @Test
    fun `a jar is read and what it adds is named after it`() {
        jar("plain", "fixture/ext/plain")
        assertFalse(decodes(), "the menu needs the extension")
        assertEquals(1, extensions.load())
        val entry = assertNotNull(extensions.find("plain"))
        assertEquals(State.Registered, entry.state)
        assertEquals("1.2.3", entry.version)
        assertEquals("tests", entry.author)
        assertEquals(setOf("plain:ping", "plain:yes", "plain:rows"), registry.externalNames)
        assertEquals(setOf("plain:emote"), registry.activatorNames)
        assertEquals(setOf("plain:badge"), registry.propertyNames)
        assertEquals(mapOf("label" to "vip"), registry.itemPropertyInfo["plain:badge"])
        assertEquals(setOf("plain:things"), registry.completerNames)
        assertEquals(setOf("plainsource"), registry.sources.keys)
        assertEquals(mapOf("name" to "x"), registry.catalogInfo["plain:rows"])
        assertEquals(mapOf("world" to "w"), registry.catalogSettings["plain:rows"])
        assertTrue(decodes(), "the menu is read with what the extension added")
        assertEquals(
            listOf("action plain:ping", "condition plain:yes", "catalog plain:rows", "activator plain:emote", "item source plainsource:", "item property plain:badge", "completer @plain:things"),
            extensions.added(entry),
        )
        assertEquals(1, host.listening.size)
        assertTrue(Seen.log.single().startsWith("plain registered with data in plain"))
    }

    @Test
    fun `the classes come from the jar and the API from the plugin`() {
        jar("plain", "fixture/ext/plain")
        extensions.load()
        val extension = assertNotNull(extensions.find("plain")?.extension)
        assertTrue(extension.javaClass.classLoader is URLClassLoader, "loaded from the jar")
        assertEquals(MenuExtension::class.java.name, extension.javaClass.superclass.name)
        assertTrue(MenuExtension::class.java === extension.javaClass.superclass, "the API is the plugin's, not a copy")
    }

    @Test
    fun `an activator of an extension fires under its full name`() {
        jar("plain", "fixture/ext/plain")
        extensions.load()
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player
        Seen.activator!!.fire(player, emptyMap())
        assertEquals(listOf("plain:emote"), host.fired)
    }

    @Test
    fun `unloading takes everything away and lets go of the jar`() {
        jar("plain", "fixture/ext/plain")
        extensions.load()
        extensions.unload()
        assertEquals(emptySet(), registry.externalNames)
        assertEquals(emptySet(), registry.activatorNames)
        assertEquals(emptySet(), registry.propertyNames)
        assertEquals(emptyMap(), registry.itemPropertyInfo)
        assertEquals(emptySet(), registry.completerNames)
        assertEquals(emptySet(), registry.sources.keys)
        assertEquals(emptySet(), registry.catalogInfo.keys.filter { it.startsWith("plain:") }.toSet())
        assertEquals(emptyList(), host.listening)
        assertEquals(1, host.released.size)
        assertEquals(emptyList(), extensions.entries)
        assertTrue("plain unregistered" in Seen.log)
        assertFalse(decodes())
        // And it can be read again.
        assertEquals(1, extensions.load())
        assertTrue(decodes())
    }

    @Test
    fun `loading twice without unloading is a mistake`() {
        jar("plain", "fixture/ext/plain")
        assertFalse(extensions.isLoaded)
        extensions.load()
        assertTrue(extensions.isLoaded)
        assertEquals(1, extensions.ensureLoaded(), "ensureLoaded is idempotent once loaded")
        assertFailsWith<IllegalStateException> { extensions.load() }
        extensions.unload()
        assertFalse(extensions.isLoaded)
    }

    @Test
    fun `an extension waits for its plugins and goes with them`() {
        jar("needy", "fixture/ext/needy")
        assertEquals(0, extensions.load())
        val entry = assertNotNull(extensions.find("needy"))
        assertEquals(State.Waiting(["Needed"]), entry.state)
        assertEquals(emptySet(), registry.externalNames)

        // Another plugin comes; the extension is not for it.
        host.enabled["other"] = Hiding
        assertFalse(extensions.pluginEnabled("Other"))

        // The plugin it is for has classes that only its own loader has.
        val dependency = Files.createTempDirectory("dependency").also { it.toFile().deleteOnExit() }.resolve("dependency.jar")
        JarOutputStream(Files.newOutputStream(dependency)).use { out ->
            out.putNextEntry(JarEntry("fixture/dep/Dep.class"))
            out.write(File(classes, "fixture/dep/Dep.class").readBytes())
            out.closeEntry()
        }
        val loader = URLClassLoader(arrayOf(dependency.toUri().toURL()), Hiding)
        host.enabled["needed"] = loader
        assertTrue(extensions.pluginEnabled("Needed"), "the name is not case sensitive")
        assertEquals(State.Registered, entry.state)
        assertEquals(setOf("needy:go"), registry.externalNames)
        assertSame(loader, Seen.depLoader, "the class of the plugin was found through the plugin's loader")

        assertTrue(extensions.pluginDisabled("needed"))
        assertEquals(State.Waiting(["needed"]), entry.state)
        assertEquals(emptySet(), registry.externalNames)
        assertTrue("needy unregistered" in Seen.log)
        assertFalse(extensions.pluginDisabled("needed"), "nothing left to take away")

        assertTrue(extensions.pluginEnabled("Needed"))
        assertEquals(setOf("needy:go"), registry.externalNames)
        loader.close()
    }

    @Test
    fun `a registration that fails is taken back`() {
        jar("broken", "fixture/ext/broken")
        assertEquals(0, extensions.load())
        assertEquals(State.Failed("boom"), extensions.find("broken")?.state)
        assertEquals(emptySet(), registry.externalNames, "the action it added before it failed is gone")
        assertEquals(emptyList(), host.listening)
        assertTrue("broken unregistered" in Seen.log, "it is told, so that it can stop what it started")
    }

    @Test
    fun `a class of a plugin that is not there is explained`() {
        jar("linkage", "fixture/ext/linkage")
        extensions.load()
        val state = extensions.find("linkage")?.state as State.Failed
        assertTrue("towny.object.Town" in state.reason && "not there" in state.reason, state.reason)
    }

    @Test
    fun `an identifier can be used only once`() {
        jar("a-plain", "fixture/ext/plain")
        jar("b-clash", "fixture/ext/clash")
        assertEquals(1, extensions.load())
        val states = extensions.entries.map { it.source.label to it.state }
        assertEquals("a-plain.jar", states[0].first)
        assertEquals(State.Registered, states[0].second)
        assertTrue((states[1].second as State.Failed).reason.contains("also used"))
        assertEquals("1.2.3", extensions.find("plain")?.version, "the first one keeps the name")
    }

    @Test
    fun `an identifier must be lower case words`() {
        jar("badid", "fixture/ext/badid")
        extensions.load()
        val state = extensions.entries.single().state as State.Failed
        assertTrue("not an identifier" in state.reason, state.reason)
    }

    @Test
    fun `a path traversal identifier is refused`() {
        jar("traversal", "fixture/ext/traversal")
        assertEquals(0, extensions.load())
        val state = extensions.entries.single().state as State.Failed
        assertTrue("not an identifier" in state.reason, state.reason)
    }

    @Test
    fun `a name cannot carry another identifier`() {
        jar("badname", "fixture/ext/badname")
        extensions.load()
        val state = extensions.find("badname")?.state as State.Failed
        assertTrue("isn't a name" in state.reason, state.reason)
        assertEquals(emptySet(), registry.externalNames)
    }

    @Test
    fun `an extension that cannot register is skipped`() {
        jar("skip", "fixture/ext/skip")
        assertEquals(0, extensions.load())
        assertEquals(State.Skipped, extensions.find("skipped")?.state)
    }

    @Test
    fun `a jar with no extension is reported`() {
        jar("empty", "fixture/ext/empty")
        Files.writeString(folder.resolve("broken.jar"), "this is not a jar")
        Files.writeString(folder.resolve("notes.txt"), "not a jar either")
        assertEquals(0, extensions.load())
        assertEquals(emptyList(), extensions.entries)
        assertEquals(setOf("empty.jar", "broken.jar"), extensions.problems.keys)
        assertTrue("MenuExtension" in extensions.problems.getValue("empty.jar"))
    }

    @Test
    fun `the services file names the extensions`() {
        jar("twin", "fixture/ext/twin")
        extensions.load()
        assertEquals(setOf("first", "second"), extensions.entries.map { it.identifier }.toSet(), "without the file every class that is one is used")
        extensions.unload()

        jar("twin", "fixture/ext/twin", services = ["# the one we want", "fixture.ext.twin.Second", ""])
        extensions.load()
        assertEquals(listOf("second"), extensions.entries.map { it.identifier })
        extensions.unload()

        jar("twin", "fixture/ext/twin", services = ["fixture.ext.twin.Nope"])
        extensions.load()
        assertEquals(emptyList(), extensions.entries)
        assertTrue("Nope" in extensions.problems.getValue("twin.jar"))
    }

    @Test
    fun `the loader of a jar does not see the jars of others`() {
        jar("plain", "fixture/ext/plain")
        jar("needy", "fixture/ext/needy")
        extensions.load()
        assertEquals(2, extensions.entries.map { it.extension!!.javaClass.classLoader }.distinct().size)
        assertFailsWith<ClassNotFoundException> {
            Class.forName("fixture.ext.needy.Go", false, extensions.find("plain")!!.extension!!.javaClass.classLoader)
        }
    }

    @Test
    fun `a jar that is gone is not loaded again`() {
        jar("plain", "fixture/ext/plain")
        extensions.load()
        extensions.unload()
        folder.resolve("plain.jar").deleteIfExists()
        assertEquals(0, extensions.load())
        folder.resolve("note.txt").writeText("x")
        assertEquals(emptyList(), extensions.entries)
    }

    @Test
    fun `a Kotlin object extension loads and uses SAM types`() {
        jar("ktobj", "fixture/ext/kotlinobj")
        assertEquals(1, extensions.load())
        val entry = assertNotNull(extensions.find("ktobj"))
        assertEquals(State.Registered, entry.state)
        assertEquals(setOf("ktobj:wave", "ktobj:ok", "ktobj:items"), registry.externalNames)
        assertTrue("ktobj registered" in Seen.log)
        extensions.unload()
        assertTrue("ktobj unregistered" in Seen.log)
        assertEquals(emptySet(), registry.externalNames)
    }

    @Test
    fun `an object whose initializer throws an error is a failed entry`() {
        jar("ktfail", "fixture/ext/kotlinfail")
        assertEquals(0, extensions.load())
        val entry = extensions.entries.single()
        assertTrue(entry.state is State.Failed, "the error is contained, not thrown out of load()")
        assertTrue("could not be created" in (entry.state as State.Failed).reason)
    }

    @Test
    fun `an extension's menus are registered in its namespace and go with it`() {
        jar("menusext", "fixture/ext/menusext")
        namespaces = { _, namespace -> "path/to/$namespace" }
        assertEquals(1, extensions.load())
        assertTrue("folder -> path/to/menusext" in Seen.log && "file -> path/to/menusext" in Seen.log, "the registrations return the namespace in effect: ${Seen.log}")
        val registered = registry.menuRegistrations.all
        assertEquals(2, registered.size)
        assertEquals(setOf("menusext"), registered.map { it.requested }.toSet())
        assertEquals(setOf(true, false), registered.map { it.isFolder }.toSet())
        assertTrue(registered.all { it.path.startsWith(folder.resolve("menusext")) }, "the files are in the extension's own folder")
        extensions.unload()
        assertEquals(emptyList(), registry.menuRegistrations.all)
    }

    @Test
    fun `without answer from the menus the namespace is the identifier`() {
        jar("menusext", "fixture/ext/menusext")
        assertEquals(1, extensions.load())
        assertTrue("folder -> menusext" in Seen.log && "file -> menusext" in Seen.log, "${Seen.log}")
    }

    private fun fakePlugin(name: String, dataFolder: File = folder.resolve("plugin-$name").toFile()): Plugin {
        val log = Logger.getLogger("FakePlugin-$name").apply { useParentHandlers = false }
        return Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { proxy, method, args ->
            when (method.name) {
                "getName" -> name
                "getDataFolder" -> dataFolder
                "getLogger" -> log
                "isEnabled" -> true
                "equals" -> proxy === args[0]
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "FakePlugin($name)"
                else -> null
            }
        } as Plugin
    }

    @Test
    fun `plugin extensions share lifecycle with jar extensions`() {
        val extPlugin = fakePlugin("DemoPlugin")
        val otherPlugin = fakePlugin("OtherPlugin")
        val reloads = ArrayList<String>()
        var registeredCtx: ExtensionContext? = null
        val listener = object : Listener {}

        class DemoExt(override val version: String = "1.0.0", override val requiredPlugins: List<String> = []) : MenuExtension() {
            override val identifier = "demo"
            override val author = "tests"
            override val description = "Demo plugin extension"
            var unregistered = 0
            override fun register(context: ExtensionContext) {
                registeredCtx = context
                context.registerAction("ping") { Actions.Close }
                context.registerMenuFolder(File(context.dataFolder, "menus"))
                context.registerListener(listener)
            }
            override fun onMenusReload() { reloads += version }
            override fun unregister() { unregistered++ }
        }

        val ext1 = DemoExt("1.0.0")
        assertTrue(extensions.registerPlugin(extPlugin, ext1))
        val entry = assertNotNull(extensions.find("demo"))
        assertEquals(State.Registered, entry.state)
        assertEquals("plugin DemoPlugin", entry.source.label)
        assertEquals("Demo plugin extension", entry.description)
        assertSame(extPlugin, registeredCtx!!.plugin)
        assertEquals(extPlugin.dataFolder, registeredCtx.dataFolder)
        assertTrue("action demo:ping" in extensions.added(entry))
        assertTrue("menu folder demo:" in extensions.added(entry))
        assertEquals(1, host.listening.size)
        assertEquals(listOf(entry.owner), extensions.menuOwnersOf(extPlugin))

        extensions.notifyMenusReloaded()
        assertEquals(listOf("1.0.0"), reloads)

        // Another plugin cannot hijack the same identifier.
        assertFailsWith<IllegalArgumentException> { extensions.registerPlugin(otherPlugin, DemoExt("2.0.0")) }

        // Same plugin re-registering cleanly retires the previous instance without duplicate errors.
        val ext2 = DemoExt("1.1.0")
        assertTrue(extensions.registerPlugin(extPlugin, ext2))
        assertEquals(1, ext1.unregistered)
        assertEquals("1.1.0", extensions.find("demo")?.version)
        assertEquals(setOf("demo:ping"), registry.externalActionNames)

        // `/xmenu extensions reload` (unload(closing=false) + load()) retires and re-registers plugin extensions.
        extensions.unload(closing = false)
        assertEquals(1, ext2.unregistered)
        assertEquals(emptySet(), registry.externalActionNames)
        assertEquals(1, extensions.load())
        assertEquals(State.Registered, extensions.find("demo")?.state)
        assertEquals(setOf("demo:ping"), registry.externalActionNames)

        // Disabling the owning plugin removes its extension cleanly.
        assertTrue(extensions.pluginDisabled(extPlugin))
        assertEquals(2, ext2.unregistered)
        assertEquals(null, extensions.find("demo"))
        assertEquals(emptySet(), registry.externalActionNames)
        assertEquals(emptyList(), host.listening)
    }

    @Test
    fun `plugin extension waits for required plugins and tracks multiple missing dependencies`() {
        val extPlugin = fakePlugin("HostPlugin")
        val ext = object : MenuExtension() {
            override val identifier = "multi"
            override val author = "tests"
            override val version = "1.0"
            override val requiredPlugins = ["DepA", "DepB"]
            override fun register(context: ExtensionContext) {
                context.registerAction("run") { Actions.Close }
            }
        }
        host.enabled["depa"] = Hiding
        host.enabled["depb"] = Hiding
        assertTrue(extensions.registerPlugin(extPlugin, ext))
        assertEquals(State.Registered, extensions.find("multi")?.state)

        // Disabling DepA moves it to Waiting([DepA]); disabling DepB too adds DepB to the waiting list.
        host.enabled.remove("depa")
        assertTrue(extensions.pluginDisabled("DepA"))
        assertEquals(State.Waiting(["DepA"]), extensions.find("multi")?.state)

        host.enabled.remove("depb")
        extensions.pluginDisabled("DepB")
        assertEquals(State.Waiting(["DepA", "DepB"]), extensions.find("multi")?.state)

        // Re-enabling only DepA still leaves it waiting for DepB.
        host.enabled["depa"] = Hiding
        assertFalse(extensions.pluginEnabled("DepA"))
        assertEquals(State.Waiting(["DepB"]), extensions.find("multi")?.state)

        // Re-enabling DepB registers it again.
        host.enabled["depb"] = Hiding
        assertTrue(extensions.pluginEnabled("DepB"))
        assertEquals(State.Registered, extensions.find("multi")?.state)

        // Explicit unregister removes it cleanly.
        assertTrue(extensions.unregisterPlugin(extPlugin, "multi"))
        assertFalse(extensions.unregisterPlugin(extPlugin, "multi"))
        assertEquals(null, extensions.find("multi"))
    }
}
