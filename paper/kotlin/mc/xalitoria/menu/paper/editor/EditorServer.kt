package mc.xalitoria.menu.paper.editor

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.config.MainConfig
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.fileSize

/**
 * The endpoint the web editor talks to, when `editor.enabled` is on. It is the JDK's own HTTP server, so nothing is added to
 * the plugin. Every call needs the token of a link from `/xmenu edit` and comes from the editor's site (or from the machine
 * itself, for development); the browser's cross-origin rules do the rest.
 *
 * ```
 * GET  /v1/info                  {plugin, version, owner, menus: [...], pack, catalogs: {type: {values: {name: example}, settings: {key: example}}}}
 * GET  /v1/menus/<name>          {name, menu: {...}}
 * PUT  /v1/menus/<name>          {menu: {...}}  ->  {problems: [...]}  or 422 {error}
 * POST /v1/menus/<name>/check    {menu: {...}}  ->  {problems: [...]}  or 422 {error}
 * GET  /v1/pack                  the resource pack, as a zip
 * GET  /v1/catalog               {vanilla: [...], custom: {prefix: [...]}}  every item a menu can use
 * GET  /v1/glyphs                {glyphs: [{name, char, plugin}]}
 * POST /v1/items                 {materials: [...]}  ->  {items: {material: {material, itemModel, customModelData, maxDamage}}}
 * POST /v1/colors               {potions: [{type, effects: [{type, amplifier}]}]}  ->  {colors: [rgb or null]}
 * POST /v1/elements              {catalog: {type, ...}, sort, descending}  ->  {elements: [{name, ..., index}], total}  what the catalog lists now, for the link's player
 * GET  /v1/skin?url=<address>    the skin png at a textures.minecraft.net address (the editor's browser cannot read it from there)
 * GET  /v1/game-file?name=font/unifont.zip   a zip of the game's font folder (the fallback font), fetched from Mojang once and kept
 * ```
 */
internal class EditorServer(private val plugin: XaliMenu, val sessions: EditorSessions, val pending: PendingEdits = PendingEdits()) {
    val menus = EditorMenus(plugin)
    val api = EditorApi(plugin, menus, pending)
    @Volatile
    private var server: HttpServer? = null
    @Volatile
    private var workers: ExecutorService? = null
    @Volatile
    private var watchdog: ScheduledExecutorService? = null

    /** Starts listening. @return null if it does, otherwise why it could not */
    fun start(): String? {
        val settings = plugin.config.data.editor
        var http: HttpServer? = null
        var pool: ThreadPoolExecutor? = null
        var timer: ScheduledExecutorService? = null
        return try {
            http = HttpServer.create(InetSocketAddress(settings.host, settings.port), 0)
            pool = ThreadPoolExecutor(
                2, 8, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(32),
                { task -> Thread(task, "XaliMenu-editor").also { it.isDaemon = true } },
            )
            timer = Executors.newSingleThreadScheduledExecutor { task ->
                Thread(task, "XaliMenu-editor-watchdog").also { it.isDaemon = true }
            }
            http.createContext("/v1") { exchange -> handle(exchange) }
            http.executor = pool
            // Publish fields before `http.start()` so incoming requests immediately see `watchdog` and `server`.
            workers = pool
            watchdog = timer
            server = http
            http.start()
            null
        } catch (e: Exception) {
            server = null
            watchdog = null
            workers = null
            try { http?.stop(0) } catch (_: Throwable) {}
            try { timer?.shutdownNow() } catch (_: Throwable) {}
            try { pool?.shutdownNow() } catch (_: Throwable) {}
            e.message ?: e::class.simpleName.orEmpty()
        }
    }

    fun stop() {
        server?.stop(0)
        server = null
        watchdog?.shutdownNow()
        watchdog = null
        workers?.shutdownNow()
        workers = null
        sessions.clear()
    }

    val running: Boolean get() = server != null

    // ---- one request

