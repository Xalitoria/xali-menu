package mc.xalitoria.menu.paper.editor

import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigObject
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigSyntax
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the editor and the plugin say to each other, as classes: a request is read into one and a reply is written from one, so a misspelled key or a value of the
 * wrong kind is a compile error or a refused request and not a `null` found at run time. The field names are the editor's (`web/src/remote.js` and `relay.js`).
 * A menu itself is a tree the plugin reads with its own model, so it travels as a [JsonElement] and is turned into a config object where it is read.
 */
internal object Wire {
    /** Unknown keys of a request are ignored (a newer editor may send more), and every key of a reply is written, `null` included. */
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val JSON_PARSE = ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)

    inline fun <reified T> write(value: T): String = json.encodeToString(value)

    /** [text] read as a [T], or null when it is not one. */
    inline fun <reified T> read(text: String): T? = try { json.decodeFromString<T>(text) } catch (e: Exception) { null }

    /** A menu (or a part of one) as the config object the plugin reads it through (strict JSON: no HOCON includes or substitutions). */
    fun config(value: JsonObject): ConfigObject = ConfigFactory.parseString(value.toString(), JSON_PARSE).root()

    /** A config object as JSON, for the editor. */
    fun tree(config: ConfigObject): JsonElement = json.parseToJsonElement(config.render(ConfigRenderOptions.concise()))
}

// ---- replies of the endpoint

@Serializable internal data class ErrorReply(val error: String)

@Serializable internal data class Problems(val problems: List<String>)

/** The answer to saving a menu directly to disk: whether it was also reloaded live depends on the session's `--auto-reload` flag. */
@Serializable internal data class Saved(val problems: List<String>, val reloaded: Boolean)

/** The answer to a save that is kept for an admin in [PendingEdits] and not written directly (shared link or IP mismatch). */
@Serializable internal data class Held(val problems: List<String>, val held: Boolean, val id: Int, val reason: String? = null)

@Serializable internal data class CatalogInfo(val values: Map<String, String>, val settings: Map<String, String>)

/** Bedrock settings from the server's `config.yml`, so the editor preview matches what the server does. */
@Serializable internal data class BedrockConfigInfo(
    val defaultMode: String,
    val inputForms: Boolean,
    val clickFallback: Boolean,
    val pocketInventoryOverlay: Boolean,
    val stripPrivateUseTitle: Boolean,
    val iconUrl: String,
)

/** Relevant settings from the server's `config.yml`, sent to the editor in `/v1/info`. */
@Serializable internal data class ServerConfigInfo(
    val clickCooldown: Long,
    val bedrock: BedrockConfigInfo,
)

@Serializable internal data class Info(
    val plugin: String, val version: String, val owner: String, val shared: Boolean, val readOnly: Boolean, val menus: List<String>, val pack: Boolean,
    val catalogs: Map<String, CatalogInfo>, val packSize: Long?, val packUrl: String?,
    val autoReload: Boolean = false, val initialMenu: String? = null, val config: ServerConfigInfo? = null, val packHash: String? = null,
    val serverVersion: String? = null, val packRevision: Long = 0,
    val ipVerified: Boolean = true, val ipNotice: String? = null, val clientName: String? = null,
    /** The ids of the menus a plugin keeps: they are listed, not saved. */
    val readOnlyMenus: List<String> = emptyList(),
    val itemProperties: Map<String, Map<String, String>> = emptyMap(),
    val actions: List<String> = emptyList(),
    val conditions: List<String> = emptyList(),
    val activators: List<String> = emptyList(),
    val completers: List<String> = emptyList(),
)

/** Collaborator heartbeat sent by an open web-editor tab (`POST /v1/presence`). */
@Serializable internal data class PresenceRequest(
    val clientId: String? = null,
    val name: String? = null,
    val menu: String? = null,
    val item: String? = null,
    val slot: Int? = null,
    val area: String? = null,
    val tab: String? = null,
)

/** One collaborator active in the web editor, for Google Docs-style presence badges and slot/item highlights. */
@Serializable internal data class PeerInfo(
    val id: String,
    val name: String,
    val inGame: Boolean,
    val admin: Boolean,
    val color: String,
    val menu: String? = null,
    val item: String? = null,
    val slot: Int? = null,
    val area: String? = null,
    val tab: String? = null,
    val self: Boolean = false,
)

