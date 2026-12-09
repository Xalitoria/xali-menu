package net.xalitoria.menu

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.io.File

/**
 * The way into XaliMenu for other plugins, found in the services manager. List XaliMenu as a dependency of your plugin
 * so it is enabled first, and register what you add in `onEnable`: menus are read after every plugin has enabled, so
 * what you register is there to parse them. What a plugin registered goes when it is disabled.
 *
 * Everything an addon touches in this package is made of JDK, Bukkit, Adventure and this package's own types, and no
 * Kotlin ones (no function types, `KClass`, serializers or default constructor arguments). A plugin loaded with its own
 * copy of the Kotlin runtime, as every plugin that uses the library loader is, can therefore use it, and so can one
 * written in Java.
 */
interface XaliMenuApi {
    val variables: Variables

    /**
     * The ids of the menus that are loaded. A menu in the root of `plugins/XaliMenu/menus` is its file's name (`shop`); every other
     * menu is `namespace:name`, where the namespace is the folder it is in (`menus/shop/food.conf` is `shop:food`) or the one its
     * plugin registered (`xalicrates:history`). See [registerMenuFolder].
     */
    val menus: Set<String>

    /**
     * Opens [menu] for [player] on the next tick of their region. [menu] is an id from [menus], or a name that only one namespace has
     * (`history`, when `xalicrates:history` is the only menu of that name). Nothing happens if there is no such menu.
     */
    fun open(player: Player, menu: String, args: List<String>)

    /** Opens [menu] for [player] on the next tick of their region with no command arguments. */
    fun open(player: Player, menu: String)

    /**
     * Has XaliMenu read every `.conf` file in [folder], and in the folders below it, as menus of [owner], so a plugin keeps its menus
     * in its own folder and not among the server's. An admin may edit them, in the web editor too, so write a file only when it is
     * missing and replace one only when asked to. The namespace is the plugin's name in
     * lower case, so its menus are `<plugin>:<name>` (and `<plugin>/<folder>:<name>` for those in a folder); the commands in their
     * files work as they do in any other. Returns the namespace in effect.
     *
     * Call it in `onEnable`. The files are read with the other menus, once every plugin has enabled, and again on `/xmenu reload`,
     * so a file the plugin writes before then is read. They go when the plugin is disabled. When another place wants the same
     * namespace (a folder of the menus folder, or another plugin) every one of them is called by the path of its folder instead, such
     * as `XaliCrates/menus:history`, so ask [menuId] for the id rather than writing it down.
     */
    fun registerMenuFolder(owner: Plugin, folder: File): String

    /** The same as [registerMenuFolder], under [namespace]: lower case letters, digits and `_ - .`. */
    fun registerMenuFolder(owner: Plugin, namespace: String, folder: File): String

    /** Has XaliMenu read the one menu file [file] as a menu of [owner], under the plugin's name as [registerMenuFolder] does. Returns the namespace in effect. */
    fun registerMenuFile(owner: Plugin, file: File): String

    /** The same as [registerMenuFile], under [namespace]. */
    fun registerMenuFile(owner: Plugin, namespace: String, file: File): String

    /**
     * The id the menu [name] of [owner] has now, to give to [open], or null while it is not loaded. [name] is the file's name without
     * `.conf`, and `folder/name` for one in a folder; the namespace is the one [owner] registered (its name by default).
     */
    fun menuId(owner: Plugin, name: String): String?

    /**
     * Adds an action type. [name] is what `type` says in menu files; it has the form `plugin:action` in lower case
     * (letters, digits and `_ - .` on each side), with your plugin's name before the colon so it cannot meet another
     * plugin's. [type] builds the action from the keys written next to `type`.
     */
    fun registerAction(owner: Plugin, name: String, type: ActionType)

    /** Adds a condition type, named and built the same way as an action's. */
    fun registerCondition(owner: Plugin, name: String, type: ConditionType)

    /** Adds a catalog type for paged menus, named and built the same way as an action's. Editors cannot tell what its elements hold; see the other overload. */
    fun registerCatalog(owner: Plugin, name: String, type: CatalogType)

    /**
     * Adds a catalog type and says what each of its elements holds: [values] maps the name of each value (`name`, as in `{name}`) to
     * an example of it (`Notch`). The editor offers these names for the item template and draws the template with the examples, so
     * a menu can be built without knowing the catalog. Nothing else reads them.
     */
    fun registerCatalog(owner: Plugin, name: String, values: Map<String, String>, type: CatalogType)

