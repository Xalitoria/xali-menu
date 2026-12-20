package mc.xalitoria.menu.paper.editor

import com.typesafe.config.ConfigObject
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.command.Permissions
import mc.xalitoria.menu.paper.config.MainConfig.DefaultBedrockMode
import mc.xalitoria.menu.paper.editor.EditorGuard.SaveDecision
import mc.xalitoria.menu.paper.runtime.clearTextCache
import org.bukkit.entity.Player
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The menu a path under `/menus` names, and whether it asks for `check`. A menu's id has `/` and `:` in it (`shop/deeper:more`), which the
 * request's path has already decoded, so the name is everything between `menus` and a last `check`; `menus/<id>` and `menus/<id>/check` are the two.
 */
internal fun menuRoute(path: List<String>): Pair<String, Boolean>? {
    if (path.size < 2 || path[0] != "menus") return null
    val check = path.size >= 3 && path.last() == "check"
    val name = path.subList(1, if (check) path.size - 1 else path.size).joinToString("/")
    return if (name.isEmpty()) null else name to check
}

/**
 * What the editor asks of the plugin, apart from how the question arrived: over the endpoint's HTTP, or through a relay. The routes
 * are listed at [EditorServer].
 *
 * A [Caller] that is [Caller.shared] came through a shared link, which anyone with the link can use. It reads what the editor reads, but
 * a save is not written: it is held in [PendingEdits] for an admin to look at and apply in game, or refused when the link is [Caller.readOnly].
 * Admin edit links also verify the caller's IP against [EditorGuard] upfront (`/v1/info`, `/v1/presence`) and again on save (`PUT /v1/menus/<name>`).
 */
internal class EditorApi(private val plugin: XaliMenu, val menus: EditorMenus, val pending: PendingEdits) {
    /** Told when an edit has been put on hold (shared link or IP mismatch), so that admins can be told. */
    var onHeld: (PendingEdits.Edit) -> Unit = {}

    /** Told when an admin saves a menu through the web editor (`owner`, `name`, `reloaded`, `problems`). */
    var onSaved: (String, String, Boolean, List<String>) -> Unit = { _, _, _, _ -> }

    private val elements = EditorElements(plugin)
    private val packs = ResourcePacks(plugin)
    private val gameFiles = GameFiles(plugin)
    val presence = EditorPresence()
    private val packRevision = AtomicLong(1)

    /** Drops cached pack metadata/text/item caches and bumps pack revision (used on `/xmenu reload`). */
    fun invalidatePackCache() {
        packs.invalidateCache()
        clearTextCache()
        plugin.items.clearCache()
        packRevision.incrementAndGet()
    }

    /** Bumps the resource-pack revision and drops cached hashes so active editor tabs automatically refresh their pack. */
    fun notifyPackUpdated(source: String) {
        packs.invalidateCache()
        clearTextCache()
        plugin.items.clearCache()
        val rev = packRevision.incrementAndGet()
        if (presence.activeCount() > 0) plugin.logger.info("$source reloaded its resource pack; notified active web-editor tabs (revision $rev).")
    }

    /** Who asks: the owner of the link, optional creator IP/UUID, the browser's client IP, and for a shared link the name given. */
    data class Caller(
        val owner: String,
        val shared: Boolean = false,
        val from: String = owner,
        val readOnly: Boolean = false,
        val autoReload: Boolean = false,
        val initialMenu: String? = null,
        val ownerIp: String? = null,
        val ownerUuid: UUID? = null,
        val clientIp: String? = null,
        val sourceKey: String? = clientIp,
        val viaRelay: Boolean = false,
    )

    /** A question: [path] is the part after `/v1`, with no query. */
    class Call(val method: String, val path: String, val query: String?, val body: ByteArray, val range: String? = null)

    /** The answer. A [file] is sent as it is instead of a [body]. */
    class Reply(
        val status: Int, val type: String, val body: ByteArray = ByteArray(0), val file: Path? = null, val cache: String? = null,
        /** Extra headers, such as `Content-Range` of a part of a file. */
        val headers: Map<String, String> = emptyMap(),
    )

    private inline fun <reified T> json(status: Int, value: T) = Reply(status, JSON, Wire.write(value).toByteArray(), cache = "no-store")

    private fun error(status: Int, message: String) = json(status, ErrorReply(message))

