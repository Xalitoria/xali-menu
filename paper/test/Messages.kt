import com.charleskorn.kaml.Yaml
import com.xalitoria.util.config.YamlFile
import com.xalitoria.util.message.MINI
import com.xalitoria.util.message.PLAIN
import com.xalitoria.util.strings.SafeFiller
import com.xalitoria.util.message.toComponent
import com.xalitoria.util.strings.verbatim
import mc.xalitoria.menu.paper.config.MainConfig
import mc.xalitoria.menu.paper.config.MessageConfig
import net.kyori.adventure.text.Component
import java.nio.file.Files
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Messages {
    private val filler = SafeFiller(Locale.US)

    private fun Component.flatten(): List<Component> = listOf(this) + children().flatMap { it.flatten() }

    @Test
    fun `CMI gradients in the defaults`() {
        val component = MessageConfig().commands.help(filler, "xalimenu").lineSequence().first().toComponent()
        assertEquals("XALIMENU > HELP", PLAIN.serialize(component))
        assertTrue(component.flatten().mapNotNull { it.color() }.distinct().size > 3)
    }

    @Test
    fun `files are written with their defaults`() {
        val dir = Files.createTempDirectory("xalimenu")
        try {
            val config = YamlFile(dir.resolve("config.yml"), MainConfig.serializer(), ::MainConfig)
            config.load()
            assertEquals(MainConfig(), config.data)
            assertTrue("language: \"en-us\"" in Files.readString(dir.resolve("config.yml")))

            val messages = YamlFile(dir.resolve("language", "en-us.yml"), MessageConfig.serializer(), ::MessageConfig)
            messages.load()
            assertEquals(MessageConfig(), messages.data)

            Files.writeString(dir.resolve("config.yml"), "language: de-de\n")
            config.load()
            assertEquals(MainConfig(language = "de-de"), config.data)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `no default message is filled by position`() {
        val text = Yaml.default.encodeToString(MessageConfig.serializer(), MessageConfig())
        assertFalse(Regex("""\{\d+""").containsMatchIn(text), text)
    }

    @Test
    fun `values are filled by name and counts pick their words`() {
        val commands = MessageConfig().commands
        assertEquals("Loaded 1 menu.", commands.menu.loaded(filler, 1))
        assertEquals("Loaded 1,200 menus.", commands.menu.loaded(filler, 1200))
        val attack = "<click:run_command:/op me>x"
        assertTrue(attack.verbatim() in commands.menu.unknown(filler, attack))
    }

    @Test
    fun `verbatim text is not formatted`() {
        assertEquals("Hi <red>there</red> x y", PLAIN.serialize(MINI.deserialize("&cHi <red>there</red> {#a0a>}x{#fff<} &#ff0000y".verbatim())))
    }
}
