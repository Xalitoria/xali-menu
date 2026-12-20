package mc.xalitoria.menu.paper.editor

import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigObject
import com.typesafe.config.ConfigRenderOptions
import com.xalitoria.util.paper.runTask
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.format.HoconWriter
import mc.xalitoria.menu.paper.format.MenuFormat
import mc.xalitoria.menu.paper.runtime.LoadedMenu
import mc.xalitoria.menu.paper.runtime.MenuManager
import mc.xalitoria.menu.paper.runtime.MenuNames
import mc.xalitoria.menu.paper.runtime.MenuSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists

/**
 * The menu files as the editor sees them: JSON in, JSON out. The editor edits the keys exactly as they are written in the
 * file, so a menu is read and written as plain config here and not through the model; that keeps what the model does not know
 * (an addon's keys) from being lost. What is saved is still read through the model first, so a menu that would not load is
 * refused before it replaces the file.
 */
internal class EditorMenus(private val plugin: XaliMenu) {
    private val folder: Path get() = plugin.dataPath.resolve("menus")

    private fun sources(): List<MenuSource> = plugin.menus.sources.all()

    /** The source of the menu that [name] names: its id, or a bare name that only one namespace has. */
    private fun find(name: String): MenuSource? {
        val all = sources()
        return MenuNames.resolve(all.map { it.id }, name)?.let { id -> all.first { it.id == id } }
    }

    /** The menu whose id is [name] (in any case), with no bare name taken for one: what is written is never found by a guess. */
    private fun findExact(name: String): MenuSource? = sources().firstOrNull { it.id.equals(name, ignoreCase = true) }

    /** The id of the menu [name] names, which the editor shows and asks for by: a namespace before the name, or the folder's path when the namespace is wanted twice. */
    fun resolve(name: String): String? = find(name)?.id

    /** The ids of every menu: the ones in `menus/` (and its folders) and the ones plugins keep. */
    fun names(): List<String> = sources().map { it.id }.sorted()

    private val saveLock = Any()

    /** Outcome of reading a menu file for the editor. */
    sealed interface ReadResult {
        data class Ok(val menu: ConfigObject) : ReadResult
        data object NotFound : ReadResult
        data class Failed(val reason: String) : ReadResult
    }

    /** The menu [name] as it is in its file, or null if there is no such menu or it cannot be parsed. */
    fun read(name: String): ConfigObject? = when (val res = readChecked(name)) {
        is ReadResult.Ok -> res.menu
        else -> null
    }

    /** Reads [name] and distinguishes missing files from HOCON parse errors. */
    fun readChecked(name: String): ReadResult {
        val file = find(name)?.file?.takeIf { it.exists() } ?: return ReadResult.NotFound
        var text: String? = null
        return try {
            text = Files.readString(file)
            ReadResult.Ok(ConfigFactory.parseString(text, MenuFormat.SAFE_PARSE).resolve(MenuFormat.SAFE_RESOLVE).root())
        } catch (e: Exception) {
            ReadResult.Failed(MenuFormat.formatError("Menu '$name'", e, text).summary)
        }
    }

    /** What reading and saving the menu came to. */
    sealed interface Result {
        /** The menu is as the model reads it; [problems] are what the plugin finds in it. [reloaded] is true when it was also reloaded live. */
        data class Ok(val problems: List<String>, val reloaded: Boolean = false) : Result

        /** The menu cannot be read: [reason] is why. Nothing was written. */
        data class Refused(val reason: String) : Result
    }

    /** Reads [menu] as the plugin would, without writing anything. */
    fun check(name: String, menu: ConfigObject): Result {
        if (findExact(name) == null && !valid(name)) return Result.Refused(notAName(name))
        return try {
            val format = MenuFormat(plugin.registry.module, plugin.registry.externalNames, plugin.registry.activatorNames, plugin.registry.propertyNames)
            val read = format.decodeChecked(menu.render(ConfigRenderOptions.concise()))
            Result.Ok(plugin.menus.problemsOf(LoadedMenu(name, read.menu, warnings = read.warnings.map { it.toString() })))
        } catch (e: Exception) {
            Result.Refused(generateSequence<Throwable>(e) { it.cause }.last().message ?: e::class.simpleName.orEmpty())
        }
    }

    /**
     * Checks [menu] and writes it atomically to the file of [name] (keeping the old one as `<name>.conf.bak`), whether the file is in the
     * menus folder or one a plugin registered. The comment at the head of the file stays; other comments are only in the `.bak`.
     * By default ([reload] = false) the file is written without changing the live loaded menus until `/xmenu reload` is run.
     */
    fun save(name: String, menu: ConfigObject, reload: Boolean = false): Result = synchronized(saveLock) {
        val checked = check(name, menu)
        if (checked is Result.Refused) return@synchronized checked
        val existing = findExact(name)
        val target = existing?.file ?: (if (valid(name)) folder.resolve("$name.conf") else null)
            ?: return@synchronized Result.Refused(notAName(name))
        val key = existing?.id ?: name
        Files.createDirectories(target.parent)
        val heading = if (target.exists()) heading(Files.readString(target)) else ""
        if (target.exists()) Files.copy(target, target.resolveSibling("${target.fileName}.bak"), StandardCopyOption.REPLACE_EXISTING)
        // Written beside the file and moved over it, so a crash never leaves half a menu.
        val temporary = Files.createTempFile(target.parent, ".editor-", ".tmp")
        try {
            Files.writeString(temporary, heading + HoconWriter.write(menu))
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
        if (!reload) return@synchronized Result.Ok((checked as Result.Ok).problems, reloaded = false)
        val future = CompletableFuture<MenuManager.Reread>()
        val scheduled = runCatching {
            plugin.runTask {
                try {
                    future.complete(plugin.menus.reload(key))
                } catch (t: Throwable) {
                    future.completeExceptionally(t)
                }
            }
        }.isSuccess
        val loaded = if (scheduled) {
            runCatching { future.get(10L, TimeUnit.SECONDS) }
                .getOrElse { return@synchronized Result.Refused("Timed out reloading menu on global thread") }
        } else {
            plugin.menus.reload(key)
        }
        when (loaded) {
            is MenuManager.Reread.Done -> Result.Ok(loaded.problems, reloaded = true)
            is MenuManager.Reread.Failed -> Result.Refused(loaded.reason)
            MenuManager.Reread.NoFile -> Result.Refused("The file was written but could not be found again")
        }
    }

    private fun valid(name: String) = isValidName(name)

    private fun notAName(name: String) = "'$name' is not a menu and not a name for a new one: a new menu is made in the menus folder, with letters, digits, - and _"

    companion object {
        /** Menu names are file names, so they are kept to what cannot leave the folder. */
        val NAME = Regex("[A-Za-z0-9_-]{1,64}")

        /** Windows reserved device names that cannot safely be created as `<name>.conf`. */
        private val RESERVED_NAMES = setOf(
            "con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9",
        )

        /** Whether [name] is a safe, portable file name for a new menu in the `menus/` folder. */
        fun isValidName(name: String): Boolean = NAME.matches(name) && name.lowercase() !in RESERVED_NAMES

        /** The comment lines at the top of the file [text], up to the first line that is anything else: the editor holds no comments, and a save puts these back. */
        fun heading(text: String): String {
            val lines = text.lineSequence().takeWhile { line -> line.isBlank() || line.trimStart().let { it.startsWith("#") || it.startsWith("//") } }.toList()
            if (lines.all { it.isBlank() }) return ""
            return lines.dropLastWhile { it.isBlank() }.joinToString("\n", postfix = "\n")
        }
    }
}
