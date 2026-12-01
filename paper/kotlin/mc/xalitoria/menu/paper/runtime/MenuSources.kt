package mc.xalitoria.menu.paper.runtime

import java.io.IOException
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.EnumSet
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.nameWithoutExtension

/**
 * Where one menu file is read from and the name it goes by. A menu in the root of `menus/` has no [namespace] and is called
 * by its [name]; every other menu is called `namespace:name`, which is its [id].
 */
class MenuSource(val id: String, val namespace: String, val name: String, val file: Path, val owner: Any?, val by: String = "") {
    /** Whether the file is in XaliMenu's own folder, so the editor may write it. A file a plugin registered is that plugin's. */
    val editable: Boolean get() = owner == null
}

/** The rules that name menus, apart from any file or plugin. */
internal object MenuNames {
    /** A namespace a plugin asks for: lower case, so that `Shop` and `shop` cannot be two. */
    val NAMESPACE = Regex("[a-z0-9_.-]{1,64}")

    fun id(namespace: String, name: String): String = if (namespace.isEmpty()) name else "$namespace:$name"

    /** One place menus come from that wants [requested] as its namespace, and the path of its folder to use when it cannot have it. */
    data class Claim(val key: Any, val requested: String, val folderPath: String)

    /** The namespace each claim ends up with: the one it asked for, or its folder path when another claim asked for the same. */
    fun assign(claims: List<Claim>): Map<Any, String> {
        val wanted = claims.groupingBy { it.requested.lowercase() }.eachCount()
        return claims.associate { it.key to if (wanted.getValue(it.requested.lowercase()) > 1) it.folderPath else it.requested }
    }

    /**
     * The menu that [text] names among [ids]: the id itself (in any case), or else the one menu whose name is [text] in whatever
     * namespace. A bare name that two namespaces have names nothing, so a menu is never opened by chance.
     */
    fun resolve(ids: Collection<String>, text: String): String? {
        ids.firstOrNull { it == text }?.let { return it }
        ids.firstOrNull { it.equals(text, ignoreCase = true) }?.let { return it }
        if (':' in text) return null
        return ids.filter { it.substringAfterLast(':').equals(text, ignoreCase = true) }.singleOrNull()
    }
}

/** The folders and files that plugins and extensions asked to have read as menus, until their owner goes. */
class MenuRegistrations {
    /** [by] is who registered it, by name, for the messages that say whose a menu is. */
    class Registration(val owner: Any, val requested: String, val path: Path, val isFolder: Boolean, val by: String)

    private val list = CopyOnWriteArrayList<Registration>()

    val all: List<Registration> get() = list

    /** Has [folder] and the folders in it read as menus of [owner] under [namespace]: lower case letters, digits and `_ - .`. */
    fun addFolder(owner: Any, namespace: String, folder: Path, by: String = namespace) = add(Registration(owner, requested(namespace), folder, true, by))

    /** Has the one menu file [file] read as a menu of [owner] under [namespace]. */
    fun addFile(owner: Any, namespace: String, file: Path, by: String = namespace) = add(Registration(owner, requested(namespace), file, false, by))

    private fun add(registration: Registration) {
        list.removeIf { it.owner === registration.owner && it.path == registration.path }
        list += registration
    }

    /** Forgets what [owner] registered; true if there was something. */
    fun removeAll(owner: Any): Boolean = list.removeIf { it.owner === owner }

    private fun requested(namespace: String): String {
        val requested = namespace.lowercase()
        require(MenuNames.NAMESPACE.matches(requested)) { "'$requested' is not a namespace for menus: use letters, digits, . - and _" }
        return requested
    }
}

/**
 * The folders menus are read from: `plugins/XaliMenu/menus` with the folders in it, and what plugins and extensions registered
 * ([MenuRegistrations]). A folder is a namespace, so `menus/shop/food.conf` is `shop:food` and a plugin's menus are
 * `<its namespace>:<name>`. When two places want the same namespace each is called by its folder's path instead (for example
 * `XaliCrates/menus:history`), so that neither takes the other's menus.
 */
class MenuSources(private val folder: () -> Path, private val plugins: () -> Path, private val registered: MenuRegistrations) {
    private val registrations: List<MenuRegistrations.Registration> get() = registered.all

    /** What was wrong with the last listing: a menu two places gave the same name. */
    @Volatile
    var problems: List<String> = emptyList()
        private set

    /** The namespace in effect for [owner]'s menus that asked for [namespace], or null if it registered none. */
    fun namespaceOf(owner: Any, namespace: String): String? {
        val key = namespace.lowercase()
        if (registrations.none { it.owner === owner && it.requested == key }) return null
        return assignments().first[Claimant.Plugin(owner, key)]
    }

