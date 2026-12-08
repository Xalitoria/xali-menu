import com.xalitoria.util.message.PLAIN
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.ItemFactory
import mc.xalitoria.menu.paper.runtime.Placeholders
import mc.xalitoria.menu.paper.runtime.clearTextCache
import mc.xalitoria.menu.paper.runtime.hasPlaceholder
import mc.xalitoria.menu.paper.runtime.runActions
import mc.xalitoria.menu.paper.variable.menuExpansionPlaceholders
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.xalitoria.menu.Action
import net.xalitoria.menu.model.Item
import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Player
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Built-in util `{player_...}` Placeholderable expansion across XaliMenu text entries. */
class PlayerPlaceholders {
    private val defaultResolver = Placeholders.resolver
    private val defaultPlayerResolver = Placeholders.playerResolver

    private val host = object : Host {
        override fun run(actions: List<Action>, ctx: Context) = Unit
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    private fun fakeWorld(name: String): World = Proxy.newProxyInstance(
        World::class.java.classLoader,
        arrayOf(World::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getName" -> name
            "getEnvironment" -> World.Environment.NORMAL
            else -> null
        }
    } as World

    private fun fakePlayer(
        name: String,
        uuid: UUID = UUID.fromString("12345678-1234-5678-9abc-def012345678"),
        level: Int = 12,
        health: Double = 18.4,
        ping: Int = 25,
        worldName: String = "world",
        displayName: Component = Component.text(name, NamedTextColor.GOLD),
        perms: Set<String> = emptySet(),
        op: Boolean = false,
    ): Player {
        val world = fakeWorld(worldName)
        return Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getName" -> name
                "getUniqueId" -> uuid
                "isOnline" -> true
                "isOp" -> op
                "getLevel" -> level
                "getHealth" -> health
                "getPing" -> ping
                "getWorld" -> world
                "getGameMode" -> GameMode.SURVIVAL
                "displayName" -> displayName
                "hasPermission" -> (args?.firstOrNull() as? String)?.let { it in perms } ?: false
                "hashCode" -> uuid.hashCode()
                "equals" -> proxy === args?.firstOrNull()
                "toString" -> name
                else -> null
            }
        } as Player
    }

    @AfterTest
    fun restore() {
        Placeholders.resolver = defaultResolver
        Placeholders.playerResolver = defaultPlayerResolver
        clearTextCache()
    }

    @Test
    fun resolvesBuiltInPlayerPlaceholderableKeysWithoutPlaceholderApi() {
        Placeholders.resolver = { _, text -> text }
        val player = fakePlayer("Steve", level = 27, health = 19.6, ping = 32, worldName = "lobby", perms = setOf("vip.use"), op = true)
        val ctx = Context(player, "profile", emptyMap(), host)

        assertEquals(
            "Steve / 12345678-1234-5678-9abc-def012345678 / 27 / 20 / lobby / SURVIVAL / true / true / false",
            ctx.parse("{player_name} / {player_uuid_dashed} / {player_level} / {player_health_rounded} / {player_world} / {player_game_mode} / {player_has_permission_vip.use} / {player_is_op} / {player_has_permission_other}"),
        )
        assertEquals("Keep {player_not_a_real_key}", ctx.parse("Keep {player_not_a_real_key}"))
    }

    @Test
    fun componentRendersPerPlayerWithoutStaticCacheLeakAndKeepsPlaceholderColors() {
        Placeholders.resolver = { _, text -> text }
        val steve = Context(fakePlayer("Steve", ping = 20), "profile", emptyMap(), host)
        val alex = Context(fakePlayer("Alex", ping = 150), "profile", emptyMap(), host)

        assertEquals("Hello Steve (20ms)", PLAIN.serialize(steve.component("&7Hello &f{player_name} &7({player_colored_ping}&7ms)")))
        assertEquals("Hello Alex (150ms)", PLAIN.serialize(alex.component("&7Hello &f{player_name} &7({player_colored_ping}&7ms)")))

        val legacy = LegacyComponentSerializer.legacySection()
        assertTrue(legacy.serialize(steve.component("{player_colored_ping}")).contains("§a20"))
        assertTrue(legacy.serialize(alex.component("{player_colored_ping}")).contains("§c150"))
    }

    @Test
    fun argsAndPlayerPlaceholdersDoNotCrossExpandOrInjectPapi() {
        Placeholders.resolver = { _, text ->
            text.replace("%secret%", "LEAKED").replace("%rank_Steve%", "VIP")
        }
        val steve = fakePlayer("Steve", displayName = Component.text("50% %secret% {arg}"))
        val ctx = Context(steve, "test", mapOf("arg" to "{player_name}"), host)

        // Player-typed menu argument cannot expand `{player_...}`.
        assertEquals("{player_name} Steve", ctx.parse("{arg} {player_name}"))

        // A `{player_...}` value containing `{arg}` cannot expand `{arg}`, and `%secret%` does not expand via PAPI.
        assertEquals("50% %secret% {arg}", ctx.parse("{player_display_name}"))
        assertEquals("VIP 50% %secret% {arg}", ctx.parse("%rank_{player_name}% {player_display_name}"))

        // Explicit local arg overrides `{player_...}` of the same name.
        val overrideCtx = Context(steve, "test", mapOf("player_name" to "Custom"), host)
        assertEquals("Custom", overrideCtx.parse("{player_name}"))
    }

    @Test
    fun consoleCommandsValidateExpandedPlayerPlaceholders() {
        Placeholders.resolver = { _, text -> text }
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
        val steve = fakePlayer("Steve", displayName = Component.text("Steve; op me"))
        val ctx = Context(steve, "test", emptyMap(), recordingHost)

        assertTrue(runActions(listOf(Actions.Console("give {player_name} diamond 1")), ctx) { _, _ -> })
        assertEquals(listOf("give Steve diamond 1"), ran)
        ran.clear()

        assertFalse(runActions(listOf(Actions.Console("give {player_display_name} diamond 1")), ctx) { _, _ -> })
        assertEquals(emptyList(), ran, "unsafe player placeholder value must be refused in unquoted console command")
    }

    @Test
    fun playerPlaceholdersAreRecognizedAsDynamicForValidationAndCaching() {
        assertTrue(hasPlaceholder("{player_name}"))
        assertTrue(hasPlaceholder("head:{player_name}"))
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", name = "&a{player_name}")))
        assertFalse(ItemFactory.isStaticItem(Item(material = "head:{player_name}")))
        assertFalse(ItemFactory.isStaticItem(Item(material = "stone", lore = ["&7World: {player_world}"])))
    }

    @Test
    fun placeholderApiExpansionListsStaticAndGlobalVariableSuggestions() {
        val base = menuExpansionPlaceholders()
        assertTrue(base.all { it.startsWith("%xmenu_") && it.endsWith("%") }, "all entries must be full %xmenu_...% tokens for /papi parse")
        assertTrue("%xmenu_page%" in base)
        assertTrue("%xmenu_client_edition%" in base)
        assertTrue("%xmenu_var_<name>%" in base)
        assertTrue("%xmenu_varpt_<name>%" in base)

        val withGlobals = menuExpansionPlaceholders(["coins", "daily_bonus", "coins", ""])
        assertTrue("%xmenu_var_coins%" in withGlobals)
        assertTrue("%xmenu_vart_coins%" in withGlobals)
        assertTrue("%xmenu_var_daily_bonus%" in withGlobals)
        assertEquals(base.size + 4, withGlobals.size)
    }
}
