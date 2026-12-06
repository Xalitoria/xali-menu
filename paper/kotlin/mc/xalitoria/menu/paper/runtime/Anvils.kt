package mc.xalitoria.menu.paper.runtime

import mc.xalitoria.menu.paper.XaliMenu
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareAnvilEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MenuType
import org.bukkit.inventory.view.AnvilView
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The text input of a client without dialogs: an anvil whose rename field is the text field. It is a window of its own, not
 * the player's inventory: the paper in it is only there to be renamed, nothing in it can be taken, and whatever is left in
 * it when it closes is cleared rather than given back, so nothing of it can reach the player.
 */
class Anvils(private val plugin: XaliMenu) : Listener {
    private class Open(val view: AnvilView, val prompt: Prompt)

    private val open = ConcurrentHashMap<UUID, Open>()

    /** Whether [player] currently has a XaliMenu text-input anvil open. */
    fun hasOpen(player: Player): Boolean = open.containsKey(player.uniqueId)

    /** Whether [view] is an active XaliMenu text-input anvil. */
    fun isManaged(view: InventoryView): Boolean = of(view) != null

    /** Opens the anvil of [prompt] for its viewer. */
    fun show(prompt: Prompt) {
        val player = prompt.ctx.player
        if (!player.isOnline || player.isDead) return
        val view = MenuType.ANVIL.builder().title(prompt.ctx.component(prompt.title)).build(player)
        open.put(player.uniqueId, Open(view, prompt))?.let { clear(it.view) }
        view.setItem(INPUT, named(prompt.ctx.parse(prompt.initial).take(prompt.maxLength)))
        view.maximumRepairCost = 0
        player.openInventory(view)
        if (player.openInventory !== view) {
            open.remove(player.uniqueId)?.let { clear(it.view) }
            clear(view)
        }
    }

    /** Closes the anvil [player] has open for a prompt, if any; nothing in it is kept. */
    fun close(player: Player) {
        val shown = open.remove(player.uniqueId) ?: return
        clear(shown.view)
        if (player.openInventory === shown.view) player.closeInventory()
    }

    /** Clears and closes any remaining tracked anvil prompts on plugin disable. */
    fun closeAll() {
        for (id in open.keys.toList()) {
            val shown = open.remove(id) ?: continue
            runCatching { clear(shown.view) }
            runCatching {
                val player = shown.prompt.ctx.player
                if (player.openInventory === shown.view) player.closeInventory()
            }
        }
    }

    private fun clear(view: AnvilView) {
        view.setItem(INPUT, null)
        view.setItem(SECOND, null)
        view.setItem(RESULT, null)
    }

    /** The paper the player renames. It is marked so that one that ever got out of the anvil can be taken away again. */
    private fun named(text: String) = ItemStack(Material.PAPER).apply {
        editMeta {
            it.customName(Component.text(text))
            it.persistentDataContainer.set(MenuClicks.ANVIL_ITEM_MARK, PersistentDataType.BYTE, 1)
        }
    }

    private fun marked(stack: ItemStack?): Boolean = MenuClicks.isAnvilInputItem(stack)

    /**
     * Takes the papers of an anvil out of [player]'s hands: their inventory, cursor and ender chest. One gets there when a
     * window was cut off by the plugin or the server going away, and the player took it. Run on their own thread.
     */
    fun sweep(player: Player) {
        for (inventory in [player.inventory, player.enderChest]) {
            for (slot in 0 until inventory.size) if (marked(inventory.getItem(slot))) inventory.setItem(slot, null)
        }
        if (marked(player.itemOnCursor)) player.setItemOnCursor(null)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) = sweep(event.player)

    /**
     * Whichever anvil closes, its papers are looked for and the client's inventory is resynced a tick later: a window of
     * an instance of the plugin that has gone (a reload) returns its paper to the player when it closes, and a 1.13–1.21.5
     * ViaVersion client pressing Escape right after clicking the paper can otherwise keep a ghost copy.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onAnvilClosed(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        if (event.inventory.type == InventoryType.ANVIL) {
            player.scheduler.runDelayed(plugin, {
                if (!player.isOnline) return@runDelayed
                sweep(player)
                player.updateInventory()
            }, null, 1)
        }
    }

    /** A paper that is thrown away, or picked up, is gone. */
    @EventHandler
    fun onDrop(event: PlayerDropItemEvent) {
        if (marked(event.itemDrop.itemStack)) event.itemDrop.remove()
    }

    @EventHandler
    fun onPickup(event: EntityPickupItemEvent) {
        if (marked(event.item.itemStack)) {
            event.isCancelled = true
            event.item.remove()
        }
    }