    private fun handle(exchange: HttpExchange) {
        try {
            val editorCfg = plugin.config.data.editor
            if (!allowedHost(exchange.requestHeaders.getFirst("Host"), editorCfg)) return reply(exchange, 403, error("Host header is not allowed"))
            val origin = exchange.requestHeaders.getFirst("Origin")
            exchange.responseHeaders.add("Access-Control-Expose-Headers", "Content-Range")
            if (origin != null && !allowed(origin)) return reply(exchange, 403, error("This site may not use the editor endpoint"))
            if (origin != null) {
                exchange.responseHeaders.add("Access-Control-Allow-Origin", origin)
                exchange.responseHeaders.add("Vary", "Origin")
            }
            if (exchange.requestMethod == "OPTIONS") {
                exchange.responseHeaders.add("Access-Control-Allow-Methods", "GET, PUT, POST, DELETE, OPTIONS")
                exchange.responseHeaders.add("Access-Control-Allow-Headers", "Authorization, Content-Type, Range, X-Editor-From")
                if (exchange.requestHeaders.getFirst("Access-Control-Request-Private-Network").equals("true", ignoreCase = true)) {
                    exchange.responseHeaders.add("Access-Control-Allow-Private-Network", "true")
                }
                exchange.responseHeaders.add("Access-Control-Max-Age", "600")
                return reply(exchange, 204, null)
            }
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val token = auth?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim()
            val session = sessions.session(token) ?: return reply(exchange, 401, error("The link has expired"))
            val declaredLength = exchange.requestHeaders.getFirst("Content-Length")?.trim()?.toLongOrNull()
            if (declaredLength != null && declaredLength > EditorApi.MAX_BODY) return reply(exchange, 413, error("The request is too big"))
            val bytes = when (val bodyRead = readBodyWithTimeout(exchange, EditorApi.MAX_BODY, BODY_READ_TIMEOUT_MS, watchdog)) {
                is BodyRead.Ok -> bodyRead.bytes
                BodyRead.TooLarge -> return reply(exchange, 413, error("The request is too big"))
                BodyRead.TimedOut -> return
            }
            val path = exchange.requestURI.path.removePrefix("/v1")
            val from = if (session.shared) EditorRelay.clean(exchange.requestHeaders.getFirst("X-Editor-From") ?: session.owner) else session.owner
            val forwardedFor = exchange.requestHeaders["X-Forwarded-For"]?.joinToString(",")
            val clientIp = EditorGuard.resolveClientIp(
                remoteIp = exchange.remoteAddress?.address?.hostAddress,
                cfConnectingIp = exchange.requestHeaders.getFirst("CF-Connecting-IP"),
                forwardedFor = forwardedFor,
                trustProxy = plugin.config.data.editor.trustProxy,
                trustCloudflare = plugin.config.data.editor.trustCloudflare,
            )
            val caller = EditorApi.Caller(
                owner = session.owner,
                shared = session.shared,
                from = from,
                readOnly = session.readOnly,
                autoReload = session.autoReload,
                initialMenu = session.initialMenu,
                ownerIp = session.ownerIp,
                ownerUuid = session.ownerUuid,
                clientIp = clientIp,
                sourceKey = clientIp ?: "direct:${session.owner}",
            )
            send(exchange, api.handle(EditorApi.Call(exchange.requestMethod, path, exchange.requestURI.rawQuery, bytes, exchange.requestHeaders.getFirst("Range")), caller))
        } catch (e: Exception) {
            plugin.logger.warning("The editor endpoint failed on ${exchange.requestURI}: $e")
            try { reply(exchange, 500, error("The server could not answer")) } catch (_: Throwable) {}
        } finally {
            exchange.close()
        }
    }

    private fun send(exchange: HttpExchange, reply: EditorApi.Reply) {
        exchange.responseHeaders.add("Content-Type", reply.type)
        reply.cache?.let { exchange.responseHeaders.add("Cache-Control", it) }
        for ((key, value) in reply.headers) exchange.responseHeaders.add(key, value)
        if (reply.file != null) {
            exchange.sendResponseHeaders(reply.status, reply.file.fileSize())
            Files.copy(reply.file, exchange.responseBody)
        } else if (reply.status == 204) {
            exchange.sendResponseHeaders(204, -1)
        } else {
            exchange.sendResponseHeaders(reply.status, reply.body.size.toLong())
            exchange.responseBody.write(reply.body)
        }
    }

