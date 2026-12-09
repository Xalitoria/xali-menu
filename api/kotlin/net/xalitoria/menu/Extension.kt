package net.xalitoria.menu

import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.io.File
import java.util.logging.Logger

/**
 * A reusable extension that adds actions, conditions, catalogs, activators, item sources, item properties, completers,
 * and menus to XaliMenu under a shared `<identifier>:*` namespace and managed lifecycle.
 *
 * An extension can be provided in two ways:
 * 1. **Extension jar**: dropped into `plugins/XaliMenu/extensions` for a plugin that knows nothing about XaliMenu (the
 *    way a PlaceholderAPI expansion adds placeholders). XaliMenu finds the class, creates it, and calls [register] once
 *    every plugin has enabled and the plugins in [requiredPlugins] are among them. Subclass this class (or declare a
 *    Kotlin `object`) with a public no-arg constructor and keep classes of required plugins out of its fields,
 *    signatures, and constructor—place plugin-specific logic in separate classes loaded only when [register] runs.
 *    Compile against XaliMenu's API and third-party plugins as `compileOnly`, without shading either or the Kotlin
 *    runtime.
 * 2. **Plugin extension**: registered programmatically by a Bukkit/Paper plugin via
 *    [XaliMenuApi.registerExtension]. The extension participates in the same lifecycle as jar extensions (listing in
 *    `/xmenu extensions`, [requiredPlugins] waiting/retiring, `/xmenu extensions reload`, and automatic cleanup when the
 *    owning plugin disables), while its [ExtensionContext.plugin] and [ExtensionContext.dataFolder] point to the owning
 *    plugin itself.
 *
 * What an extension adds is named `identifier:name`, so two extensions cannot meet, and it goes when the extension does.
 * A jar may hold several extensions. The same rules as for addons hold for what is registered (the actions run on the
 * player's region thread; conditions, catalogs and item properties must be cheap); see [Action], [Condition], [Catalog]
 * and [ItemProperty]. Values read from [Settings] are raw text from the menu file: placeholders and `{name}` values
 * (from menu `args` or a paged catalog) are not filled in for you, so call [MenuContext.parse] on any setting that may
 * contain them when your action, condition or item property runs.
 */
abstract class MenuExtension {
    /**
     * What comes before the colon in every name the extension adds, and the name of its data folder (for jar extensions):
     * lower case letters, digits and `_ - .`, such as `towny`. It must be the same on every start and differ from every
     * other extension's.
     */
    abstract val identifier: String

    /** Who wrote the extension; shown by `/xmenu extensions`. */
    abstract val author: String

    /** The version of the extension; shown by `/xmenu extensions`. */
    abstract val version: String

    /** Optional short summary of what the extension provides; shown by `/xmenu extensions info`. */
    open val description: String get() = ""

    /**
     * The plugins that must be enabled for [register] to run, by name. The extension waits for them, is taken away when one of
     * them is disabled, and is registered again when it is enabled. The default is none.
     */
    open val requiredPlugins: List<String> get() = emptyList()

    /**
     * Whether the extension can register now, for a reason [requiredPlugins] cannot say (a setting, a version of the other
     * plugin). It is asked after the required plugins are found. When it returns false the extension is listed as skipped and
     * asked again on `/xmenu extensions reload`. The default is true.
     */
    open fun canRegister(): Boolean = true

    /**
     * Adds what the extension offers through [context]. It is called on the global thread when the menus are about to be read
     * (or immediately when registered programmatically via [XaliMenuApi.registerExtension]). If it throws, whatever it had
     * added is taken away and the extension is listed as failed with the message.
     */
    abstract fun register(context: ExtensionContext)

    /**
     * Called after XaliMenu reloads its menus while this extension is registered, so extensions that cache resolved menu IDs
     * or synchronize menu state can react. The default does nothing.
     */
    open fun onMenusReload() {}

    /**
     * Called when the extension is taken away, before what [register] added goes, so that it can stop what it started on its own
     * (a task, a connection). What was added through the [ExtensionContext] does not need to be undone here. The default does
     * nothing.
     */
    open fun unregister() {}
}

/**
 * What a [MenuExtension] registers with, given to [MenuExtension.register]. Everything added here is named
 * `<identifier>:<name>`, with the extension's own identifier in front of the name that is passed, and goes when the extension
 * does. Names are lower case letters, digits and `_ - . /`.
 *
 * Use this and not [XaliMenuApi] for what is added. Use [api] (or `XaliMenuApi.get()`) for opening menus and reaching variables.
 */