    /** The body of [call] as a [T], or null when it is not one. */
    private inline fun <reified T> body(call: Call): T? = Wire.read<T>(call.body.decodeToString())

    /** Server configuration exposed to the web editor so previews match `config.yml`. */
    private fun serverConfig(): ServerConfigInfo {
        val cfg = plugin.config.data
        val defaultMode = when (cfg.bedrock.defaultMode) {
            DefaultBedrockMode.INVENTORY -> "inventory"
            DefaultBedrockMode.TOUCH_FORM -> "touch-form"
            DefaultBedrockMode.ALWAYS_FORM -> "always-form"
        }
        return ServerConfigInfo(
            clickCooldown = cfg.clickCooldown,
            bedrock = BedrockConfigInfo(
                defaultMode = defaultMode,
                inputForms = cfg.bedrock.inputForms,
                clickFallback = cfg.bedrock.clickFallback,
                pocketInventoryOverlay = cfg.bedrock.pocketInventoryOverlay,
                stripPrivateUseTitle = cfg.bedrock.stripPrivateUseTitle,
                iconUrl = cfg.bedrock.iconUrl,
            ),
        )
    }

    private fun hasAdminPermission(player: Player): Boolean {
        if (runCatching { plugin.server.isOwnedByCurrentRegion(player) }.getOrDefault(false)) {
            return runCatching { player.hasPermission(Permissions.ADMIN) }.getOrDefault(false)
        }
        val result = CompletableFuture<Boolean>()
        val scheduled = runCatching {
            player.scheduler.run(plugin, {
                result.complete(runCatching { player.hasPermission(Permissions.ADMIN) }.getOrDefault(false))
            }, {
                result.complete(false)
            })
        }.getOrNull()
        if (scheduled == null) return runCatching { player.hasPermission(Permissions.ADMIN) }.getOrDefault(false)
        return runCatching { result.get(1L, TimeUnit.SECONDS) }.getOrDefault(false)
    }

    /** Evaluates the current save/IP authorization state for [who] (used upfront in `/info` & `/presence` and enforced on `PUT`). */
    private fun evaluateAccess(who: Caller): Pair<SaveDecision, Player?> {
        val matched = who.clientIp?.let { clientIp ->
            plugin.server.onlinePlayers.filter { player ->
                EditorGuard.ipsMatch(runCatching { player.address?.address?.hostAddress }.getOrNull(), clientIp)
            }.singleOrNull()
        }
        val ownerStillAllowed = who.ownerUuid?.let { uuid ->
            val player = plugin.server.getPlayer(uuid)
            player != null && hasAdminPermission(player)
        } ?: true
        val adminIps = ArrayList<String>()
        val nonAdminIps = ArrayList<String>()
        for (player in plugin.server.onlinePlayers) {
            val ip = runCatching { EditorGuard.normalizeIp(player.address?.address?.hostAddress) }.getOrNull() ?: continue
            if (hasAdminPermission(player)) adminIps.add(ip) else nonAdminIps.add(ip)
        }
        val ipSharedWithOtherPlayer = who.clientIp != null && plugin.server.onlinePlayers.any { player ->
            player.uniqueId != who.ownerUuid &&
                EditorGuard.ipsMatch(runCatching { player.address?.address?.hostAddress }.getOrNull(), who.clientIp)
        }
        val decision = EditorGuard.checkSave(
            policy = plugin.config.data.editor.verifyIp,
            shared = who.shared,
            readOnly = who.readOnly,
            ownerIp = who.ownerIp,
            ownerStillAllowed = ownerStillAllowed,
            clientIp = who.clientIp,
            onlineAdminIps = adminIps,
            onlineNonAdminIps = nonAdminIps,
            ipSharedWithOtherPlayer = ipSharedWithOtherPlayer,
            relayTrustIpDisabled = who.viaRelay && !plugin.config.data.editor.relay.trustIp,
        )
        return decision to matched
    }

    private fun accessStatus(who: Caller, decision: SaveDecision): Pair<Boolean, String?> = when (decision) {
        SaveDecision.Allow -> true to null
        SaveDecision.ReadOnly -> false to null
        SaveDecision.PermissionRevoked -> false to "${who.owner} must be online with ${Permissions.ADMIN} permission to save menus."
        is SaveDecision.Hold -> if (who.shared) {
            true to null
        } else {
            false to "IP check (${decision.reason}): your browser IP does not uniquely match an online admin in-game. Changes can still be edited and submitted, but saves will be held in /xmenu edits until approved in-game."
        }
    }

