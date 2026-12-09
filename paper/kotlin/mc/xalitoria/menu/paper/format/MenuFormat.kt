package mc.xalitoria.menu.paper.format

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigIncludeContext
import com.typesafe.config.ConfigIncluder
import com.typesafe.config.ConfigObject
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigResolveOptions
import com.typesafe.config.ConfigSyntax
import com.xalitoria.util.config.ConfigErrors
import com.xalitoria.util.config.ConfigLoadException
import kotlinx.serialization.hocon.Hocon
import kotlinx.serialization.hocon.decodeFromConfig
import kotlinx.serialization.hocon.encodeToConfig
import kotlinx.serialization.modules.SerializersModule
import net.xalitoria.menu.model.Menu
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads and writes menus as HOCON, the format of every file in `menus/`. The actions and conditions in a file are
 * resolved through [module], which holds the built-in ones and whatever other plugins have added.
 */
class MenuFormat(
    private val module: SerializersModule,
    private val externals: Set<String> = emptySet(),
    private val activators: Set<String> = emptySet(),
    private val properties: Set<String> = emptySet(),
) {
    private val hocon = Hocon {
        serializersModule = module
        encodeDefaults = false
        // dynamicAmount is written dynamic-amount, like the keys of the YAML files.
        useConfigNamingConvention = true
    }

    /** A menu read from a file, with what the file has that nothing reads or that looks wrong ([warnings]); the file still loads. */
    class Read(val menu: Menu, val warnings: List<ConfigProblem>)

    /**
     * Reads [text] as a menu, saying what is wrong with it by where it is (`items.a.click.left.actions[0].type: 'clse' is not an action (did you mean
     * 'close'?)`) and not by what the reader tripped on. A file that cannot be read throws [MenuFormatException] with every reason at once.
     */
    fun decodeChecked(text: String): Read {
        val root = try {
            ConfigFactory.parseString(text, SAFE_PARSE).resolve(SAFE_RESOLVE).root()
        } catch (e: ConfigException) {
            val formatted = formatHoconError(null, e, text)
            throw ConfigLoadException(null, formatted.summary, formatted.details, formatted.line, formatted.column, formatted.keyPath, e)
        }
        val checked = ConfigChecker(module, externals, activators, properties).check(root)
        if (checked.errors.isNotEmpty()) throw MenuFormatException(checked.errors, checked.warnings)
        return try {
            Read(hocon.decodeFromConfig(checked.config.toConfig()), checked.warnings)
        } catch (e: Exception) {
            throw ConfigErrors.toException(null, e, text)
        }
    }

    companion object {
        private val HOCON_ORIGIN_PREFIX = Regex("""^(?:String|Reader|.+?):\s*\d+:\s*""")

        /** Formats any menu read, parse, check, or decode error cleanly with line number and source snippet when known. */
        fun formatError(displayName: String?, error: Throwable, source: String? = null): ConfigErrors.Formatted {
            val unwrapped = if (error is ConfigLoadException && error.cause != null) error.cause!! else error
            if (unwrapped is MenuFormatException) {
                val base = unwrapped.message ?: "invalid menu configuration"
                val summary = if (displayName.isNullOrBlank()) base else "$displayName: $base"
                val singleLine = unwrapped.problems.singleOrNull()?.line?.takeIf { it > 0 }
                val excerpt = if (source != null && singleLine != null) ConfigErrors.snippet(source, singleLine) else null
                val details = if (excerpt != null) "$summary\n$excerpt" else summary
                return ConfigErrors.Formatted(summary, details, singleLine)
            }
            if (unwrapped is ConfigException) return formatHoconError(displayName, unwrapped, source)
            return ConfigErrors.format(unwrapped, displayName = displayName, source = source)
        }

        private fun formatHoconError(displayName: String?, error: ConfigException, source: String?): ConfigErrors.Formatted {
            val line = error.origin()?.lineNumber()?.takeIf { it > 0 }
            val raw = error.message?.trim().orEmpty()
            val reason = raw.replace(HOCON_ORIGIN_PREFIX, "").trim().ifEmpty { "malformed HOCON syntax" }
            val summary = buildString {
                if (!displayName.isNullOrBlank()) append(displayName)
                if (line != null) {
                    if (isNotEmpty()) append(' ')
                    append("(line ").append(line).append(')')
                }
                if (isNotEmpty()) append(": ")
                append(reason)
            }
            val excerpt = if (source != null && line != null) ConfigErrors.snippet(source, line) else null
            val details = if (excerpt != null) "$summary\n$excerpt" else summary
            return ConfigErrors.Formatted(summary, details, line)
        }

        private val NO_INCLUDE = object : ConfigIncluder {
            override fun withFallback(fallback: ConfigIncluder?) = this
            override fun include(context: ConfigIncludeContext, what: String): ConfigObject =
                throw ConfigException.Generic("include directives are not allowed in menus")
        }
        internal val SAFE_PARSE: ConfigParseOptions = ConfigParseOptions.defaults().setIncluder(NO_INCLUDE)
        internal val JSON_PARSE: ConfigParseOptions = ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON).setIncluder(NO_INCLUDE)
        internal val SAFE_RESOLVE: ConfigResolveOptions = ConfigResolveOptions.noSystem()
    }

    fun decode(text: String): Menu = decodeChecked(text).menu

    fun read(path: Path): Menu = decode(Files.readString(path))

    fun readChecked(path: Path): Read = decodeChecked(Files.readString(path))

    /** The HOCON for [menu], below the lines of [header] written as comments. */
    fun encode(menu: Menu, header: List<String> = []): String {
        val body = HoconWriter.write(hocon.encodeToConfig(menu).root())
        return header.joinToString("") { if (it.isEmpty()) "#\n" else "# $it\n" } + (if (header.isEmpty()) "" else "\n") + body
    }
}