interface ExtensionContext {
    /** The running XaliMenu API, for opening menus, querying loaded menus, and reading variables. */
    val api: XaliMenuApi

    /**
     * The plugin that owns the extension's tasks and listeners: XaliMenu for a jar extension, or the registering plugin
     * for an extension registered via [XaliMenuApi.registerExtension]. Use it where Bukkit asks for a plugin, such as schedulers.
     */
    val plugin: Plugin

    /** A logger whose lines are marked with the extension's identifier. */
    val logger: Logger

    /**
     * The extension's data folder: `plugins/XaliMenu/extensions/<identifier>` for a jar extension, or the registering
     * plugin's data folder for a plugin extension. The folder is not created until it is needed.
     */
    val dataFolder: File

    /** Adds the action `<identifier>:<name>`, built from the keys next to `type`, as [XaliMenuApi.registerAction] does. */
    fun registerAction(name: String, type: ActionType)

    /** Adds the condition `<identifier>:<name>`, as [XaliMenuApi.registerCondition] does. */
    fun registerCondition(name: String, type: ConditionType)

    /** Adds the catalog `<identifier>:<name>`, as [XaliMenuApi.registerCatalog] does. */
    fun registerCatalog(name: String, type: CatalogType)

    /** Adds the catalog `<identifier>:<name>` and says what its elements hold, as [XaliMenuApi.registerCatalog] does. */
    fun registerCatalog(name: String, values: Map<String, String>, type: CatalogType)

    /** Adds the catalog `<identifier>:<name>` and says what its elements and settings are, as [XaliMenuApi.registerCatalog] does. */
    fun registerCatalog(name: String, values: Map<String, String>, settings: Map<String, String>, type: CatalogType)

    /**
     * Adds the activator `<identifier>:<name>`, as [XaliMenuApi.registerActivator] does. Call the returned source from a listener
     * of the extension (see [registerListener]) when the player has done what the activator stands for.
     */
    fun registerActivator(name: String, type: ActivatorType): ActivatorSource

    /** Adds an item source. Its [ItemSource.prefix] is its own (`mmoitems`), not prefixed with the identifier, and cannot be one that is taken. */
    fun registerItemSource(source: ItemSource)

    /** Adds the item property `<identifier>:<name>`, as [XaliMenuApi.registerItemProperty] does. */
    fun registerItemProperty(name: String, type: ItemPropertyType)

    /** Adds the item property `<identifier>:<name>` and says what its settings are, as [XaliMenuApi.registerItemProperty] does. */
    fun registerItemProperty(name: String, settings: Map<String, String>, type: ItemPropertyType)

    /** Adds the tab-completion provider `@<identifier>:<name>` for menu commands' `complete` map, as [XaliMenuApi.registerCompleter] does. */
    fun registerCompleter(name: String, completer: Completer)

    /**
     * Has XaliMenu read every `.conf` file in [folder] (and the folders below it) as a menu of the extension, so an extension
     * keeps its menus in its own folder (see [dataFolder]). They are `<identifier>:<name>`, as [XaliMenuApi.registerMenuFolder]
     * describes. Returns the namespace in effect.
     */
    fun registerMenuFolder(folder: File): String

    /** The same as [registerMenuFolder], under [namespace]: lower case letters, digits and `_ - .`. */
    fun registerMenuFolder(namespace: String, folder: File): String

    /** Has XaliMenu read the menu file [file] as a menu of the extension, as [registerMenuFolder] does. Returns the namespace in effect. */
    fun registerMenuFile(file: File): String

    /** The same as [registerMenuFile], under [namespace]. */
    fun registerMenuFile(namespace: String, file: File): String

    /**
     * The active id of menu [name] registered by this extension (for example `"history"` or `"sub/detail"`), to pass to
     * [XaliMenuApi.open], or null while it is not loaded. Handles namespace fallback automatically when two places share
     * the same requested namespace.
     */
    fun menuId(name: String): String?

    /**
     * Registers [listener] for the extension. It is registered with [plugin] and unregistered when the extension goes. Event
     * classes of the required plugins are found as the extension's other classes are.
     */
    fun registerListener(listener: Listener)
}
