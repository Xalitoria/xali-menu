package mc.xalitoria.menu.paper.editor

import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.hook.ItemsAdderHost
import mc.xalitoria.menu.paper.hook.ListsItems
import mc.xalitoria.menu.paper.hook.NexoPackHost
import org.bukkit.Bukkit
import org.bukkit.Keyed
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Registry
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.extension

/**
 * What the editor needs from the plugins that make a resource pack: the pack itself, the names of their glyphs, and what their
 * custom items are. All three plugins that are supported write a normal pack, so the editor reads it like any other; what it
 * cannot know is which character is which glyph, and which item model an id stands for, so those come from here.
 *
 * Nexo and Oraxen keep the glyphs in the yml files of their `glyphs` folder, each with a `char`. ItemsAdder chooses the characters
 * itself: the names come from the `font_images` of its content files, and each character is asked of its API.
 */
internal class ResourcePacks(private val plugin: XaliMenu) {
    /**
     * The items a menu can use: every item of the game, and the items of each source that lists them, by prefix (`nexo` to `ruby`...).
     * Ids are what follows the prefix.
     */
    fun catalog(): ItemCatalog {
        val vanilla = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM).map { it.key().value() }.sorted()
        val custom = plugin.registry.sources.entries.mapNotNull { (key, value) ->
            val ids = (value as? ListsItems)?.let { runCatching { it.ids() }.getOrNull() } ?: return@mapNotNull null
            key to ids
        }.toMap()
        return ItemCatalog(vanilla, custom)
    }

    /** Live game registries directly from the running server (including datapack entries), for the editor's dropdowns. */
    fun registries(): Map<String, List<String>> {
        val staticBuilt = cachedRegistries ?: run {
            val access = RegistryAccess.registryAccess()
            fun <T : Keyed> keys(key: RegistryKey<T>): List<String> =
                runCatching { access.getRegistry(key).map { it.key().value() }.sorted() }.getOrDefault(emptyList())
            val particles = runCatching { Registry.PARTICLE_TYPE.map { it.key.key }.sorted() }.getOrDefault(emptyList())
            val blocks = runCatching {
                Material.entries.filter { it.isBlock && !it.isLegacy }.map { it.key.key }.sorted()
            }.getOrDefault(emptyList())
            mapOf(
                "sound"          to keys(RegistryKey.SOUND_EVENT),
                "particle"       to particles,
                "enchantment"    to keys(RegistryKey.ENCHANTMENT),
                "effect"         to keys(RegistryKey.MOB_EFFECT),
                "attribute"      to keys(RegistryKey.ATTRIBUTE),
                "banner-pattern" to keys(RegistryKey.BANNER_PATTERN),
                "potion-type"    to keys(RegistryKey.POTION),
                "trim-pattern"   to keys(RegistryKey.TRIM_PATTERN),
                "trim-material"  to keys(RegistryKey.TRIM_MATERIAL),
                "entity-type"    to keys(RegistryKey.ENTITY_TYPE),
                "block"          to blocks,
            ).filterValues { it.isNotEmpty() }.also { cachedRegistries = it }
        }
        val worlds = runCatching { Bukkit.getWorlds().map { it.name }.sorted() }.getOrDefault(emptyList())
        return if (worlds.isNotEmpty()) staticBuilt + ("world" to worlds) else staticBuilt
    }

    /**
     * The color a potion shows, for each of [specs] (a base potion type, and custom effects): the average of the colors of its effects, each
     * as often as its level, as the game works it out; the color of water when there are no effects. Null for a spec that names nothing.
     */
    fun potionColors(specs: List<Pair<String?, List<Pair<String, Int>>>>): List<Int?> = specs.map { [type, custom] ->
        val registry = RegistryAccess.registryAccess()
        val base = type?.let { name -> NamespacedKey.fromString(name.lowercase())?.let { registry.getRegistry(RegistryKey.POTION).get(it) } }
        val effects = base?.potionEffects?.map { it.type to it.amplifier }.orEmpty() + custom.mapNotNull { [name, level] ->
            NamespacedKey.fromString(name.lowercase())?.let { registry.getRegistry(RegistryKey.MOB_EFFECT).get(it) }?.let { it to level }
        }
        if (type != null && base == null && custom.isEmpty()) return@map null
        var red = 0L; var green = 0L; var blue = 0L; var weight = 0L
        for ([effect, level] in effects) {
            val color = effect.color
            val w = (level + 1).toLong()
            red += color.red * w; green += color.green * w; blue += color.blue * w; weight += w
        }
        if (weight == 0L) 0x385DC6 else ((red / weight).toInt() shl 16) or ((green / weight).toInt() shl 8) or (blue / weight).toInt()
    }

    private class HostPackUrl(val url: String?, val generation: Long)

    @Volatile
    private var cachedHash: Triple<Path, Long, String>? = null

    @Volatile
    private var cachedGlyphs: List<Glyph>? = null

    @Volatile
    private var cachedRegistries: Map<String, List<String>>? = null

    private val cacheGeneration = AtomicLong(0)

    @Volatile
    private var cachedHostPackUrl: HostPackUrl? = null

    /** Drops cached pack hash, glyphs, registries, and host pack URL metadata so a rebuilt pack is re-read on the next request. */
    fun invalidateCache() {
        cacheGeneration.incrementAndGet()
        cachedHash = null
        cachedGlyphs = null
        cachedRegistries = null
        cachedHostPackUrl = null
    }

    /** The pack file: the configured one, otherwise the first of the supported plugins that has one. */
    fun pack(): Path? {
        val configured = plugin.config.data.editor.pack
        if (configured.isNotBlank()) return Path.of(configured).takeIf { Files.isRegularFile(it) }
        val plugins = plugin.server.pluginsFolder.toPath()
        val candidates: List<Path> = [
            plugins.resolve("Nexo/pack/pack.zip"),
            plugins.resolve("Oraxen/pack/pack.zip"),
            plugins.resolve("ItemsAdder/output/generated.zip"),
            plugins.resolve("ItemsAdder/output/pack.zip"),
            plugins.resolve("ItemsAdder/data/resource_pack/generated.zip"),
        ]
        return candidates.firstOrNull { Files.isRegularFile(it) }
    }

    /**
     * SHA-256 hex digest of the local [pack] file (cached by path + mtime + size) so the browser can reuse cached
     * resource-pack chunks across `/xmenu edit` sessions without re-downloading unchanged packs through the relay.
     */
    fun packHash(): String? {
        val file = pack() ?: return null
        val stamp = runCatching { Files.getLastModifiedTime(file).toMillis() xor Files.size(file) }.getOrNull() ?: return null
        cachedHash?.let { if (it.first == file && it.second == stamp) return it.third }
        val digest = runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(file).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull() ?: return null
        cachedHash = Triple(file, stamp, digest)
        return digest
    }

    /**
     * Where the pack is hosted for the players, if it is: `editor.pack-url`, else what Nexo says it sends them (an S3 or LobFile address, its
     * own host or yours). The editor downloads from there, so a big pack does not have to go through this server.
     *
     * When [allowCached] is true (used by 4-second presence heartbeats), the resolved Nexo/ItemsAdder URL is cached until
     * [invalidateCache] is called on a pack reload, avoiding repeated S3 presigning and spurious reload storms.
     */
    fun packUrl(allowCached: Boolean = false): String? {
        val configured = plugin.config.data.editor.packUrl.trim()
        if (configured.isNotEmpty()) return configured.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val gen = cacheGeneration.get()
        if (allowCached) cachedHostPackUrl?.takeIf { it.generation == gen }?.let { return it.url }
        val resolved = when {
            plugin.server.pluginManager.isPluginEnabled("Nexo") ->
                NexoPackHost.url()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            plugin.server.pluginManager.isPluginEnabled("ItemsAdder") ->
                ItemsAdderHost.url()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            else -> null
        }
        if (cacheGeneration.get() == gen) cachedHostPackUrl = HostPackUrl(resolved, gen)
        return resolved
    }

    /** The glyphs the plugins define, as `{name, char, plugin}`. Cached until [invalidateCache]. */
    fun glyphs(): List<Glyph> {
        cachedGlyphs?.let { return it }
        val plugins = plugin.server.pluginsFolder.toPath()
        val found = mutableListOf<Glyph>()
        val glyphPlugins: List<String> = ["Nexo", "Oraxen"]
        for (name in glyphPlugins) {
            val folder = plugins.resolve("$name/glyphs")
            if (!Files.isDirectory(folder)) continue
            try {
                Files.walk(folder).use { files ->
                    files.filter { it.extension == "yml" }.forEach { file ->
                        try {
                            val yaml = YamlConfiguration.loadConfiguration(file.toFile())
                            for (key in yaml.getKeys(false)) {
                                val character = yaml.getString("$key.char")?.takeIf { it.isNotEmpty() }
                                    ?: yaml.getStringList("$key.chars").firstOrNull()?.takeIf { it.isNotEmpty() }
                                    ?: continue
                                val font = yaml.getString("$key.font")?.takeIf { it.isNotBlank() }
                                found += Glyph(key, character, name, font)
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
        }
        if (plugin.server.pluginManager.isPluginEnabled("ItemsAdder")) found += itemsAdder()
        cachedGlyphs = found
        return found
    }

    /** The ids of the font images a plugin's content files declare, `namespace:id`, found by [fontImageIds]. */
    private fun itemsAdder(): List<Glyph> {
        val contents = plugin.server.pluginsFolder.toPath().resolve("ItemsAdder/contents")
        if (!Files.isDirectory(contents)) return []
        val ids = runCatching {
            Files.walk(contents).use { files ->
                files.filter { it.extension == "yml" }.toList().flatMap { file ->
                    runCatching { fontImageIds(YamlConfiguration.loadConfiguration(file.toFile())) }.getOrDefault(emptyList())
                }
            }
        }.getOrDefault(emptyList())
        return ids.distinct().mapNotNull { id ->
            val text = ItemsAdderHost.glyph(id) ?: return@mapNotNull null
            Glyph(id, text, "ItemsAdder")
        }
    }

    /**
     * What the items in [materials] are: a custom item (`nexo:ruby`) is the item it is made of, its item model, and its custom model
     * data, which is how the pack tells them apart; any item says how much it wears (`maxDamage`, 0 for none), which the durability
     * bar needs. Built on the global region's thread, which owns no world, since the plugins that make the items were not written
     * for any other.
     */
    fun items(materials: List<String>): Map<String, ItemInfo> {
        val done = CompletableFuture<Map<String, ItemInfo>>()
        plugin.server.globalRegionScheduler.run(plugin) {
            try {
                done.complete(materials.mapNotNull { material ->
                    val prefix = material.substringBefore(':', "")
                    val source = plugin.registry.sources[prefix.lowercase()]
                    val stack = when {
                        source != null -> runCatching { source.item(material.substringAfter(':')) }.getOrNull()
                        // A vanilla item is only asked about for what the pack cannot say: how much it wears.
                        ':' !in material || prefix == "minecraft" -> Material.matchMaterial(material)?.takeIf { it.isItem && !it.isLegacy }?.let(::ItemStack)
                        else -> null
                    } ?: return@mapNotNull null
                    material to ItemInfo(
                        material = stack.type.key.key,
                        itemModel = (stack.getData(DataComponentTypes.ITEM_MODEL)?.asString()
                            ?: if (prefix.equals("itemsadder", true) || prefix.equals("ia", true)) ItemsAdderHost.model(material.substringAfter(':')) else null)
                            .takeIf { source != null },
                        customModelData = stack.getData(DataComponentTypes.CUSTOM_MODEL_DATA)?.floats()?.map { it.toDouble() },
                        maxDamage = stack.getData(DataComponentTypes.MAX_DAMAGE) ?: 0,
                    )
                }.toMap())
            } catch (t: Throwable) {
                if (t is VirtualMachineError) throw t
                done.completeExceptionally(t)
            }
        }
        return try {
            done.get(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

/** The font images a ItemsAdder content file declares, as `namespace:id`: the ids under `font_images`, in the `info.namespace` of the file. */
internal fun fontImageIds(yaml: ConfigurationSection): List<String> {
    val namespace = yaml.getString("info.namespace")?.takeIf { it.isNotBlank() } ?: return []
    val images = yaml.getConfigurationSection("font_images") ?: return []
    return images.getKeys(false).map { "$namespace:$it" }
}
