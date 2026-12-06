package mc.xalitoria.menu.paper.screen

import mc.xalitoria.menu.paper.XaliMenu
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** The index in a window of [slot] of a player's inventory (0 to 8 the hotbar, 9 to 35 the rows above it), when the window's own slots are [top]. */
fun windowIndex(top: Int, slot: Int): Int = top + if (slot >= 9) slot - 9 else 27 + slot

/**
 * What a menu shows in the bottom rows of one player's window, in place of the player's own items. Read on the network threads (which rewrite the
 * packets that carry the window's items) and set on the player's own thread, hence the volatile fields, each replaced as a whole.
 */
class Overlay(val top: Int) {
    /** The id the client gives the window, once known; [UNBOUND] until the packet that opens it has gone by. */
    @Volatile
    var windowId = UNBOUND

    /** Last container state id sent by the server for this window, echoed on incremental `SET_SLOT` packets. */
    @Volatile
    var stateId = 0

    /** What goes in each slot of the player's inventory, as the stacks of the server. */
    @Volatile
    var items: Map<Int, ItemStack> = emptyMap()

    /** The same, as the packets of the library in use carry them, by index in the window. */
    @Volatile
    var packed: Map<Int, Any> = emptyMap()

    /** Replaces the items of [contents], the list a packet carries for the window, by those of the overlay. */
    @Suppress("UNCHECKED_CAST")
    fun <T> rewrite(contents: MutableList<T>) {
        for (entry in packed) if (entry.key < contents.size) contents[entry.key] = entry.value as T
    }

    /** The replacement for the item of [index] in the window, if the overlay has one. */
    @Suppress("UNCHECKED_CAST")
    fun <T> replacement(index: Int): T? = packed[index] as T?

    /**
     * Handles an unexpected `OPEN_WINDOW` for [openedWindowId] while this overlay is already bound.
     * Paper's `InventoryView.setTitle` resends `OPEN_WINDOW` with the same id to update a dynamic title, so only a
     * different window id means another screen replaced the overlay's menu.
     */
    fun onOtherWindowOpened(openedWindowId: Int) {
        if (windowId != openedWindowId) windowId = UNBOUND
    }

    companion object {
        const val UNBOUND = -1
    }
}

/** What a library that can rewrite the packets of a window does: PacketEvents or ProtocolLib. */
interface ScreenBackend {
    val name: String

    /** The form in which the library's packets carry [stack]. */
    fun pack(stack: ItemStack): Any

    /** Sends a single `SET_SLOT` packet directly when supported; returns false to fall back to `updateInventory()`. */
    fun sendSlot(player: Player, windowId: Int, stateId: Int, slot: Int, packed: Any): Boolean = false

    /** Stops listening. */
    fun stop()
}

/**
 * Lets a menu draw in the bottom rows of its window, the player's own inventory, without touching that inventory. The window's contents are what the
 * server sends the client, so the packets that carry them are rewritten on the way out: the server's inventory keeps what the player has, and nothing
 * the menu draws can be lost, taken or duplicated, since it only ever exists in a packet. Which library does it is [backend]; with none, nothing is drawn.
 */
class Screens(private val plugin: XaliMenu) {
    @Volatile
    private var backend: ScreenBackend? = null

    /** Overlays of menus that are opening, until the packet that opens their window says which window it is. */
    private val pending = ConcurrentHashMap<UUID, Overlay>()
    private val bound = ConcurrentHashMap<UUID, Overlay>()
    private val failed = AtomicBoolean(false)
    private var warned = false

    val available: Boolean get() = backend != null

    /** The name of the library in use, or null. */
    val name: String? get() = backend?.name

    /** Picks the library: PacketEvents when it is enabled, else ProtocolLib. */
    fun start() {
        val plugins = plugin.server.pluginManager
        backend = try {
            when {
                plugins.isPluginEnabled("packetevents") -> PacketEventsBackend(plugin, this)
                plugins.isPluginEnabled("ProtocolLib") -> ProtocolLibBackend(plugin, this)
                else -> null
            }
        } catch (e: Throwable) {
            plugin.logger.warning("Drawing in the player's inventory is not available: ${e.message ?: e::class.simpleName}")
            null
        }
    }

    fun stop() {
        backend?.stop()
        backend = null
        pending.clear()
        bound.clear()
        failed.set(false)
    }

    /**
     * Disables [source] cleanly after a runtime packet-rewrite error (for example, an outdated ProtocolLib build on a
     * newer Minecraft release such as 26.3), logging one actionable warning instead of throwing on every packet.
     */
    fun backendFailed(source: ScreenBackend, error: Throwable) {
        if (!failed.compareAndSet(false, true)) return
        if (backend === source) backend = null
        pending.clear()
        bound.clear()
        runCatching { source.stop() }
        val detail = generateSequence(error) { it.cause }.last().let { it.message ?: it::class.simpleName }
        plugin.logger.warning(
            "${source.name} failed to rewrite inventory packets on Minecraft ${plugin.server.minecraftVersion} ($detail); " +
                "disabling player-inventory overlays. Update ${source.name} or install PacketEvents.",
        )
    }