    fun handle(call: Call, who: Caller): Reply {
        val path = call.path.trim('/').split('/')
        val single = path.singleOrNull()
        val route = menuRoute(path)
        val method = call.method
        return when {
            single == "info" && method == "GET" -> {
                val [decision, matched] = evaluateAccess(who)
                val [ipVerified, ipNotice] = accessStatus(who, decision)
                val packFile = packs.pack()
                val packUrl = packs.packUrl()
                val catalogSettings = plugin.registry.catalogSettings
                val catalogs = plugin.registry.catalogInfo.mapValues { [name, values] -> CatalogInfo(values, catalogSettings[name].orEmpty()) }
                json(200, Info(
                    plugin = "XaliMenu", version = plugin.pluginMeta.version, owner = who.owner, shared = who.shared, readOnly = who.readOnly,
                    menus = menus.names(), pack = packFile != null || packUrl != null, catalogs = catalogs,
                    packSize = packFile?.let { runCatching { Files.size(it) }.getOrNull() }, packUrl = packUrl,
                    autoReload = who.autoReload, initialMenu = who.initialMenu, config = serverConfig(), packHash = packs.packHash(),
                    serverVersion = plugin.server.minecraftVersion, packRevision = packRevision.get(),
                    ipVerified = ipVerified, ipNotice = ipNotice, clientName = matched?.name,
                    itemProperties = plugin.registry.itemPropertyInfo,
                    actions = plugin.registry.externalActionNames.sorted(),
                    conditions = plugin.registry.externalConditionNames.sorted(),
                    activators = plugin.registry.activatorNames.sorted(),
                    completers = plugin.registry.completerNames.sorted(),
                ))
            }
            single == "presence" && method == "POST" -> {
                val request = body<PresenceRequest>(call) ?: return error(400, "Invalid presence heartbeat")
                val clientId = request.clientId ?: return error(400, "Missing clientId")
                val [decision, matched] = evaluateAccess(who)
                val [ipVerified, ipNotice] = accessStatus(who, decision)
                val displayName = matched?.name ?: request.name?.takeIf { it.isNotBlank() } ?: who.from.takeIf { who.shared && it != who.owner }
                val peers = presence.update(EditorPresence.Beat(
                    clientId = clientId,
                    name = displayName,
                    inGame = matched != null,
                    admin = matched?.let(::hasAdminPermission) ?: false,
                    menu = request.menu,
                    item = request.item,
                    slot = request.slot,
                    area = request.area,
                    tab = request.tab,
                ))
                val packFile = packs.pack()
                json(200, PresenceReply(
                    peers = peers,
                    packRevision = packRevision.get(),
                    packHash = packs.packHash(),
                    packSize = packFile?.let { runCatching { Files.size(it) }.getOrNull() },
                    packUrl = packs.packUrl(allowCached = true),
                    ipVerified = ipVerified,
                    ipNotice = ipNotice,
                    clientName = matched?.name,
                ))
            }
            single == "presence" && method == "DELETE" -> {
                presence.remove(parseQuery(call.query)?.get("clientId"))
                Reply(204, JSON)
            }
            route != null && !route.second && method == "GET" -> {
                val name = route.first
                when (val read = menus.readChecked(name)) {
                    is EditorMenus.ReadResult.Ok -> json(200, MenuReply(menus.resolve(name) ?: name, Wire.tree(read.menu)))
                    EditorMenus.ReadResult.NotFound -> error(404, "There is no menu '$name'")
                    is EditorMenus.ReadResult.Failed -> error(422, read.reason)
                }
            }
            route != null && !route.second && method == "PUT" -> {
                val name = route.first
                val menu = menuOf(call) ?: return error(400, "The request has no 'menu' object")
                val [decision, matched] = evaluateAccess(who)
                when (decision) {
                    SaveDecision.ReadOnly -> error(403, "This link is read-only")
                    SaveDecision.PermissionRevoked -> error(403, "${who.owner} no longer has permission to save menus")
                    is SaveDecision.Hold -> hold(name, menu, who, decision.reason, matched?.name)
                    SaveDecision.Allow -> when (val result = menus.save(name, menu, reload = who.autoReload)) {
                        is EditorMenus.Result.Refused -> error(422, result.reason)
                        is EditorMenus.Result.Ok -> {
                            val actor = matched?.name ?: who.owner
                            val byNote = if (actor != who.owner) "$actor (via ${who.owner}'s link)" else actor
                            log(byNote, if (result.reloaded) "saves and reloads menu '$name'" else "saves menu '$name' (pending reload)")
                            onSaved(actor, name, result.reloaded, result.problems)
                            json(200, Saved(result.problems, result.reloaded))
                        }
                    }
                }
            }
            route != null && route.second && method == "POST" -> {
                val menu = menuOf(call) ?: return error(400, "The request has no 'menu' object")
                when (val result = menus.check(route.first, menu)) {
                    is EditorMenus.Result.Ok -> json(200, Problems(result.problems))
                    is EditorMenus.Result.Refused -> error(422, result.reason)
                }
            }
            single == "pack" && method == "GET" -> {
                val file = packs.pack() ?: return error(404, "There is no resource pack")
                val size = runCatching { Files.size(file) }.getOrNull() ?: return error(404, "There is no resource pack")
                // A part of the pack, for a pack too big to send at once: the editor reads the directory of the zip and then only what it draws.
                val part = call.range?.let { byteRange(it, size) }
                if (call.range != null && part == null) return Reply(416, JSON, Wire.write(ErrorReply("That part is not in the pack")).toByteArray(), headers = mapOf("Content-Range" to "bytes */$size"))
                if (part == null) return Reply(200, "application/zip", file = file)
                val bytes = Files.newByteChannel(file).use { channel ->
                    channel.position(part.first)
                    ByteBuffer.allocate((part.last - part.first + 1).toInt()).also { while (it.hasRemaining() && channel.read(it) >= 0) { /* until full */ } }.array()
                }
                Reply(206, "application/zip", bytes, headers = mapOf("Content-Range" to "bytes ${part.first}-${part.last}/$size"))
            }
            single == "colors" && method == "POST" -> {
                val request = body<ColorsRequest>(call) ?: return error(400, "The request is not a list of potions")
                json(200, Colors(packs.potionColors(request.potions.take(200).map { it.type to it.custom() })))
            }
            single == "elements" && method == "POST" -> {
                if (who.shared || who.readOnly) return error(403, "Live catalog previews are only available on admin edit links")
                val [decision, _] = evaluateAccess(who)
                if (decision != SaveDecision.Allow) {
                    val msg = when (decision) {
                        SaveDecision.PermissionRevoked -> "${who.owner} no longer has permission to preview live catalogs"
                        is SaveDecision.Hold -> "Live catalog previews require a verified admin IP (${decision.reason})"
                        else -> "Live catalog previews are not allowed for this link"
                    }
                    return error(403, msg)
                }
                val request = body<ElementsRequest>(call)
                val catalog = request?.catalog ?: return error(400, "The request has no 'catalog' object")
                when (val result = elements.list(who.owner, Wire.config(catalog), request.sort, request.descending)) {
                    is EditorElements.Result.Ok -> json(200, ElementsReply(result.elements, result.total))
                    is EditorElements.Result.Refused -> error(422, result.reason)
                }
            }
            single == "catalog" && method == "GET" -> json(200, packs.catalog())
            single == "registries" && method == "GET" -> json(200, RegistriesReply(packs.registries()))
            single == "glyphs" && method == "GET" -> json(200, Glyphs(packs.glyphs()))
            single == "skin" && method == "GET" -> {
                val params = parseQuery(call.query) ?: return error(400, "Malformed query parameter")
                val address = params["url"] ?: params["player"]?.let { name ->
                    if (!PLAYER_NAME.matches(name)) return error(400, "Not a valid player name")
                    plugin.heads.skinUrl(name) ?: return error(404, "No skin found for '$name'")
                }
                val url = address?.let(::skinAddress) ?: return error(400, "Only skins on textures.minecraft.net can be fetched")
                val bytes = runCatching { Http.get(url, Duration.ofSeconds(8), MAX_SKIN) }.getOrNull()
                    ?: return error(404, "The skin could not be fetched")
                Reply(200, "image/png", bytes, cache = "max-age=86400")
            }
            single == "game-file" && method == "GET" -> {
                val params = parseQuery(call.query) ?: return error(400, "Malformed query parameter")
                val name = params["name"]
                if (name == null || !GameFiles.allowed(name)) return error(400, "Only the zip files of the game's font folder can be fetched")
                val file = gameFiles.file(name) ?: return error(404, "The file could not be fetched from Mojang")
                Reply(200, "application/zip", file = file, cache = "max-age=86400")
            }
            single == "items" && method == "POST" -> {
                val request = body<ItemsRequest>(call) ?: return error(400, "The request is not a list of materials")
                json(200, ItemsReply(packs.items(request.materials.take(500))))
            }
            else -> error(404, "Unknown request")
        }
    }