    /**
     * Adds a catalog type, says what its elements hold ([values], as above) and what its settings are: [settings] maps each key that
     * can be written next to `type` in the menu file (`world`) to an example of its value (`world_nether`). The editor shows a field
     * for each instead of a block of JSON. Nothing else reads them, and a key that is not listed can still be written.
     */
    fun registerCatalog(owner: Plugin, name: String, values: Map<String, String>, settings: Map<String, String>, type: CatalogType)

    /**
     * Adds an activator type, named like an action's. [type] builds the activator from the keys written next to `type`; the
     * returned source is how you tell the menus that a player did what it stands for.
     */
    fun registerActivator(owner: Plugin, name: String, type: ActivatorType): ActivatorSource

    /** Registers an [ItemSource] owned by [owner] for resolving custom prefixed item identifiers in menus. */
    fun registerItemSource(owner: Plugin, source: ItemSource)

    /**
     * Adds an item property type. [name] is the key written on an item in menu files; it has the form `plugin:name` in
     * lower case (letters, digits and `_ - .` on each side), with your plugin's name before the colon so it cannot meet
     * another plugin's. [type] builds the property from the keys written under it. Editors cannot tell what settings it
     * takes; see the other overload.
     */
    fun registerItemProperty(owner: Plugin, name: String, type: ItemPropertyType)

    /**
     * Adds an item property type and says what its settings are: [settings] maps each key that can be written inside
     * the property block (`kit`) to an example of its value (`tools`). The editor offers the property in the item form
     * and shows a field for each setting instead of a block of JSON. Nothing else reads them, and a key that is not
     * listed can still be written.
     */
    fun registerItemProperty(owner: Plugin, name: String, settings: Map<String, String>, type: ItemPropertyType)

    /**
     * Adds a tab-completion provider for menu commands' `complete` map, referenced in menu files as `@<name>`. [name]
     * has the form `plugin:name` in lower case (letters, digits and `_ - .` on each side).
     */
    fun registerCompleter(owner: Plugin, name: String, completer: Completer)

    /**
     * Hooks a plugin-owned [MenuExtension] into XaliMenu's managed extension lifecycle.
     *
     * The extension is listed by `/xmenu extensions`, waits for any [MenuExtension.requiredPlugins] before calling
     * [MenuExtension.register], participates in `/xmenu extensions reload`, and is automatically retired when [owner]
     * disables. Re-registering the same [MenuExtension.identifier] for the same [owner] cleanly retires the previous
     * registration first, so plugin-internal reloads never fail with duplicate-name errors.
     *
     * If menus have already loaded (late enable or reload) and registration succeeds, XaliMenu re-reads its menus once
     * after [MenuExtension.register] finishes.
     *
     * @throws IllegalArgumentException if [MenuExtension.identifier] is invalid or already claimed by another extension.
     * @return whether the extension is now registered (`false` if waiting on required plugins, skipped, or failed).
     */
    fun registerExtension(owner: Plugin, extension: MenuExtension): Boolean

    /**
     * Retires and removes the plugin-owned extension with [identifier] registered by [owner].
     * Re-reads menus once if menus were already loaded and the extension was registered.
     *
     * @return whether a matching extension owned by [owner] was found and removed.
     */
    fun unregisterExtension(owner: Plugin, identifier: String): Boolean

    /**
     * Removes everything [owner] registered directly through `XaliMenuApi.register*` and retires every [MenuExtension]
     * registered by [owner]. Re-reads menus once if menus were already loaded and anything was removed.
     *
     * @return whether anything owned by [owner] was removed.
     */
    fun unregisterAll(owner: Plugin): Boolean

    /**
     * Asks XaliMenu to re-read menu files if initial menu loading has already run (for example after a plugin writes or
     * resets its shipped menu files on disk). Does nothing if called during startup before menus have loaded.
     */
    fun reloadMenus()

    companion object {
        /** The API of the XaliMenu plugin that is running. */
        @JvmStatic
        fun get(): XaliMenuApi = Bukkit.getServicesManager().load(XaliMenuApi::class.java)
            ?: error("XaliMenu is not enabled; add it as a dependency of your plugin")
    }
}