    private fun of(view: InventoryView): Open? = (view.player as? Player)?.let { open[it.uniqueId] }?.takeIf { it.view === view }

    /** What the player typed: the anvil's result always shows it, so it can be taken however the item was named. */
    @EventHandler
    fun onPrepare(event: PrepareAnvilEvent) {
        val shown = of(event.view) ?: return
        event.result = named(shown.view.renameText.orEmpty())
        shown.view.repairCost = 0
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onClick(event: InventoryClickEvent) {
        val shown = of(event.view)
        if (shown == null) {
            if (MenuClicks.hasMarkedInClick(event)) {
                event.isCancelled = true
                (event.whoClicked as? Player)?.let { player ->
                    player.scheduler.runDelayed(plugin, { if (player.isOnline) { sweep(player); player.updateInventory() } }, null, 1)
                }
            }
            return
        }
        // Nothing is taken, put in or carried over, whichever inventory the click was in; only the result slot counts.
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        val creative = player.gameMode == org.bukkit.GameMode.CREATIVE
        val legacy = Clients.isLegacyInventoryClient(player)
        val preHashed = Clients.isPreHashedClickClient(player)
        val bedrock = Clients.isBedrock(player)
        if (MenuClicks.needsResyncAfterCancel(event.click, creative, legacy, bedrock, preHashed)) {
            player.scheduler.runDelayed(plugin, { if (player.isOnline) { sweep(player); player.updateInventory() } }, null, 1)
        }
        if (!player.isOnline || player.isDead) {
            close(player)
            return
        }
        if (event.rawSlot != RESULT || event.clickedInventory !== event.view.topInventory || event.click !in MenuClicks.HANDLED_CLICKS) return
        val reply = shown.view.renameText.orEmpty()
        val verdict = plugin.inputs.submit(shown.prompt, reply)
        if (verdict.retry) plugin.inputs.reject(shown.prompt, verdict)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onClickMonitor(event: InventoryClickEvent) {
        if (event.isCancelled || of(event.view) == null) return
        val player = event.whoClicked as? Player ?: return
        plugin.logger.warning("Another plugin un-cancelled a ${event.click} click in an XaliMenu anvil prompt for ${player.name}; resyncing inventory.")
        player.scheduler.runDelayed(plugin, { if (player.isOnline) { sweep(player); player.updateInventory() } }, null, 1)
    }

    /** Stops creative-mode clients from cloning or placing marked anvil-input papers into their inventory. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onCreative(event: InventoryCreativeEvent) {
        val inAnvil = of(event.view) != null
        val hasMarked = marked(event.cursor) || marked(event.currentItem)
        if (!inAnvil && !hasMarked) return
        event.isCancelled = true
        if (marked(event.cursor)) event.cursor = ItemStack.empty()
        (event.whoClicked as? Player)?.let { player ->
            player.scheduler.runDelayed(plugin, { if (player.isOnline) { sweep(player); player.updateInventory() } }, null, 1)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDrag(event: InventoryDragEvent) {
        val inAnvil = of(event.view) != null
        val hasMarked = marked(event.oldCursor) || marked(event.cursor)
        if (!inAnvil && !hasMarked) return
        event.isCancelled = true
        (event.whoClicked as? Player)?.let { player ->
            player.scheduler.runDelayed(plugin, { if (player.isOnline) { sweep(player); player.updateInventory() } }, null, 1)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onDragMonitor(event: InventoryDragEvent) {
        if (event.isCancelled || of(event.view) == null) return
        val player = event.whoClicked as? Player ?: return
        plugin.logger.warning("Another plugin un-cancelled an inventory drag in an XaliMenu anvil prompt for ${player.name}; resyncing inventory.")
        player.scheduler.runDelayed(plugin, { if (player.isOnline) { sweep(player); player.updateInventory() } }, null, 1)
    }

    /** Leaving the anvil without taking the result cancels the prompt. */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onClose(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        val shown = of(event.view) ?: return
        open.remove(player.uniqueId, shown)
        clear(shown.view)
        val nonUserClose = event.reason == InventoryCloseEvent.Reason.DISCONNECT ||
            event.reason == InventoryCloseEvent.Reason.DEATH ||
            event.reason == InventoryCloseEvent.Reason.UNLOADED ||
            event.reason == InventoryCloseEvent.Reason.CANT_USE
        if (nonUserClose || !player.isOnline || !player.isConnected || player.isDead) {
            plugin.inputs.cancel(player)
        } else {
            plugin.inputs.expire(shown.prompt, deferred = true)
        }
    }

    private companion object {
        const val INPUT = 0
        const val SECOND = 1
        const val RESULT = 2
    }
}