    /** Checks the menu and keeps it in [PendingEdits] for an admin; nothing is written to disk. */
    private fun hold(name: String, menu: ConfigObject, who: Caller, reason: String, matchedName: String?): Reply = when (val checked = menus.check(name, menu)) {
        is EditorMenus.Result.Refused -> error(422, checked.reason)
        is EditorMenus.Result.Ok -> {
            val scan = EditorGuard.scanPrivilegedActions(menu)
            if (!scan.scannedAll) {
                error(422, "Menu structure is too deeply nested or large to inspect for privileged actions")
            } else {
                val senderLabel = matchedName ?: who.from
                val edit = pending.add(
                    from = senderLabel,
                    name = name,
                    menu = menu,
                    problems = checked.problems,
                    clientIp = who.clientIp,
                    reason = reason,
                    privileged = scan.actions,
                    privilegedTotal = scan.totalFound,
                    privilegedTruncated = scan.truncated,
                    sourceKey = who.sourceKey,
                )
                val privNote = if (scan.totalFound > 0) " [${scan.totalFound} privileged action(s)]" else ""
                log(senderLabel, "held an edit of menu '$name' (#${edit.id}, $reason)$privNote")
                onHeld(edit)
                json(200, Held(checked.problems, held = true, id = edit.id, reason = reason))
            }
        }
    }

