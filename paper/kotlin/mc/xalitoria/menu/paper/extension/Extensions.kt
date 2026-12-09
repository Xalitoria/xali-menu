package mc.xalitoria.menu.paper.extension

import mc.xalitoria.menu.paper.api.TypeRegistry
import net.xalitoria.menu.ActionType
import net.xalitoria.menu.ActivatorSource
import net.xalitoria.menu.ActivatorType
import net.xalitoria.menu.CatalogType
import net.xalitoria.menu.Completer
import net.xalitoria.menu.ConditionType
import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.ItemPropertyType
import net.xalitoria.menu.ItemSource
import net.xalitoria.menu.MenuExtension
import net.xalitoria.menu.XaliMenuApi
import org.bukkit.entity.Player
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.io.File
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * Manages both jar extensions in `plugins/XaliMenu/extensions` and plugin-registered [MenuExtension]s hooked via
 * [XaliMenuApi.registerExtension]. Each extension waits for the plugins it needs, registers what it offers in the
 * [TypeRegistry] under an owner of its own, and takes it all away again when it goes.
 *
 * The server is behind [Host], so that the rules run without one.
 */
class Extensions(
    private val host: Host,
    private val registry: TypeRegistry,
    /** The namespace in effect for an owner's menus that asked for one: the menus know it, which this does not. */
    private val namespaceOf: (Any, String) -> String? = { _, _ -> null },
    /** Resolves an owner's menu file name to its active menu id, or null while not loaded. */
    private val menuIdOf: (Any, String) -> String? = { _, _ -> null },
    /** The running [XaliMenuApi] instance exposed via [ExtensionContext.api]. */
    private val apiProvider: () -> XaliMenuApi = { XaliMenuApi.get() },
) {
    /** What the extensions need from the server. */
    interface Host {
        /** XaliMenu, which owns the tasks and listeners of jar extensions. */
        val plugin: Plugin

        /** Where the jars are, and the folders of the jar extensions' own files. */
        val folder: Path

        val logger: Logger

        /** The loader that has XaliMenu's classes, its libraries and Bukkit. */
        val parent: ClassLoader

        /** The plugins that are enabled other than XaliMenu, by lower case name, with their class loaders. */
        fun enabledPlugins(): Map<String, ClassLoader>

        fun listen(listener: Listener)

        /** Registers [listener] under [owner]; defaults to [listen] for test hosts. */
        fun listen(owner: Plugin, listener: Listener) = listen(listener)

        fun unlisten(listener: Listener)

        /** Tells the menus that [player] did what the activator [name] stands for. */
        fun fire(name: String, player: Player, values: Map<String, String>): Boolean

        /** Closes [loader] once nothing is likely to be using its classes: later on a running server, now when it is stopping. */
        fun release(loader: AutoCloseable)

        /** Immediately closes any loaders still awaiting deferred release (called during plugin disable). */
        fun closePending() {}
    }

    /** Where an extension came from: a jar in `extensions/` or a Bukkit/Paper plugin via [XaliMenuApi.registerExtension]. */
    sealed interface Source {
        val label: String

        data class Jar(val file: Path) : Source {
            override val label: String get() = file.fileName.toString()
        }

        data class PluginSource(val plugin: Plugin) : Source {
            override val label: String get() = "plugin ${plugin.name}"
        }
    }

    /** Where an extension is. */
    sealed interface State {
        /** Loaded and registered with XaliMenu. */
        data object Registered : State

        /** Not registered yet because the plugins [plugins] are not enabled. */
        data class Waiting(val plugins: List<String>) : State

        /** [MenuExtension.canRegister] said no. */
        data object Skipped : State

        /** Failed to load or register with [reason]. */
        data class Failed(val reason: String) : State
    }

    /** One extension from a jar or plugin. [extension] is null when a jar class could not be created, which [state] then says. */
    class Entry internal constructor(
        val source: Source,
        val extension: MenuExtension?,
        val identifier: String,
        internal val loader: ExtensionClassLoader?,
        internal val ownerPlugin: Plugin? = null,
    ) {
        /** The jar file for a jar extension, or null for a plugin-registered extension. */
        val file: Path? get() = (source as? Source.Jar)?.file

        @Volatile
        var state: State = State.Waiting(emptyList())
            internal set

        /** The extension's version, or `?` when it cannot say. */
        val version: String get() = safe { extension?.version }

        /** The extension's author, or `?` when it cannot say. */
        val author: String get() = safe { extension?.author }

        /** Optional summary of what the extension provides. */
        val description: String get() = safe { extension?.description }.takeUnless { it == "?" }.orEmpty()

        /** What the extension's registrations are kept under. */
        internal val owner = Any()
        internal val listeners = ArrayList<Listener>()
    }

    private val lock = Any()

    @Volatile
    private var loaded = false

    @Volatile
    private var jarEntries: List<Entry> = emptyList()

    @Volatile
    private var pluginEntries: List<Entry> = emptyList()

    @Volatile
    private var broken: Map<String, String> = emptyMap()

    /** Whether [load] has run since the last [unload]. */
    val isLoaded: Boolean get() = loaded

    /** All extensions (jar extensions first in file order, followed by plugin-registered extensions). */
    val entries: List<Entry> get() = jarEntries + pluginEntries

    /** The jars that could not be used (`file.jar` to why), because they could not be opened or hold no extension. */
    val problems: Map<String, String> get() = broken

    fun find(identifier: String): Entry? = entries.firstOrNull { it.identifier == identifier }

    /** What [entry] added, as `kind name`. */
    fun added(entry: Entry): List<String> = registry.addedBy(entry.owner)

    /** Internal owner tokens of all plugin-registered extensions owned by [owner], for menu ID resolution. */
    fun menuOwnersOf(owner: Plugin): List<Any> = pluginEntries.filter { it.ownerPlugin === owner }.map { it.owner }

    /** Loads the jar extensions if they have not been loaded yet, returning how many extensions are registered. */
    fun ensureLoaded(): Int = synchronized(lock) {
        if (loaded) entries.count { it.state == State.Registered } else load()
    }

    /**
     * Registers a plugin-owned [MenuExtension]. Re-registering the same identifier for the same [owner] cleanly retires
     * the previous entry first. Throws [IllegalArgumentException] if the identifier is invalid or already claimed by a
     * jar extension or another plugin.
     *
     * @return whether the extension is now [State.Registered]
     */
    fun registerPlugin(owner: Plugin, extension: MenuExtension): Boolean = synchronized(lock) {
        val id = extension.identifier
        require(IDENTIFIER.matches(id)) { "'$id' is not an extension identifier; use lower case letters, digits and _ - ." }
        val existingJar = jarEntries.firstOrNull { it.identifier == id && it.state !is State.Failed }
        require(existingJar == null) { "Extension identifier '$id' is already used by jar ${existingJar?.source?.label}" }
        val existingPlugin = pluginEntries.firstOrNull { it.identifier == id }
        if (existingPlugin != null) {
            require(existingPlugin.ownerPlugin === owner) {
                "Extension identifier '$id' is already registered by plugin ${existingPlugin.ownerPlugin?.name}"
            }
            if (existingPlugin.state == State.Registered) retire(existingPlugin) else registry.removeAll(existingPlugin.owner)
            pluginEntries = pluginEntries.filter { it !== existingPlugin }
        }
        val entry = Entry(Source.PluginSource(owner), extension, id, loader = null, ownerPlugin = owner)
        pluginEntries = pluginEntries + entry
        attempt(entry)
        entry.state == State.Registered
    }

    /**
     * Retires and removes the plugin-owned extension [identifier] owned by [owner].
     * @return whether a matching extension was removed
     */
    fun unregisterPlugin(owner: Plugin, identifier: String): Boolean = synchronized(lock) {
        val existing = pluginEntries.firstOrNull { it.ownerPlugin === owner && it.identifier == identifier } ?: return false
        if (existing.state == State.Registered) retire(existing) else registry.removeAll(existing.owner)
        pluginEntries = pluginEntries.filter { it !== existing }
        true
    }

    /**
     * Retires and removes every plugin-owned extension registered by [owner].
     * @return whether any was removed
     */
    fun unregisterByOwner(owner: Plugin): Boolean = synchronized(lock) {
        val owned = pluginEntries.filter { it.ownerPlugin === owner }
        if (owned.isEmpty()) return false
        for (entry in owned.asReversed()) {
            if (entry.state == State.Registered) retire(entry) else registry.removeAll(entry.owner)
        }
        pluginEntries = pluginEntries.filter { it.ownerPlugin !== owner }
        true
    }

    /** Notifies all currently registered extensions that menus have finished reloading. */
    fun notifyMenusReloaded() {
        for (entry in entries) {
            if (entry.state != State.Registered) continue
            try {
                entry.extension?.onMenusReload()
            } catch (e: Exception) {
                host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw in onMenusReload(): ${e.message ?: e::class.java.simpleName}")
            } catch (e: LinkageError) {
                host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw in onMenusReload(): ${linkage(e)}")
            }
        }
    }

    /**
     * Reads the jars of the folder and registers what can be registered now (including any plugin-registered extensions
     * retired by [unload]). The folder is made when it is not there. Call [unload] first when jar extensions are loaded.
     * @return how many extensions (jar + plugin) are registered
     */
    fun load(): Int = synchronized(lock) {
        check(!loaded && jarEntries.isEmpty() && broken.isEmpty()) { "The extensions are loaded; unload them first" }
        loaded = true
        val scanned = ArrayList<Entry>()
        val problems = LinkedHashMap<String, String>()
        if (!host.folder.isDirectory()) {
            runCatching { Files.createDirectories(host.folder) }
        } else {
            val jars = Files.list(host.folder).use { stream -> stream.filter { it.extension == "jar" && !it.isDirectory() }.sorted().toList() }
            for (jar in jars) {
                val loader = ExtensionClassLoader(jar, host.parent) { host.enabledPlugins().values }
                val read = try {
                    read(jar, loader)
                } catch (e: Exception) {
                    problems[jar.name] = e.message ?: e::class.java.simpleName
                    emptyList()
                }
                if (read.isEmpty()) {
                    loader.close()
                    if (jar.name !in problems) problems[jar.name] = "it holds no class that extends MenuExtension"
                    continue
                }
                scanned += read.map { it.build(jar, loader) }
            }
        }
        val taken = pluginEntries.mapTo(HashSet()) { it.identifier }
        for (entry in scanned) {
            if (!taken.add(entry.identifier) && entry.state !is State.Failed) {
                entry.state = State.Failed("the identifier '${entry.identifier}' is also used by another extension")
            }
        }
        broken = problems
        jarEntries = scanned
        scanned.forEach(::attempt)
        for (entry in pluginEntries) {
            if (entry.state != State.Registered) attempt(entry)
        }
        entries.count { it.state == State.Registered }
    }

    /**
     * Unregisters every extension and lets go of the jars. Plugin-registered extensions are retired so they can be
     * re-attempted on the next [load] (e.g. `/xmenu extensions reload`), or cleared completely when [closing] is true
     * (plugin disable), which also closes any deferred jar classloaders immediately.
     */
    fun unload(closing: Boolean = false) = synchronized(lock) {
        for (entry in jarEntries.asReversed()) {
            if (entry.state == State.Registered) retire(entry)
            else registry.removeAll(entry.owner)
        }
        for (entry in pluginEntries.asReversed()) {
            if (entry.state == State.Registered) retire(entry)
            else registry.removeAll(entry.owner)
            entry.state = State.Waiting(emptyList())
        }
        val loaders = jarEntries.mapNotNull { it.loader }.distinct()
        loaded = false
        jarEntries = emptyList()
        broken = emptyMap()
        if (closing) pluginEntries = emptyList()
        loaders.forEach(host::release)
        if (closing) host.closePending()
    }

    /** Registers the extensions that were waiting for [plugin], which has just been enabled. @return whether any was registered */
    fun pluginEnabled(plugin: String): Boolean = synchronized(lock) {
        var changed = false
        for (entry in entries) {
            val waiting = entry.state as? State.Waiting ?: continue
            if (waiting.plugins.none { it.equals(plugin, ignoreCase = true) }) continue
            attempt(entry)
            changed = changed or (entry.state == State.Registered)
        }
        changed
    }

    /**
     * Handles [plugin] being disabled: removes any plugin extensions owned by [plugin] and retires any other extensions
     * whose `requiredPlugins` include [plugin]. @return whether any extension changed state or was removed
     */
    fun pluginDisabled(plugin: Plugin): Boolean = synchronized(lock) {
        val removedOwned = unregisterByOwner(plugin)
        val retiredDependents = pluginDisabled(plugin.name)
        removedOwned || retiredDependents
    }

    /** Takes away what the extensions that need [plugin] added, which is being disabled. They wait for it again. @return whether any was taken away */
    fun pluginDisabled(plugin: String): Boolean = synchronized(lock) {
        var changed = false
        for (entry in entries) {
            if (!requires(entry, plugin)) continue
            when (val current = entry.state) {
                State.Registered -> {
                    retire(entry)
                    entry.state = State.Waiting(listOf(plugin))
                    changed = true
                }
                is State.Waiting -> {
                    if (current.plugins.none { it.equals(plugin, ignoreCase = true) }) {
                        entry.state = State.Waiting(current.plugins + plugin)
                    }
                }
                else -> Unit
            }
        }
        changed
    }

    private fun requires(entry: Entry, plugin: String): Boolean = try {
        entry.extension?.requiredPlugins.orEmpty().any { it.equals(plugin, ignoreCase = true) }
    } catch (_: Exception) {
        false
    } catch (_: LinkageError) {
        false
    }

    /** What the jar holds that [MenuExtension] is the parent of: those named in `META-INF/services`, or else every class that is one. */
    private fun read(jar: Path, loader: ExtensionClassLoader): List<Candidate> {
        var listed = true
        val names = JarFile(jar.toFile()).use { file ->
            file.getJarEntry(SERVICES)?.let { entry ->
                file.getInputStream(entry).bufferedReader().readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            } ?: run {
                listed = false
                file.entries().asSequence()
                    .map { it.name }
                    .filter { it.endsWith(".class") && '$' !in it && !it.startsWith("META-INF/") && it != "module-info.class" }
                    .map { it.removeSuffix(".class").replace('/', '.') }
                    .toList()
            }
        }
        val candidates = ArrayList<Candidate>()
        for (name in names) {
            val type = try {
                Class.forName(name, false, loader)
            } catch (e: LinkageError) {
                // A class of a shaded library or of a hook that needs a plugin that is not here is not an extension.
                host.logger.fine("Extension jar ${jar.name}: $name could not be loaded: $e")
                continue
            } catch (e: ClassNotFoundException) {
                if (listed) throw IllegalArgumentException("META-INF/services names $name, which is not in the jar")
                continue
            }
            if (!MenuExtension::class.java.isAssignableFrom(type) || type.isInterface || Modifier.isAbstract(type.modifiers)) continue
            candidates += Candidate(type.asSubclass(MenuExtension::class.java))
        }
        return candidates
    }

    private inner class Candidate(private val type: Class<out MenuExtension>) {
        /** The entry for the instance; one that cannot be made is an entry that failed, so it is listed. */
        fun build(jar: Path, loader: ExtensionClassLoader): Entry {
            val instance = try {
                instantiate(type)
            } catch (e: Exception) {
                return failed(jar, loader, "${type.name} could not be created: ${cause(e)}")
            } catch (e: LinkageError) {
                return failed(jar, loader, "${type.name} could not be created: ${linkage(e)}")
            } catch (e: Error) {
                // An `object` whose initializer calls TODO() or throws an Error: only a broken VM is fatal.
                if (e is VirtualMachineError) throw e
                return failed(jar, loader, "${type.name} could not be created: ${e.javaClass.simpleName}: ${e.message}")
            }
            val identifier = try {
                instance.identifier
            } catch (e: Exception) {
                return failed(jar, loader, "${type.name} has no identifier: ${cause(e)}")
            } catch (e: LinkageError) {
                return failed(jar, loader, "${type.name} has no identifier: ${linkage(e)}")
            } catch (e: Error) {
                if (e is VirtualMachineError) throw e
                return failed(jar, loader, "${type.name} has no identifier: ${e.javaClass.simpleName}: ${e.message}")
            }
            val entry = Entry(Source.Jar(jar), instance, identifier, loader)
            if (!IDENTIFIER.matches(identifier)) entry.state = State.Failed("'$identifier' is not an identifier; use lower case letters, digits and _ - .")
            return entry
        }

        private fun failed(jar: Path, loader: ExtensionClassLoader, reason: String): Entry =
            Entry(Source.Jar(jar), null, type.name, loader).also { it.state = State.Failed(reason) }

        /** Uses Kotlin's `INSTANCE` field for `object` extensions, or else the public no-arg constructor. */
        private fun instantiate(type: Class<out MenuExtension>): MenuExtension {
            val field = runCatching { type.getDeclaredField("INSTANCE") }.getOrNull()
            if (field != null && Modifier.isPublic(field.modifiers) && Modifier.isStatic(field.modifiers) && type.isAssignableFrom(field.type)) {
                (field.get(null) as? MenuExtension)?.let { return it }
            }
            return type.getDeclaredConstructor().newInstance()
        }
    }

    /** Moves [entry] to the state its requirements allow, registering it when they are met. */
    private fun attempt(entry: Entry) {
        if (entry.state is State.Failed) return
        val extension = entry.extension ?: return
        var began = false
        try {
            val enabled = host.enabledPlugins()
            val ownerName = entry.ownerPlugin?.name?.lowercase()
            val missing = extension.requiredPlugins.filter { req ->
                val lower = req.lowercase()
                lower !in enabled && lower != ownerName
            }
            if (missing.isNotEmpty()) {
                entry.state = State.Waiting(missing)
                return
            }
            if (!extension.canRegister()) {
                entry.state = State.Skipped
                return
            }
            began = true
            extension.register(Context(entry))
            entry.state = State.Registered
            val origin = entry.ownerPlugin?.let { " (from plugin ${it.name})" }.orEmpty()
            host.logger.info("Extension ${entry.identifier} ${entry.version} by ${entry.author}$origin registered.")
        } catch (e: Exception) {
            fail(entry, cause(e), e, began)
        } catch (e: LinkageError) {
            fail(entry, linkage(e), e, began)
        }
    }

    /** [began] says whether the extension's `register` was started, in which case it is stopped too. */
    private fun fail(entry: Entry, reason: String, error: Throwable, began: Boolean) {
        if (began) retire(entry) else registry.removeAll(entry.owner)
        entry.state = State.Failed(reason)
        host.logger.log(Level.WARNING, "Extension ${entry.identifier} could not be registered: $reason", error)
    }

    /** Stops [entry], then takes away everything it added. */
    private fun retire(entry: Entry) {
        try {
            entry.extension?.unregister()
        } catch (e: Exception) {
            host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw while it was taken away", e)
        } catch (e: LinkageError) {
            host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw while it was taken away", e)
        }
        registry.removeAll(entry.owner)
        entry.listeners.forEach { runCatching { host.unlisten(it) } }
        entry.listeners.clear()
    }

    private fun cause(e: Exception): String = (e.cause?.takeIf { e is java.lang.reflect.InvocationTargetException } ?: e).let { it.message ?: it::class.java.simpleName }

    private fun linkage(e: LinkageError): String = when (e) {
        is NoClassDefFoundError -> "it uses ${e.message?.replace('/', '.')}, which is not there (is the plugin it is for installed?)"
        else -> e.toString()
    }

    private inner class Context(private val entry: Entry) : ExtensionContext {
        private val id = entry.identifier

        override val api: XaliMenuApi get() = apiProvider()

        override val plugin: Plugin get() = entry.ownerPlugin ?: host.plugin

        override val logger: Logger = Prefixed(entry.ownerPlugin?.logger ?: host.logger, id)

        override val dataFolder: File
            get() {
                entry.ownerPlugin?.let { return it.dataFolder }
                val base = host.folder.normalize()
                val resolved = base.resolve(id).normalize()
                check(resolved.startsWith(base) && resolved != base) { "Extension data folder escapes extensions directory: $id" }
                return resolved.toFile()
            }

        private fun named(name: String): String {
            require(NAME.matches(name)) { "'$name' isn't a name; use lower case letters, digits and _ - . / without the identifier, such as reward" }
            return "$id:$name"
        }

        override fun registerAction(name: String, type: ActionType) = registry.addAction(entry.owner, named(name), type)

        override fun registerCondition(name: String, type: ConditionType) = registry.addCondition(entry.owner, named(name), type)

        override fun registerCatalog(name: String, type: CatalogType) = registerCatalog(name, emptyMap(), emptyMap(), type)

        override fun registerCatalog(name: String, values: Map<String, String>, type: CatalogType) = registerCatalog(name, values, emptyMap(), type)

        override fun registerCatalog(name: String, values: Map<String, String>, settings: Map<String, String>, type: CatalogType) =
            registry.addCatalog(entry.owner, named(name), type, values, settings)

        override fun registerActivator(name: String, type: ActivatorType): ActivatorSource {
            val full = named(name)
            registry.addActivator(entry.owner, full, type)
            return ActivatorSource { player, values -> host.fire(full, player, values) }
        }

        override fun registerItemSource(source: ItemSource) = registry.addSource(entry.owner, source)

        override fun registerItemProperty(name: String, type: ItemPropertyType) = registerItemProperty(name, emptyMap(), type)

        override fun registerItemProperty(name: String, settings: Map<String, String>, type: ItemPropertyType) =
            registry.addItemProperty(entry.owner, named(name), type, settings)

        override fun registerCompleter(name: String, completer: Completer) =
            registry.addCompleter(entry.owner, named(name), completer)

        override fun registerMenuFolder(folder: File): String = registerMenuFolder(id, folder)

        override fun registerMenuFolder(namespace: String, folder: File): String {
            registry.menuRegistrations.addFolder(entry.owner, namespace, folder.toPath())
            return namespaceOf(entry.owner, namespace) ?: namespace.lowercase()
        }

        override fun registerMenuFile(file: File): String = registerMenuFile(id, file)

        override fun registerMenuFile(namespace: String, file: File): String {
            registry.menuRegistrations.addFile(entry.owner, namespace, file.toPath())
            return namespaceOf(entry.owner, namespace) ?: namespace.lowercase()
        }

        override fun menuId(name: String): String? = menuIdOf(entry.owner, name)

        override fun registerListener(listener: Listener) {
            host.listen(plugin, listener)
            entry.listeners += listener
        }
    }

    /** A logger named after the extension, which the server's console shows in front of each line, and that logs through the target logger. */
    private class Prefixed(private val target: Logger, id: String) : Logger(id, null) {
        init {
            level = Level.ALL
        }

        override fun log(record: LogRecord) = target.log(record)
    }

    private companion object {
        private inline fun safe(read: () -> String?): String = try {
            read() ?: "?"
        } catch (_: Exception) {
            "?"
        } catch (_: LinkageError) {
            "?"
        }

        const val SERVICES = "META-INF/services/net.xalitoria.menu.MenuExtension"

        /** What an extension calls itself (no leading/trailing dots or `..` path segments). */
        val IDENTIFIER = Regex("[a-z0-9][a-z0-9_-]*(?:\\.[a-z0-9_-]+)*")

        /** What an extension calls one of its actions, conditions, catalogs and activators, before the identifier is put in front. */
        val NAME = Regex("[a-z0-9_./-]+")
    }
}
