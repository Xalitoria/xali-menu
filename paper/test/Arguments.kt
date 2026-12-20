import com.xalitoria.util.message.PLAIN
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.MenuArgs
import mc.xalitoria.menu.paper.runtime.Placeholders
import mc.xalitoria.menu.paper.runtime.runActions
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.xalitoria.menu.Action
import org.bukkit.entity.Player
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What players type after a menu's command is theirs, not the menu's. */
class Arguments {
    private val host = object : Host {
        override fun run(actions: List<Action>, ctx: Context) = Unit
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    private fun ctx(vararg args: Pair<String, String>): Context {
        Placeholders.resolver = { _, text -> text.replace("%secret%", "TOPSECRET") }
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player
        return Context(player, "test", mapOf(*args), host)
    }

    @AfterTest
    fun restore() {
        Placeholders.resolver = { _, text -> text }
    }

    @Test
    fun `tab completion offers what the argument gets`() {
        val complete = mapOf(
            "player" to ["@players", "everyone"],
            "mode"   to ["fast", "slow"],
            "reason" to ["spam"],
        )
        val expand: (String) -> List<String> = { if (it == "@players") ["Steve", "Alex"] else [] }
        val args = ["player", "mode", "reason..."]
        assertEquals(["Steve", "Alex", "everyone"], MenuArgs.suggestions(args, complete, [""], expand))
        assertEquals(["Steve"], MenuArgs.suggestions(args, complete, ["st"], expand), "the start of the word, in any case")
        assertEquals(["fast", "slow"], MenuArgs.suggestions(args, complete, ["Steve", ""], expand), "the second word is the second name")
        assertEquals(["slow"], MenuArgs.suggestions(args, complete, ["Steve", "s"], expand))
        assertEquals(["spam"], MenuArgs.suggestions(args, complete, ["Steve", "fast", ""], expand))
        assertEquals(["spam"], MenuArgs.suggestions(args, complete, ["Steve", "fast", "one", ""], expand), "the rest of the line keeps going")
        assertEquals(emptyList(), MenuArgs.suggestions(["player"], complete, ["Steve", ""], expand), "no word beyond the names")
        assertEquals(emptyList(), MenuArgs.suggestions(["amount"], complete, [""], expand), "a name with no entry")
        assertEquals(["x"], MenuArgs.unknown(["player"], mapOf("player" to [], "x" to [])))
    }

    @Test
    fun `words fill the names one each`() {
        assertEquals(mapOf("player" to "Steve", "amount" to "5"), MenuArgs.bind(["player", "amount"], ["Steve", "5"]))
        assertNull(MenuArgs.bind(["player", "amount"], ["Steve"]), "too few")
        assertNull(MenuArgs.bind(["player"], ["Steve", "10"]), "an unmarked name can't take a second word")
        assertEquals(emptyMap(), MenuArgs.bind([], ["any", "words"]), "a menu without arguments ignores them")
    }

    @Test
    fun `a marked last name takes the rest`() {
        assertEquals(mapOf("player" to "Steve", "reason" to "being very rude"), MenuArgs.bind(["player", "reason..."], ["Steve", "being", "very", "rude"]))
        assertEquals(mapOf("player" to "Steve", "reason" to "ok"), MenuArgs.bind(["player", "reason..."], ["Steve", "ok"]))
        assertNull(MenuArgs.bind(["player", "reason..."], ["Steve"]))
        assertEquals("<player> <reason...>", MenuArgs.usage(["player", "reason..."]))
    }

    @Test
    fun `bad argument lists`() {
        assertTrue(MenuArgs.problems(["a", "b..."]).isEmpty())
        assertTrue(MenuArgs.problems(["a...", "b"]).isNotEmpty(), "only the last can take the rest")
        assertTrue(MenuArgs.problems(["a", "a"]).isNotEmpty())
        assertTrue(MenuArgs.problems(["a b"]).isNotEmpty())
        assertTrue(MenuArgs.problems(["{a}"]).isNotEmpty())
    }

    @Test
    fun `an argument cannot start a placeholder or break a line`() {
        val ctx = ctx("x" to "a%secret%b\nsay hi\u0000")
        assertEquals("give asecretbsay hi", ctx.parse("give {x}"), "no % to start a placeholder, no line break")
        assertEquals("TOPSECRET", ctx.parse("%secret%"), "the menu's own placeholders still work")
    }

    @Test
    fun `an argument is not read as another argument`() {
        val ctx = ctx("a" to "{b}", "b" to "z")
        assertEquals("{b} z", ctx.parse("{a} {b}"))
        assertEquals("{unknown}", ctx.parse("{unknown}"), "text that is not an argument stays as it is")
    }

    @Test
    fun `an argument shows as typed in text`() {
        val shown = PLAIN.serialize(ctx("x" to "<red>boom</red> &cred <click:run_command:/op me>click</click>").component("hi {x}"))
        assertEquals("hi <red>boom</red> red <click:run_command:/op me>click</click>", shown, "tags are text, and color codes are taken out")
    }

    @Test
    fun `an argument in JSON stays a string`() {
        val json = ctx("x" to "a\"},{\"text\":\"b\\").parse("""{"text":"{x}"}""") { it.replace("\\", "\\\\").replace("\"", "\\\"") }
        assertEquals("a\"},{\"text\":\"b\\", PLAIN.serialize(GsonComponentSerializer.gson().deserialize(json)))
    }

    @Test
    fun `console commands block unsafe player arguments`() {
        val ran = mutableListOf<String>()
        val recordingHost = object : Host {
            override fun run(actions: List<Action>, ctx: Context) { runActions(actions, ctx) { _, _ -> } }
            override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
            override fun console(command: String) { ran += command }
            override fun open(player: Player, menu: String, args: List<String>) = Unit
            override fun close(player: Player) = Unit
            override fun refresh(player: Player) = Unit
            override fun page(player: Player, relative: Boolean, value: Int) = Unit
        }
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player
        Placeholders.resolver = { _, text -> text.replace("%player_name%", "Steve") }

        fun exec(template: String, vararg args: Pair<String, String>) =
            runActions([Actions.Console(template)], Context(player, "test", mapOf(*args), recordingHost)) { _, _ -> }

        assertTrue(exec("give %player_name% diamond {amount}", "amount" to "16"))
        assertTrue(exec("lp user %player_name% meta set bio \"{input}\"", "input" to "Hello world"))
        assertEquals(listOf("give Steve diamond 16", "lp user Steve meta set bio \"Hello world\""), ran)
        ran.clear()

        for (bad in ["@a", "Steve 64", "Steve; op me", "a\"b", "diamond{Enchantments:[]}", " ", "a\\b"])
            assertFalse(exec("give {target} diamond 1", "target" to bad), "must refuse unquoted '$bad'")
        for (bad in ["hi\" permission set * true", "trailing\\"])
            assertFalse(exec("lp user %player_name% meta set bio \"{input}\"", "input" to bad), "must refuse quoted '$bad'")
        assertFalse(
            exec("give %player_name% diamond[custom_name='{\"text\":\"{input}\"}']", "input" to "x'}],enchantments={sharpness:99}"),
            "must refuse single-quote breakout inside SNBT component",
        )
        assertEquals(emptyList(), ran, "refused console commands must never execute")
        assertTrue(exec("say \"It's {input}\"", "input" to "don't"), "apostrophe inside double quotes remains valid")
        assertEquals(listOf("say \"It's don't\""), ran)
        ran.clear()

        // Selector/component brackets `[...]`: block `,`, `=`, `!`, `#` so player input cannot add or negate selector arguments.
        for (bad in ["x,name=Attacker", "x=y", "!Attacker", "#minecraft:arrows"]) {
            assertFalse(exec("say @a[name={who}]", "who" to bad), "must refuse '$bad' inside [...]")
            assertFalse(exec("say @a[name=!{who}]", "who" to bad), "must refuse '$bad' inside @a[name=!...]")
        }
        assertTrue(exec("say @a[name={who}]", "who" to "Steve"))
        assertTrue(exec("kill @e[type={kind}]", "kind" to "minecraft:zombie"))
        // Comma-formatted values outside brackets remain valid.
        Placeholders.resolver = { _, text -> text.replace("%bal%", "1,204.50").replace("%player_name%", "Steve") }
        assertTrue(exec("say %player_name% has %bal%"))
        // An odd double-quote inside single-quoted SNBT must not leave later unquoted tokens unguarded.
        assertFalse(exec("give @s stick[custom_name='5\" ruler'] {amount}", "amount" to "@a"), "single quote must close after odd double quote")
        assertFalse(exec("give @s stick[custom_name='5\" ruler'] {amount}", "amount" to "1 64"))
        assertTrue(exec("give @s stick[custom_name='5\" ruler'] {amount}", "amount" to "3"))
        // Unicode space separators like NBSP are rejected unquoted.
        assertFalse(exec("say {who}", "who" to "a\u00a0b"))
        assertEquals(
            listOf(
                "say @a[name=Steve]",
                "kill @e[type=minecraft:zombie]",
                "say Steve has 1,204.50",
                "give @s stick[custom_name='5\" ruler'] 3",
            ),
            ran,
        )
    }

    @Test
    fun `JSON action escapes PAPI and player placeholders`() {
        val sent = mutableListOf<Component>()
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            when (method.name) {
                "getName" -> "Steve"
                "sendMessage" -> {
                    (args?.firstOrNull() as? Component)?.let(sent::add)
                    Unit
                }
                else -> null
            }
        } as Player
        Placeholders.resolver = { _, text ->
            text.replace("%evil%", "hi\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/op me\"},\"text\":\"x")
        }
        runActions([Actions.Json("""{"text":"{arg}: %evil%"}""")], Context(player, "test", mapOf("arg" to "ok\"}"), host)) { _, _ -> }
        assertEquals(1, sent.size)
        assertNull(sent.single().clickEvent(), "escaped PAPI value must never inject clickEvent")
        assertTrue(PLAIN.serialize(sent.single()).contains("clickEvent"))
    }
}