    private fun parseQuery(query: String?): Map<String, String>? {
        if (query.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (entry in query.split('&')) {
            val eq = entry.indexOf('=').takeIf { it > 0 } ?: continue
            val value = runCatching { URLDecoder.decode(entry.substring(eq + 1), Charsets.UTF_8) }.getOrNull() ?: return null
            result[entry.substring(0, eq)] = value
        }
        return result
    }

    /** The `menu` object of the request, or null if it is not there. */
    private fun menuOf(call: Call): ConfigObject? = body<MenuRequest>(call)?.menu?.let(Wire::config)

    private fun log(who: String, what: String) = plugin.logger.info("$who $what in the editor")

    companion object {
        /** The largest menu or request the editor may send. */
        const val MAX_BODY = 2 * 1024 * 1024
        private const val JSON = "application/json; charset=utf-8"
        private const val MAX_SKIN = 256 * 1024
        private val BYTE_RANGE = Regex("bytes=(\\d+)-(\\d*)")

        /** The most of a pack that one request returns; the editor asks again for the rest. */
        const val MAX_PART = 4 * 1024 * 1024

        /**
         * The bytes `bytes=<first>-<last>` asks for in a file of [size], with the end cut to the file and to [MAX_PART], or null when the header
         * is not one of that form or starts outside the file. `bytes=<first>-` goes to the end.
         */
        fun byteRange(header: String, size: Long): LongRange? {
            val match = BYTE_RANGE.matchEntire(header.trim()) ?: return null
            val first = match.groupValues[1].toLongOrNull() ?: return null
            val last = match.groupValues[2].toLongOrNull() ?: (size - 1)
            if (first >= size || last < first) return null
            return first..minOf(last, size - 1, first + MAX_PART - 1)
        }
        private val SKIN_PATH = Regex("/texture/[0-9a-f]{16,128}")
        val PLAYER_NAME = Regex("[A-Za-z0-9_]{1,16}")

        /**
         * The address to fetch for [text] if it is a skin on Mojang's texture server, as https, otherwise null. The endpoint fetches
         * for the editor, so it may fetch nothing but skins.
         */
        fun skinAddress(text: String): URI? {
            val uri = runCatching { URI(text.replaceFirst("http://", "https://")) }.getOrNull() ?: return null
            if (uri.scheme != "https" || uri.host != "textures.minecraft.net" || uri.port != -1 || uri.userInfo != null) return null
            if (uri.rawQuery != null || uri.rawFragment != null || !SKIN_PATH.matches(uri.rawPath)) return null
            return uri
        }
    }
}
