package mc.xalitoria.menu.paper.api

import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.runtime.MenuNames
import net.xalitoria.menu.ActionType
import net.xalitoria.menu.ActivatorSource
import net.xalitoria.menu.ActivatorType
import net.xalitoria.menu.CatalogType
import net.xalitoria.menu.Completer
import net.xalitoria.menu.ConditionType
import net.xalitoria.menu.ItemPropertyType
import net.xalitoria.menu.ItemSource
import net.xalitoria.menu.Variables
import net.xalitoria.menu.XaliMenuApi
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.io.File

/** What other plugins get from [XaliMenuApi.get]. */
class ApiImpl(private val plugin: XaliMenu) : XaliMenuApi {
    override val variables: Variables get() = plugin.variables

    override val menus: Set<String> get() = plugin.menus.names.toSet()

    override fun open(player: Player, menu: String, args: List<String>) = plugin.menus.open(player, menu, args)

    override fun open(player: Player, menu: String) = open(player, menu, emptyList())

    override fun registerMenuFolder(owner: Plugin, folder: File): String = registerMenuFolder(owner, owner.name, folder)

    override fun registerMenuFolder(owner: Plugin, namespace: String, folder: File): String {
        plugin.registry.menuRegistrations.addFolder(owner, namespace, folder.toPath())
        return registered(owner, namespace)
    }

    override fun registerMenuFile(owner: Plugin, file: File): String = registerMenuFile(owner, owner.name, file)

    override fun registerMenuFile(owner: Plugin, namespace: String, file: File): String {
        plugin.registry.menuRegistrations.addFile(owner, namespace, file.toPath())
        return registered(owner, namespace)
    }

    /** The namespace in effect, after reading the menus again when they have been read already: a plugin that registers late must not have to wait for a reload. */
    private fun registered(owner: Plugin, namespace: String): String {
        if (plugin.menus.isLoaded) plugin.menus.load()
        return plugin.menus.sources.namespaceOf(owner, namespace) ?: namespace.lowercase()
    }

    override fun menuId(owner: Plugin, name: String): String? {
        val owners = listOf<Any>(owner) + plugin.extensions.menuOwnersOf(owner)
        for (candidate in owners) {
            menuIdForOwner(candidate, name)?.let { return it }
        }
        return null
    }

    /** Resolves menu file [name] registered under [owner] (a plugin or extension owner token) to its active menu id. */
    internal fun menuIdForOwner(owner: Any, name: String): String? {
        val ids = plugin.menus.names
        val namespaces = plugin.registry.menuRegistrations.all.filter { it.owner === owner }.map { it.requested }.distinct()
        return namespaces.firstNotNullOfOrNull { requested ->
            val namespace = plugin.menus.sources.namespaceOf(owner, requested) ?: return@firstNotNullOfOrNull null
            val directory = name.substringBeforeLast('/', "")
            val wanted = MenuNames.id(listOf(namespace, directory).filter { part -> part.isNotEmpty() }.joinToString("/"), name.substringAfterLast('/'))
            ids.firstOrNull { it.equals(wanted, ignoreCase = true) }
        }
    }

    override fun registerAction(owner: Plugin, name: String, type: ActionType) = plugin.registry.addAction(owner, name, type)

    override fun registerCondition(owner: Plugin, name: String, type: ConditionType) = plugin.registry.addCondition(owner, name, type)

    override fun registerCatalog(owner: Plugin, name: String, type: CatalogType) = registerCatalog(owner, name, emptyMap(), type)

    override fun registerCatalog(owner: Plugin, name: String, values: Map<String, String>, type: CatalogType) =
        plugin.registry.addCatalog(owner, name, type, values)

    override fun registerCatalog(owner: Plugin, name: String, values: Map<String, String>, settings: Map<String, String>, type: CatalogType) =
        plugin.registry.addCatalog(owner, name, type, values, settings)

    override fun registerActivator(owner: Plugin, name: String, type: ActivatorType): ActivatorSource {
        plugin.registry.addActivator(owner, name, type)
        return ActivatorSource { player, values -> plugin.activators.onAdded(name, player, values) }
    }

    override fun registerItemSource(owner: Plugin, source: ItemSource) = plugin.registry.addSource(owner, source)

    override fun registerItemProperty(owner: Plugin, name: String, type: ItemPropertyType) = registerItemProperty(owner, name, emptyMap(), type)

    override fun registerItemProperty(owner: Plugin, name: String, settings: Map<String, String>, type: ItemPropertyType) =
        plugin.registry.addItemProperty(owner, name, type, settings)

    override fun registerCompleter(owner: Plugin, name: String, completer: Completer) =
        plugin.registry.addCompleter(owner, name, completer)

    override fun registerExtension(owner: Plugin, extension: net.xalitoria.menu.MenuExtension): Boolean {
        val registered = plugin.extensions.registerPlugin(owner, extension)
        if (registered && plugin.menus.isLoaded) plugin.menus.load()
        return registered
    }

    override fun unregisterExtension(owner: Plugin, identifier: String): Boolean {
        val removed = plugin.extensions.unregisterPlugin(owner, identifier)
        if (removed && plugin.menus.isLoaded) plugin.menus.load()
        return removed
    }

    override fun unregisterAll(owner: Plugin): Boolean {
        val direct = plugin.registry.removeAll(owner)
        val ext = plugin.extensions.unregisterByOwner(owner)
        if ((direct || ext) && plugin.menus.isLoaded) plugin.menus.load()
        return direct || ext
    }

    override fun reloadMenus() {
        if (plugin.menus.isLoaded) plugin.menus.load()
    }
}