/** Reply to `POST /v1/presence`: active peers, live pack revision/hash (for Nexo/ItemsAdder reloads), and current IP verification state. */
@Serializable internal data class PresenceReply(
    val peers: List<PeerInfo>,
    val packRevision: Long,
    val packHash: String? = null,
    val packSize: Long? = null,
    val packUrl: String? = null,
    val ipVerified: Boolean = true,
    val ipNotice: String? = null,
    val clientName: String? = null,
)

@Serializable internal data class MenuReply(val name: String, val menu: JsonElement)

@Serializable internal data class Colors(val colors: List<Int?>)

@Serializable internal data class ElementsReply(val elements: List<Map<String, String>>, val total: Int)

/** The items of the game, and of each source that lists its own, by prefix. */
@Serializable internal data class ItemCatalog(val vanilla: List<String>, val custom: Map<String, List<String>>)

/** Live server registry keys (sounds, particles, enchantments, effects, entity types, ...). */
@Serializable internal data class RegistriesReply(val registries: Map<String, List<String>>)

@Serializable internal data class Glyph(val name: String, val char: String, val plugin: String, val font: String? = null)

@Serializable internal data class Glyphs(val glyphs: List<Glyph>)

/** What an item is, for the editor to draw it: the item it is made of, its item model, its custom model data, and how much it wears (0 for nothing). */
@Serializable internal data class ItemInfo(val material: String, val itemModel: String?, val customModelData: List<Double>?, val maxDamage: Int)

@Serializable internal data class ItemsReply(val items: Map<String, ItemInfo>)

// ---- requests of the editor

/** A save or a check of a menu. */
@Serializable internal data class MenuRequest(val menu: JsonObject? = null)

@Serializable internal data class EffectSpec(val type: String? = null, val amplifier: Int = 0)

@Serializable internal data class PotionSpec(val type: String? = null, val effects: List<EffectSpec> = []) {
    /** The effects that name a kind, as the pairs the colors are worked out from. */
    fun custom(): List<Pair<String, Int>> = effects.mapNotNull { effect -> effect.type?.let { it to effect.amplifier } }
}

@Serializable internal data class ColorsRequest(val potions: List<PotionSpec> = [])

@Serializable internal data class ElementsRequest(val catalog: JsonObject? = null, val sort: String? = null, val descending: Boolean = false)

@Serializable internal data class ItemsRequest(val materials: List<String> = [])

// ---- the relay

/** Request to open a session on the relay with a derived opaque [id] and [ttl] in seconds. */
@Serializable internal data class RelayCreateRequest(val ttl: Int, val id: String? = null)

/** What the relay says when a session is made. [ws] is true when the relay accepts Hibernatable WebSockets at `/s/<id>/ws`. */
@Serializable internal data class RelaySession(val id: String, val secret: String, val ws: Boolean = false)

/** One question the relay holds for the plugin: [data] is sealed, and base64url of a [RelayRequest] once opened. [fetch] asks the plugin to pull a large body over HTTP; [ip] is the browser's IP as seen by the relay. */
@Serializable internal data class RelayCall(val id: String? = null, val data: String? = null, val fetch: Boolean = false, val ip: String? = null)

/** One encrypted answer sent back over the plugin's WebSocket. */
@Serializable internal data class RelayWsAnswer(val id: String, val data: String)

@Serializable internal data class RelayRequest(
    val rid: String? = null, val t: Long? = null, val method: String? = null, val path: String? = null, val from: String? = null, val body: String? = null, val range: String? = null,
)

/** The answer to a [RelayRequest]; [body] is base64. */
@Serializable internal data class RelayReply(val rid: String, val status: Int, val type: String, val body: String)

// ---- Mojang's files

@Serializable internal data class VersionManifest(val versions: List<VersionEntry> = [])

@Serializable internal data class VersionEntry(val id: String, val url: String)

@Serializable internal data class VersionDescription(val assetIndex: AssetIndexRef? = null)

@Serializable internal data class AssetIndexRef(val url: String)

@Serializable internal data class AssetIndex(val objects: Map<String, AssetObject> = emptyMap())

@Serializable internal data class AssetObject(val hash: String)