    private sealed interface Claimant {
        data class User(val top: String) : Claimant

        data class Plugin(val owner: Any, val requested: String) : Claimant
    }

    private class Found(val claimant: Claimant?, val sub: String, val name: String, val file: Path, val owner: Any?, val by: String = "")

    /** Where [path] is shown when a namespace has to be its folder: relative to the `plugins` folder when it is in it. */
    private fun shown(path: Path): String {
        val base = plugins().toAbsolutePath().normalize()
        val target = path.toAbsolutePath().normalize()
        return (if (target.startsWith(base)) base.relativize(target) else target).toString().replace('\\', '/')
    }

    /**
     * The `.conf` files under [root] with the folder each is in, relative to [root] and written with `/`. A folder that cannot be read
     * (permissions, or gone while walking) is left out and the rest is still read; so are folders that start with `.`.
     */
    private fun walk(root: Path): List<Pair<String, Path>> {
        if (!root.isDirectory()) return emptyList()
        val files = ArrayList<Path>()
        val visitor = object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attributes: BasicFileAttributes): FileVisitResult =
                if (dir != root && dir.fileName.toString().startsWith(".")) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                if (attributes.isRegularFile && file.extension == "conf" && !file.fileName.toString().startsWith(".")) files.add(file)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exception: IOException): FileVisitResult = FileVisitResult.CONTINUE
        }
        try {
            Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption::class.java), MAX_DEPTH, visitor)
        } catch (e: IOException) {
            return emptyList()
        }
        return files
            .map { file -> root.relativize(file) to file }
            .sortedBy { pair -> pair.second.toString() }
            .map { pair -> (pair.first.parent?.joinToString("/") { it.toString() } ?: "") to pair.second }
    }

    private fun gather(): List<Found> {
        val found = ArrayList<Found>()
        val root = folder()
        for ([directory, file] in walk(root)) {
            val top = directory.substringBefore('/')
            found += Found(top.takeIf { it.isNotEmpty() }?.let { Claimant.User(it) }, directory.substringAfter('/', ""), file.nameWithoutExtension, file, null)
        }
        for (registration in registrations) {
            val claimant = Claimant.Plugin(registration.owner, registration.requested)
            if (registration.isFolder) {
                for ([directory, file] in walk(registration.path)) found += Found(claimant, directory, file.nameWithoutExtension, file, registration.owner, registration.by)
            } else if (Files.isRegularFile(registration.path)) {
                found += Found(claimant, "", registration.path.nameWithoutExtension, registration.path, registration.owner, registration.by)
            }
        }
        return found
    }

    /** The namespace in effect for each claimant, and the claims that were made. */
    private fun assignments(found: List<Found> = gather()): Pair<Map<Any, String>, List<Found>> {
        val claims = ArrayList<MenuNames.Claim>()
        val root = folder()
        for (top in found.mapNotNull { (it.claimant as? Claimant.User)?.top }.distinct()) claims += MenuNames.Claim(Claimant.User(top), top, shown(root.resolve(top)))
        for (registration in registrations) {
            val key = Claimant.Plugin(registration.owner, registration.requested.lowercase())
            if (claims.none { it.key == key }) {
                val where = if (registration.isFolder) registration.path else registration.path.parent ?: registration.path
                claims += MenuNames.Claim(key, registration.requested, shown(where))
            }
        }
        return MenuNames.assign(claims) to found
    }

    /** Every menu file there is, with the name it goes by; the first of two with the same name is kept. */
    fun all(): List<MenuSource> {
        val [assigned, found] = assignments()
        val sources = LinkedHashMap<String, MenuSource>()
        val problems = ArrayList<String>()
        for (entry in found) {
            val base = when (val claimant = entry.claimant) {
                null -> ""
                is Claimant.User -> assigned.getValue(claimant)
                is Claimant.Plugin -> assigned.getValue(Claimant.Plugin(claimant.owner, claimant.requested.lowercase()))
            }
            val namespace = listOf(base, entry.sub).filter { it.isNotEmpty() }.joinToString("/")
            val id = MenuNames.id(namespace, entry.name)
            val kept = sources[id.lowercase()]
            if (kept != null) {
                problems += "Menu '$id' of ${shown(entry.file)} is left out: ${shown(kept.file)} has the same name."
                continue
            }
            sources[id.lowercase()] = MenuSource(id, namespace, entry.name, entry.file, entry.owner, entry.by)
        }
        this.problems = problems
        return sources.values.toList()
    }

    companion object {
        /** How deep a folder of menus goes; a symbolic link back up the tree cannot make the walk endless. */
        const val MAX_DEPTH = 8
    }
}
