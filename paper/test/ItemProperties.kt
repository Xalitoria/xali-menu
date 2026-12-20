import com.destroystokyo.paper.profile.PlayerProfile
import com.destroystokyo.paper.profile.ProfileProperty
import io.papermc.paper.threadedregions.scheduler.AsyncScheduler
import mc.xalitoria.menu.paper.hook.Heads
import mc.xalitoria.menu.paper.hook.Heads.HttpReply
import net.xalitoria.menu.model.AttributeModifier
import net.xalitoria.menu.model.AttributeOperation
import net.xalitoria.menu.model.Book
import net.xalitoria.menu.model.DynamicBoolean
import net.xalitoria.menu.model.DynamicInt
import net.xalitoria.menu.model.Equippable
import net.xalitoria.menu.model.Firework
import net.xalitoria.menu.model.FireworkEffect
import net.xalitoria.menu.model.FireworkType
import net.xalitoria.menu.model.Fish
import net.xalitoria.menu.model.Food
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import net.xalitoria.menu.model.Rarity
import net.xalitoria.menu.model.Tool
import net.xalitoria.menu.model.ToolRule
import net.xalitoria.menu.model.Trim
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.profile.PlayerTextures
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ItemProperties {
    @Test
    fun `the new properties are read`() {
        val item = Registry.format.decode("""
            title = "T"
            items {
              a {
                material = golden_apple
                skull = "audizian"
                slot = 0
                damage = 5
                item-name = "&6Apple"
                rarity = EPIC
                glow = true
                max-stack-size = 16
                hide-tooltip = true
                item-model = "mypack:crown"
                stored-enchants { sharpness = 3 }
                potion-type = strong_healing
                food { nutrition = 4, saturation = 2.5, always-edible = true }
                trim { pattern = coast, material = gold }
                book { pages = ["one", "two"], title = T, author = A }
                firework { power = 2, effects = [ { type = STAR, colors = ["#ff0000", "#00ff00"], fade = ["#0000ff"], flicker = true } ] }
                fish { pattern = KOB, body-color = RED }
                attributes = [
                  { attribute = attack_damage, amount = 4.5 }
                  { attribute = max_health, amount = 0.5, operation = MULTIPLY_BASE, slot = chest }
                ]
                tooltip-style = "mypack:fancy"
                equippable { slot = HEAD, model = "mypack:crown", swappable = false }
                tool { mining-speed = 2.5, damage-per-block = 2, rules = [ { blocks = ["#minecraft:mineable/pickaxe", stone], speed = 8, drops = true } ] }
              }
            }
        """.trimIndent()).items.getValue("a")
        assertEquals("audizian", item.skull)
        assertEquals(DynamicInt(5), item.damage)
        assertEquals("&6Apple", item.itemName)
        assertEquals(Rarity.EPIC, item.rarity)
        assertEquals(DynamicBoolean(true), item.glow)
        assertEquals(DynamicInt(16), item.maxStackSize)
        assertEquals(DynamicBoolean(true), item.hideTooltip)
        assertEquals("mypack:crown", item.itemModel)
        assertEquals(mapOf("sharpness" to 3), item.storedEnchants)
        assertEquals("strong_healing", item.potionType)
        assertEquals(Food(4, 2.5f, true), item.food)
        assertEquals(Trim("coast", "gold"), item.trim)
        assertEquals(Book(["one", "two"], "T", "A"), item.book)
        assertEquals(Firework([FireworkEffect(FireworkType.STAR, ["#ff0000", "#00ff00"], ["#0000ff"], flicker = true)], power = 2), item.firework)
        assertEquals(Fish("KOB", "RED"), item.fish)
        assertEquals(
            [AttributeModifier("attack_damage", 4.5), AttributeModifier("max_health", 0.5, AttributeOperation.MULTIPLY_BASE, "chest")],
            item.attributes,
        )
        assertEquals("mypack:fancy", item.tooltipStyle)
        assertEquals(Equippable("HEAD", "mypack:crown", swappable = false), item.equippable)
        assertEquals(Tool(2.5f, 2, rules = [ToolRule(["#minecraft:mineable/pickaxe", "stone"], 8f, true)]), item.tool)
        assertNull(Item("stone").glow, "a property that is left out stays out")
    }

    @Test
    fun `the new properties are written and read back`() {
        val item = Item(
            "golden_apple", slot = 0, damage = DynamicInt(5), itemName = "x", rarity = Rarity.RARE, glow = DynamicBoolean(false), maxStackSize = DynamicInt(3),
            food = Food(2), trim = Trim("coast", "gold"), book = Book(["p"]),
            firework = Firework([FireworkEffect(colors = ["#ffffff"])]), fish = Fish("KOB"),
            attributes = [AttributeModifier("attack_damage", 2.0, AttributeOperation.MULTIPLY_TOTAL, "hand")], tooltipStyle = "a:b",
            equippable = Equippable("CHEST", cameraOverlay = "a:b", damageOnHurt = false),
            tool = Tool(rules = [ToolRule(["stone"])]),
        )
        val menu = Menu(title = "t", items = mapOf("a" to item))
        assertEquals(menu, Registry.format.decode(Registry.format.encode(menu, [])))
    }

    @Test
    fun `a number or a switch may be placeholder text`() {
        val menu = Registry.format.decode("""
            title = t
            items {
              a {
                material = stone, slot = 0
                amount = "%player_level%"
                damage = 7
                model = "%rank_model%"
                glow = "%player_is_op%"
                unbreakable = true
              }
            }
        """.trimIndent())
        val item = menu.items.getValue("a")
        assertEquals(DynamicInt("%player_level%"), item.amount)
        assertNull(item.amount.fixed, "text with a placeholder is only worked out when the item is drawn")
        assertEquals(7, item.damage?.fixed)
        assertEquals(DynamicBoolean("%player_is_op%"), item.glow)
        assertEquals(true, item.unbreakable.fixed)
        assertEquals(menu, Registry.format.decode(Registry.format.encode(menu, [])), "what was written as text stays text, a number stays a number")
        val written = Registry.format.encode(Menu(title = "t", items = mapOf("a" to Item("stone", amount = DynamicInt(3)))), [])
        assertEquals(true, Regex("""amount\s*=\s*3\b""").containsMatchIn(written), "a fixed number is written as a number: $written")
    }

    @Test
    fun `placeholder text works out to a number or a switch`() {
        val fill = { text: String -> text.replace("%level%", "12.0").replace("%op%", "Yes") }
        assertEquals(12, DynamicInt("%level%").resolve(fill))
        assertEquals(5, DynamicInt(5).resolve(fill))
        assertNull(DynamicInt("%name%").resolve(fill), "text that is not a number gives nothing, and the default is used")
        assertEquals(true, DynamicBoolean("%op%").resolve(fill))
        assertEquals(false, DynamicBoolean("off").resolve(fill))
        assertNull(DynamicBoolean("%level%").resolve(fill))
    }

    @Test
    fun `heads caches missing offline skins without throwing NPE`() {
        var lookups = 0
        var redrawn = 0
        var clock = 1_000L
        val scheduler = Proxy.newProxyInstance(AsyncScheduler::class.java.classLoader, arrayOf(AsyncScheduler::class.java)) { _, method, args ->
            if (method.name == "runNow") {
                @Suppress("UNCHECKED_CAST")
                (args[1] as Consumer<Any?>).accept(null)
            }
            null
        } as AsyncScheduler
        val emptyProfile = Proxy.newProxyInstance(PlayerProfile::class.java.classLoader, arrayOf(PlayerProfile::class.java)) { _, method, _ ->
            when (method.name) {
                "completeFromCache" -> false
                "hasTextures" -> false
                else -> null
            }
        } as PlayerProfile
        val server = Proxy.newProxyInstance(Server::class.java.classLoader, arrayOf(Server::class.java)) { _, method, _ ->
            when (method.name) {
                "getPlayerExact" -> null
                "getAsyncScheduler" -> scheduler
                "createProfile" -> {
                    lookups++
                    if (lookups == 1) emptyProfile else throw RuntimeException("mojang down")
                }
                else -> null
            }
        } as Server
        val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ ->
            when (method.name) {
                "getServer" -> server
                "getLogger" -> Logger.getAnonymousLogger()
                else -> null
            }
        } as Plugin

        val heads = Heads(plugin, skinsRestorer = false, fetch = { HttpReply(404, null) }, now = { clock })
        assertNull(heads.skinUrl("NoSuchPlayer"))
        assertNull(heads.skinUrl("NoSuchPlayer"), "cached missing entry does not re-query")
        assertEquals(1, lookups)

        // Trigger the throwing branch via async lookup too (no NPE in ConcurrentHashMap).
        assertNull(heads.named("BrokenLookup") { redrawn++ })
        assertNull(heads.named("BrokenLookup") { redrawn++ })
        assertEquals(2, lookups)
        assertEquals(1, redrawn)

        // Missing entries expire after MISSING_FOR_MS so temporary lookup failures recover automatically.
        clock += Heads.MISSING_FOR_MS
        assertNull(heads.skinUrl("NoSuchPlayer"))
        assertEquals(3, lookups)
    }

    @Test
    fun `heads falls back to Mojang when Paper returns textureless profile and notifies all concurrent waiters`() {
        val queued = mutableListOf<() -> Unit>()
        val properties = mutableListOf<ProfileProperty>()
        val scheduler = Proxy.newProxyInstance(AsyncScheduler::class.java.classLoader, arrayOf(AsyncScheduler::class.java)) { _, method, args ->
            if (method.name == "runNow") {
                @Suppress("UNCHECKED_CAST")
                val consumer = args[1] as Consumer<Any?>
                queued += { consumer.accept(null) }
            }
            null
        } as AsyncScheduler

        fun fakeProfile(hasTex: Boolean, collectProps: Boolean = false) = Proxy.newProxyInstance(
            PlayerProfile::class.java.classLoader,
            arrayOf(PlayerProfile::class.java),
        ) { _, method, args ->
            when (method.name) {
                "completeFromCache" -> true // Paper cache returned true, but without textures!
                "hasTextures" -> hasTex || properties.isNotEmpty()
                "setProperty" -> {
                    if (collectProps) properties += args[0] as ProfileProperty
                    null
                }
                "getProperties" -> properties.toSet()
                else -> null
            }
        } as PlayerProfile

        val server = Proxy.newProxyInstance(Server::class.java.classLoader, arrayOf(Server::class.java)) { _, method, args ->
            when (method.name) {
                "getPlayerExact", "getPlayer", "getOfflinePlayerIfCached" -> null
                "getAsyncScheduler" -> scheduler
                "createProfile" -> if (args.size == 1) fakeProfile(hasTex = false) else fakeProfile(hasTex = true, collectProps = true)
                else -> null
            }
        } as Server
        val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ ->
            when (method.name) {
                "getServer" -> server
                "getLogger" -> Logger.getAnonymousLogger()
                else -> null
            }
        } as Plugin

        val texturePayload = Heads.encodeUrl("https://textures.minecraft.net/texture/5d889b727be593e570df5d5f3deb6bdf957b14816758d6a63d06b2ca7d100126")
        val heads = Heads(
            plugin,
            skinsRestorer = true, // SkinsRestorerProvider.get() will fail in unit test, verifying graceful fallback
            fetch = { url ->
                when {
                    url.endsWith("/audizign") -> HttpReply(200, """{"name":"audizign","id":"39b5a89899e24a9892b9ffcb625a59e7"}""")
                    url.contains("/39b5a89899e24a9892b9ffcb625a59e7") ->
                        HttpReply(200, """{"id":"39b5a89899e24a9892b9ffcb625a59e7","name":"audizign","properties":[{"signature":"SIG","value":"$texturePayload","name":"textures"}]}""")
                    else -> HttpReply(404, null)
                }
            },
        )

        var firstRedraw = 0
        var secondRedraw = 0
        assertNull(heads.named("audizign") { firstRedraw++ })
        assertNull(heads.named("audizign") { secondRedraw++ })
        assertEquals(1, queued.size, "only one async lookup runs for concurrent callers")

        queued.single().invoke()
        assertEquals(1, firstRedraw)
        assertEquals(1, secondRedraw, "every concurrent menu slot waiting on the same head is redrawn")
        assertEquals(1, properties.size)
        assertEquals("textures", properties.single().name)
        assertEquals(texturePayload, properties.single().value)
        assertEquals("SIG", properties.single().signature)
        assertEquals(true, heads.named("audizign") {} != null, "subsequent calls hit the cache immediately")
    }

    @Test
    fun `heads preserves remembered snapshots and ignores stale cleared workers`() {
        val queued = mutableListOf<() -> Unit>()
        val scheduler = Proxy.newProxyInstance(AsyncScheduler::class.java.classLoader, arrayOf(AsyncScheduler::class.java)) { _, method, args ->
            if (method.name == "runNow") {
                @Suppress("UNCHECKED_CAST")
                val consumer = args[1] as Consumer<Any?>
                queued += { consumer.accept(null) }
            }
            null
        } as AsyncScheduler

        fun profile(id: String, hasTex: Boolean) = Proxy.newProxyInstance(
            PlayerProfile::class.java.classLoader,
            arrayOf(PlayerProfile::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "completeFromCache" -> hasTex
                "hasTextures" -> hasTex
                "getName" -> id
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "FakeProfile($id)"
                else -> null
            }
        } as PlayerProfile

        var lookupResult: PlayerProfile = profile("missing", hasTex = false)
        val server = Proxy.newProxyInstance(Server::class.java.classLoader, arrayOf(Server::class.java)) { _, method, _ ->
            when (method.name) {
                "getPlayerExact", "getPlayer", "getOfflinePlayerIfCached" -> null
                "getAsyncScheduler" -> scheduler
                "createProfile" -> lookupResult
                else -> null
            }
        } as Server
        val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ ->
            when (method.name) {
                "getServer" -> server
                "getLogger" -> Logger.getAnonymousLogger()
                else -> null
            }
        } as Plugin

        val rememberedProfile = profile("live-custom", hasTex = true)
        val livePlayer = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getName" -> "Alex"
                "getUniqueId" -> UUID.fromString("00000000-0000-0000-0000-000000000001")
                "getPlayerProfile" -> rememberedProfile
                else -> null
            }
        } as Player

        val heads = Heads(plugin, skinsRestorer = false, fetch = { HttpReply(404, null) })

        // 1. Offline lookup starts, then Alex joins and remember() caches their custom skin before the lookup finishes.
        var waiterA = 0
        assertNull(heads.named("Alex") { waiterA++ })
        assertEquals(1, queued.size)
        heads.remember(livePlayer)
        assertEquals(1, waiterA, "remember() notifies pending waiters immediately")
        // Stale offline lookup finishes with Missing: must NOT overwrite the remembered profile.
        queued.removeFirst().invoke()
        assertEquals(rememberedProfile, heads.named("Alex") {})
        assertEquals(1, waiterA, "stale worker must not notify waiters a second time")

        // 2. clear() while lookup A is in flight; lookup B starts; stale A finishes first and must not steal B's waiters or overwrite B.
        heads.clear()
        var staleWaiter = 0
        var freshWaiter = 0
        assertNull(heads.named("Sam") { staleWaiter++ })
        assertEquals(1, queued.size)
        val workerA = queued.removeFirst()

        heads.clear()
        assertNull(heads.named("Sam") { freshWaiter++ })
        assertEquals(1, queued.size)
        val workerB = queued.removeFirst()

        // Worker A fails with Missing after clear(): must not touch B's waiter or publish Missing.
        workerA.invoke()
        assertEquals(0, freshWaiter)

        // Worker B succeeds with a textured profile: B's waiter gets notified and profile is cached.
        lookupResult = profile("sam-skin", hasTex = true)
        workerB.invoke()
        assertEquals(1, freshWaiter)
        assertEquals(lookupResult, heads.named("Sam") {})
    }

    @Test
    fun `heads falls back to Crafthead backs off Mojang on 429 and coalesces concurrent sync lookups`() {
        var clock = 10_000L
        val requestedUrls = Collections.synchronizedList(mutableListOf<String>())
        val skinUrl = "https://textures.minecraft.net/texture/e5cdc3243b2153ab28a159861be643a4fc1e3c17d291cdd3e57a7f370ad676f3"
        val texturePayload = Heads.encodeUrl(skinUrl)

        fun profileWithProps(): PlayerProfile {
            val props = mutableListOf<ProfileProperty>()
            val textures = Proxy.newProxyInstance(PlayerTextures::class.java.classLoader, arrayOf(PlayerTextures::class.java)) { _, _, _ -> null } as PlayerTextures
            return Proxy.newProxyInstance(PlayerProfile::class.java.classLoader, arrayOf(PlayerProfile::class.java)) { _, method, args ->
                when (method.name) {
                    "completeFromCache" -> false
                    "hasTextures" -> props.isNotEmpty()
                    "getTextures" -> textures
                    "setProperty" -> {
                        props += args[0] as ProfileProperty
                        null
                    }
                    "getProperties" -> props.toSet()
                    else -> null
                }
            } as PlayerProfile
        }

        val server = Proxy.newProxyInstance(Server::class.java.classLoader, arrayOf(Server::class.java)) { _, method, _ ->
            if (method.name == "createProfile") profileWithProps() else null
        } as Server
        val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ ->
            when (method.name) {
                "getServer" -> server
                "getLogger" -> Logger.getAnonymousLogger()
                else -> null
            }
        } as Plugin

        val releaseFirst = CountDownLatch(1)
        val firstEntered = CountDownLatch(1)
        val heads = Heads(
            plugin,
            skinsRestorer = false,
            fetch = { url ->
                requestedUrls.add(url)
                when {
                    url.startsWith("https://api.mojang.com/users/profiles/minecraft/Notch10") -> {
                        firstEntered.countDown()
                        releaseFirst.await(5, TimeUnit.SECONDS)
                        HttpReply(200, """{"name":"Notch10","id":"3fc5d9c87aeb4b9da2c7994072ffa70d"}""")
                    }
                    url.startsWith("https://sessionserver.mojang.com/") -> HttpReply(429, null)
                    url.startsWith("https://crafthead.net/profile/") -> HttpReply(
                        200,
                        """{"id":"3fc5d9c87aeb4b9da2c7994072ffa70d","name":"Notch10","properties":[{"name":"textures","value":"$texturePayload","signature":"SIG"}]}""",
                    )
                    else -> HttpReply(404, null)
                }
            },
            now = { clock },
        )

        // Two concurrent skinUrl("Notch10") calls coalesce into one lookup, fall back to Crafthead on Mojang 429.
        val first = CompletableFuture.supplyAsync { heads.skinUrl("Notch10") }
        assertEquals(true, firstEntered.await(5, TimeUnit.SECONDS))
        val second = CompletableFuture.supplyAsync { heads.skinUrl("Notch10") }
        Thread.sleep(50)
        releaseFirst.countDown()
        assertEquals(skinUrl, first.get(5, TimeUnit.SECONDS))
        assertEquals(skinUrl, second.get(5, TimeUnit.SECONDS))
        assertEquals(
            listOf(
                "https://api.mojang.com/users/profiles/minecraft/Notch10",
                "https://sessionserver.mojang.com/session/minecraft/profile/3fc5d9c87aeb4b9da2c7994072ffa70d?unsigned=false",
                "https://crafthead.net/profile/3fc5d9c87aeb4b9da2c7994072ffa70d",
            ),
            requestedUrls,
            "concurrent callers only hit upstream once and fall back cleanly to Crafthead on 429",
        )

        // During MOJANG_BACKOFF_MS, a second player skips Mojang completely and goes straight to Crafthead.
        requestedUrls.clear()
        assertEquals(skinUrl, heads.skinUrl("OtherPlayer"))
        assertEquals(listOf("https://crafthead.net/profile/OtherPlayer"), requestedUrls)

        // After MOJANG_BACKOFF_MS elapses, Mojang is tried again.
        clock += Heads.MOJANG_BACKOFF_MS
        requestedUrls.clear()
        heads.skinUrl("ThirdPlayer")
        assertEquals(true, requestedUrls.first().startsWith("https://api.mojang.com/"))
    }
}