    /** Says once that a menu wants to draw in the inventory and nothing can. */
    fun unavailable(menu: String) {
        if (warned) return
        warned = true
        plugin.logger.warning("Menu '$menu' draws in the player's inventory, which needs PacketEvents or ProtocolLib: install one of them, or the rows are left as they are.")
    }

    /** Whether [player] currently has a bound or pending inventory overlay. */
    fun hasOverlay(player: Player): Boolean = hasPendingOrBound(player.uniqueId)

    /** Fast O(1) guard for Netty packet threads before decoding WINDOW_ITEMS / SET_SLOT packets. */
    fun hasBound(id: UUID): Boolean = bound.isNotEmpty() && bound.containsKey(id)

    /** Fast O(1) guard for Netty packet threads before decoding OPEN_WINDOW packets. */
    fun hasPendingOrBound(id: UUID): Boolean =
        (pending.isNotEmpty() && pending.containsKey(id)) || (bound.isNotEmpty() && bound.containsKey(id))

    /** The menu of [player] is about to open a window of [top] slots of its own: its overlay is ready for the packet that opens it. */
    fun expect(player: Player, top: Int) {
        bound.remove(player.uniqueId)
        pending[player.uniqueId] = Overlay(top)
    }

    /** Shows [items] (by slot of the player's inventory) in the rows of the window; nothing at all for an empty map. */
    fun show(player: Player, items: Map<Int, ItemStack>) {
        val backend = backend ?: return
        val overlay = pending[player.uniqueId] ?: bound[player.uniqueId] ?: return
        val prevItems = overlay.items
        val prevPacked = overlay.packed
        val nextPacked = HashMap<Int, Any>(items.size * 2)
        val dirtySlots = ArrayList<Pair<Int, Any>>()
        var removedAny = false
        for (entry in items) {
            val idx = windowIndex(overlay.top, entry.key)
            val prevStack = prevItems[entry.key]
            val reused = if (prevStack != null && prevStack == entry.value) prevPacked[idx] else null
            val packed = reused ?: backend.pack(entry.value).also { dirtySlots.add(idx to it) }
            nextPacked[idx] = packed
        }
        if (prevItems.isNotEmpty() && prevItems.keys.any { it !in items }) removedAny = true
        overlay.items = items
        overlay.packed = nextPacked
        val wid = overlay.windowId
        // A window the client has is updated incrementally via SET_SLOT when only overlay items changed (none removed).
        if (wid != Overlay.UNBOUND) {
            if (!removedAny && dirtySlots.isNotEmpty()) {
                val stateId = overlay.stateId
                var allSent = true
                for ([idx, packed] in dirtySlots) {
                    if (!backend.sendSlot(player, wid, stateId, idx, packed)) {
                        allSent = false
                        break
                    }
                }
                if (!allSent) player.updateInventory()
            } else if (removedAny) {
                player.updateInventory()
            }
        }
    }

    /** Updates one already-shown overlay [slot] in place without repacking other slots or resending the full window. */
    fun showSlot(player: Player, slot: Int, stack: ItemStack) {
        val backend = backend ?: return
        val overlay = pending[player.uniqueId] ?: bound[player.uniqueId] ?: return
        val idx = windowIndex(overlay.top, slot)
        val packed = backend.pack(stack)
        val nextItems = HashMap(overlay.items).apply { put(slot, stack) }
        val nextPacked = HashMap(overlay.packed).apply { put(idx, packed) }
        overlay.items = nextItems
        overlay.packed = nextPacked
        val wid = overlay.windowId
        if (wid != Overlay.UNBOUND && !backend.sendSlot(player, wid, overlay.stateId, idx, packed)) {
            player.updateInventory()
        }
    }

    /**
     * The player's menu is gone. [resync] sends the inventory again once the window has gone: the client keeps what a window was told about
     * the slots of the inventory, so without it the hotbar would show the menu's items until the next change.
     */
    fun end(player: Player, resync: Boolean = true) {
        val had = bound.remove(player.uniqueId) != null || pending.remove(player.uniqueId) != null
        if (had && resync) player.scheduler.runDelayed(plugin, { if (player.isOnline) player.updateInventory() }, null, 1)
    }

    // ---- what the libraries call, from the network threads

    /** A window is opened for [id]'s player: it is the one of the pending menu, or some other window, which the overlay no longer applies to. */
    fun opened(id: UUID, windowId: Int) {
        val own = pending[id]
        if (own != null) {
            own.windowId = windowId
            bound[id] = own
            pending.remove(id, own)
        } else {
            bound[id]?.onOtherWindowOpened(windowId)
        }
    }

    /** The overlay that applies to the window [windowId] of [id]'s player, if there is one. */
    fun overlay(id: UUID, windowId: Int): Overlay? = bound[id]?.takeIf { it.windowId == windowId && it.packed.isNotEmpty() }
}