    private fun reply(exchange: HttpExchange, status: Int, body: String?) {
        if (body == null) { exchange.sendResponseHeaders(status, -1); return }
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    private fun error(message: String) = Wire.write(ErrorReply(message))

    private fun effectivePort(uri: URI): Int = when {
        uri.port != -1 -> uri.port
        uri.scheme.equals("https", ignoreCase = true) -> 443
        uri.scheme.equals("http", ignoreCase = true) -> 80
        else -> -1
    }

    /** Rejects DNS rebinding against loopback listeners when `Host` does not match loopback or the configured public URL. */
    private fun allowedHost(hostHeader: String?, editorCfg: MainConfig.Editor): Boolean {
        val localBind = editorCfg.host.equals("localhost", ignoreCase = true) || EditorGuard.isLoopback(editorCfg.host)
        if (!localBind || editorCfg.trustProxy) return true
        val hostOnly = parseHostHeader(hostHeader) ?: return false
        if (hostOnly.equals("localhost", ignoreCase = true) || EditorGuard.isLoopback(hostOnly)) return true
        val pubHost = runCatching { URI(editorCfg.publicUrl.trim()).host }.getOrNull()
        return pubHost != null && hostOnly.equals(pubHost, ignoreCase = true)
    }

    /** The editor's site, and localhost (only when listening on loopback for local development); nothing else. */
    private fun allowed(origin: String): Boolean {
        val uri = runCatching { URI(origin) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
        if (scheme != "http" && scheme != "https") return false
        val editorCfg = plugin.config.data.editor
        val site = runCatching { URI(editorCfg.site) }.getOrNull()
        if (site != null && !site.scheme.isNullOrBlank() && !site.host.isNullOrBlank() &&
            scheme.equals(site.scheme, ignoreCase = true) &&
            host.equals(site.host, ignoreCase = true) &&
            effectivePort(uri) == effectivePort(site)
        ) {
            return true
        }
        val localBind = editorCfg.host.equals("localhost", ignoreCase = true) || EditorGuard.isLoopback(editorCfg.host)
        return localBind && scheme == "http" && host.lowercase() in setOf("localhost", "127.0.0.1")
    }

    /** Outcome of reading a bounded HTTP request body with a timeout. */
    internal sealed interface BodyRead {
        /** Body read completely into [bytes]. */
        class Ok(val bytes: ByteArray) : BodyRead

        /** Body exceeded the configured maximum byte limit. */
        data object TooLarge : BodyRead

        /** Reading the body exceeded the configured timeout. */
        data object TimedOut : BodyRead
    }

    companion object {
        internal const val BODY_READ_TIMEOUT_MS = 10_000L

        /**
         * Extracts the host part from an HTTP `Host` header (`host`, `host:port`, `[ipv6]`, `[ipv6]:port`), rejecting
         * trailing text after `]`, missing closing brackets, non-numeric/out-of-range ports, and whitespace/userinfo.
         */
        internal fun parseHostHeader(hostHeader: String?): String? {
            val raw = hostHeader?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (raw.any { it.isWhitespace() || it.isISOControl() || it == '/' || it == '@' || it == '#' || it == '?' }) return null
            if (raw.startsWith("[")) {
                val close = raw.indexOf(']')
                if (close <= 1) return null
                val host = raw.substring(1, close)
                val after = raw.substring(close + 1)
                if (after.isNotEmpty()) {
                    if (!after.startsWith(":") || !validPort(after.substring(1))) return null
                }
                return host.takeIf { EditorGuard.parseIp(it) != null }
            }
            if (']' in raw) return null
            val colon = raw.indexOf(':')
            if (colon < 0) return raw
            if (colon == 0 || raw.indexOf(':', colon + 1) >= 0) return null
            if (!validPort(raw.substring(colon + 1))) return null
            return raw.substring(0, colon)
        }

        private fun validPort(port: String): Boolean {
            if (port.isEmpty() || port.length > 5 || !port.all { it in '0'..'9' }) return false
            val value = port.toIntOrNull() ?: return false
            return value in 1..65535
        }

        /**
         * Reads the request body up to [maxBytes], closing [exchange] if reading takes longer than [timeoutMs] so
         * slow-body clients cannot tie up editor worker threads.
         */
        internal fun readBodyWithTimeout(
            exchange: HttpExchange,
            maxBytes: Int,
            timeoutMs: Long,
            timer: ScheduledExecutorService?,
        ): BodyRead {
            val timedOut = AtomicBoolean(false)
            val task = timer?.schedule({
                if (timedOut.compareAndSet(false, true)) try { exchange.close() } catch (_: Throwable) {}
            }, timeoutMs, TimeUnit.MILLISECONDS)
            return try {
                val bytes = exchange.requestBody.readNBytes(maxBytes + 1)
                if (timedOut.get()) BodyRead.TimedOut
                else if (bytes.size > maxBytes) BodyRead.TooLarge
                else BodyRead.Ok(bytes)
            } catch (e: Exception) {
                if (timedOut.get()) BodyRead.TimedOut else throw e
            } finally {
                task?.cancel(false)
            }
        }
    }
}
