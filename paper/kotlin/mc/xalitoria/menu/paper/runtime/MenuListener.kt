package mc.xalitoria.menu.paper.runtime

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.bedrock.BedrockPlanner
import mc.xalitoria.menu.paper.bedrock.ClickChoice
import mc.xalitoria.menu.paper.command.OpenCommands
import net.xalitoria.menu.model.Item
import org.bukkit.GameMode
import org.bukkit.block.Crafter
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.enchantment.PrepareItemEnchantEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.BrewEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.FurnaceBurnEvent
import org.bukkit.event.inventory.FurnaceSmeltEvent
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareAnvilEvent
import org.bukkit.event.inventory.PrepareGrindstoneEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.inventory.PrepareSmithingEvent
import org.bukkit.event.inventory.SmithItemEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent
import org.bukkit.inventory.BeaconInventory
import org.bukkit.inventory.CartographyInventory
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.LoomInventory
import org.bukkit.inventory.MerchantInventory
import org.bukkit.inventory.StonecutterInventory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Bukkit event listener routing inventory clicks, close/quit cleanup, and world/chat/swap-hand activators into [XaliMenu]. */
class MenuListener(private val plugin: XaliMenu) : Listener {
    /** Players who already have a next-tick inventory resync scheduled, preventing packet-flood amplification. */
    private val resyncPending = ConcurrentHashMap<UUID, Boolean>()

    /** Schedules at most one next-tick `player.updateInventory()` (and optional display-item sweep) per player. */
    private fun scheduleResync(player: Player, sweep: Boolean = false) {
        val id = player.uniqueId
        var alreadyScheduled = false
        resyncPending.compute(id) { _, existing ->
            if (existing != null) {
                alreadyScheduled = true
                existing || sweep
            } else {
                sweep
            }
        }
        if (alreadyScheduled) return
        val scheduled = player.scheduler.runDelayed(plugin, {
            val shouldSweep = resyncPending.remove(id) ?: false
            if (!player.isOnline) return@runDelayed
            if (shouldSweep || player.gameMode == GameMode.CREATIVE) MenuClicks.sweepDisplayItems(player)
            player.updateInventory()
        }, { resyncPending.remove(id) }, 1)
        if (scheduled == null) resyncPending.remove(id)
    }

    /**
     * Bedrock Pocket UI (mobile) has no visible cursor: Geyser executes taps as a synchronous same-tick `ClickPlan`.
     * If a partial or rejected deposit leaves items on the server-side cursor after that tick, return them to the
     * player's inventory so they are never stranded on an invisible cursor.
     */
    private fun schedulePocketCursorReturn(player: Player, view: MenuView) {
        if (!view.profile.isPocket) return
        player.scheduler.run(plugin, {
            if (!player.isOnline || plugin.menus.view(player) !== view) return@run
            val leftover = player.itemOnCursor
            if (leftover.isEmpty) return@run
            val copy = leftover.clone()
            player.setItemOnCursor(null)
            for (drop in player.inventory.addItem(copy).values) player.world.dropItemNaturally(player.location, drop)
            player.updateInventory()
        }, null)
    }

    private fun isDepositPassThrough(view: MenuView, top: Boolean, click: ClickType, action: InventoryAction): Boolean =
        !top && !view.drawsInventory && click in OFFERING && action in MenuClicks.BOTTOM_DEPOSIT_ACTIONS && view.hasAcceptors()

    // HIGHEST, so that a plugin that un-cancels a click at a lower priority cannot let a vanilla move happen in a menu.
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onClick(event: InventoryClickEvent) {
        if (plugin.anvils.isManaged(event.view)) return
        val fallback = event.inventory.getHolder(false) as? DialogFallbacks.FallbackHolder
        if (fallback != null) {
            event.isCancelled = true
            (event.whoClicked as? Player)?.let { player ->
                if (MenuClicks.needsResyncAfterCancel(
                        click = event.click,
                        creative = player.gameMode == GameMode.CREATIVE,
                        legacyClient = Clients.isLegacyInventoryClient(player),
                        bedrock = Clients.isBedrock(player),
                        preHashedClient = Clients.isPreHashedClickClient(player),
                    )
                ) {
                    scheduleResync(player, sweep = player.gameMode == GameMode.CREATIVE)
                }
            }
            plugin.dialogFallbacks.handleClick(event, fallback)
            return
        }
        val view = event.inventory.getHolder(false) as? MenuView
        if (view == null) {
            // Even outside a menu, never allow a leaked menu display or anvil-input stack to be moved (including via number key or offhand swap).
            if (MenuClicks.hasMarkedInClick(event)) {
                event.isCancelled = true
                (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
            }
            return
        }
        // Nothing moves in or out of a menu, whichever inventory the click was in (shift-click would carry items over).
        val resultBefore = event.result
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        val top = event.clickedInventory === event.inventory
        val creative = player.gameMode == GameMode.CREATIVE
        val legacy = Clients.isLegacyInventoryClient(player)
        val preHashed = Clients.isPreHashedClickClient(player)
        val bedrock = view.profile.isBedrock
        // The rows of the player's own inventory are the menu's too when it draws in them.
        if (!top && event.clickedInventory !== player.inventory) {
            if (MenuClicks.needsResyncAfterCancel(event.click, creative, legacy, bedrock, preHashed)) scheduleResync(player, sweep = creative)
            return
        }
        if (player.uniqueId != view.player.uniqueId) {
            scheduleResync(player, sweep = creative)
            return
        }
        // Dead or disconnected players must never run menu clicks or deposit pass-throughs (prevents death-tick races).
        if (!player.isOnline || player.isDead) {
            scheduleResync(player, sweep = true)
            player.scheduler.run(plugin, {
                if (player.isOnline && player.openInventory.topInventory === view.inventory) player.closeInventory()
            }, null)
            return
        }
        // The file may have been read again since the window was opened, or the view is already closing/replaced:
        // nothing (including deposit pass-through) may run on a stale window.
        if (!plugin.menus.isCurrent(view)) {
            scheduleResync(player, sweep = creative)
            player.scheduler.run(plugin, {
                if (player.isOnline && player.openInventory.topInventory === view.inventory) player.closeInventory()
            }, null)
            return
        }
        // With a slot that takes the cursor's item, picking an item up and putting it down in the player's own inventory is
        // left alone: it only moves things within it, and it is how an item gets to the cursor. Nothing else is.
        if (isDepositPassThrough(view, top, event.click, event.action)) {
            if (MenuClicks.hasMarkedInClick(event)) {
                scheduleResync(player, sweep = true)
                return
            }
            // Left as it was when it came, so what another plugin cancelled stays cancelled.
            event.result = resultBefore
            schedulePocketCursorReturn(player, view)
            return
        }

        if (MenuClicks.needsResyncAfterCancel(event.click, creative, legacy, bedrock, preHashed)) scheduleResync(player, sweep = creative)

        if (!plugin.menus.allowClick(player)) return

        // A slot that takes an item: the one on the cursor, or the one shift-clicked in the player's inventory. Whatever is
        // offered is looked up on the server, and nothing leaves the player until the slot's actions have run.
        if (top) {
            val accept = view.itemAt(event.slot)?.accept
            if (accept != null && !view.drawsInventory && event.click in OFFERING && !player.itemOnCursor.isEmpty) {
                if (MenuClicks.isMenuDisplayItem(player.itemOnCursor)) {
                    scheduleResync(player, sweep = true)
                    return
                }
                if (!view.stillShows(event.slot)) return view.draw()
                plugin.deposits.offer(accept, CursorOffer(player), view.contextAt(event.slot))
                schedulePocketCursorReturn(player, view)
                scheduleResync(player, sweep = creative)
                return
            }
        } else if (event.click.isShiftClick && !view.drawsInventory && event.slot in 0..35 && view.hasAcceptors()) {
            val offer = SlotOffer(player, event.slot)
            if (offer.stack() == null) return
            val taker = view.acceptors().firstOrNull { plugin.deposits.fits(it.first.accept!!, offer, it.second) }
            if (taker != null) {
                plugin.deposits.offer(taker.first.accept!!, offer, taker.second)
                scheduleResync(player, sweep = creative)
            } else {
                view.draw()
            }
            return
        }

        // Only the 5 schema button clicks activate handlers; double-click, hotbar swap, drop, offhand and creative clicks stay cancelled.
        if (event.click !in MenuClicks.HANDLED_CLICKS) return

        val item = (if (top) view.itemAt(event.slot) else view.inventoryItemAt(event.slot)) ?: return
        // What the button's `view` depends on may have changed since it was drawn: then it is drawn again instead of run.
        if (!(if (top) view.stillShows(event.slot) else view.stillShowsInventory(event.slot))) return view.draw()
        val ctx = if (top) view.contextAt(event.slot) else view.ctx
        val bedrockCfg = plugin.config.data.bedrock
        val actionPicker = view.menu.bedrock?.actionPicker ?: true
        val choices: List<ClickChoice> = if (view.profile.isBedrock && bedrockCfg.clickFallback) BedrockPlanner.choicesFor(item) else []

        val candidates = view.candidatesAt(top, event.slot)
        // Touch, controller and Pocket UI players cannot right-click or shift-click easily; offer a choice form when an item has multiple click handlers.
        if (view.profile.prefersForm && bedrockCfg.clickFallback && actionPicker && choices.size > 1 && plugin.bedrockForms.available) {
            openBedrockPicker(player, view, item, ctx, choices, candidates)
            return
        }

        val handler = MenuClicks.resolveHandler(item.click, event.click) ?: run {
            if (!view.profile.isBedrock || !bedrockCfg.clickFallback || choices.isEmpty()) return
            if (choices.size > 1 && actionPicker && plugin.bedrockForms.available) {
                openBedrockPicker(player, view, item, ctx, choices, candidates)
                return
            }
            choices.first().handler
        }
        if (!handler.require.passes(ctx, run = true)) return
        plugin.actions.run(handler.actions, ctx)
    }

    /** Stops creative-mode clients from spawning or keeping cloned copies of menu display items. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onCreative(event: InventoryCreativeEvent) {
        val holder = event.inventory.getHolder(false)
        val inMenu = holder is MenuView || holder is DialogFallbacks.FallbackHolder
        val marked = MenuClicks.isMenuDisplayItem(event.cursor) || MenuClicks.isMenuDisplayItem(event.currentItem)
        if (!inMenu && !marked) return
        event.isCancelled = true
        if (MenuClicks.isMenuDisplayItem(event.cursor)) event.cursor = ItemStack.empty()
        (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
    }

    /** Detects if another plugin un-cancelled a menu click outside the deposit pass-through and resyncs/sweeps immediately. */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onClickMonitor(event: InventoryClickEvent) {
        if (event.isCancelled) return
        val holder = event.inventory.getHolder(false)
        val player = event.whoClicked as? Player ?: return
        when (holder) {
            is DialogFallbacks.FallbackHolder -> {
                plugin.logger.warning("Another plugin un-cancelled a ${event.click} click in menu '${holder.name}' for ${player.name}; resyncing inventory.")
                scheduleResync(player, sweep = true)
            }
            is MenuView -> {
                val top = event.clickedInventory === event.inventory
                if (isDepositPassThrough(holder, top, event.click, event.action)) return
                plugin.logger.warning("Another plugin un-cancelled a ${event.click} click in menu '${holder.name}' for ${player.name}; resyncing inventory.")
                scheduleResync(player, sweep = true)
            }
        }
    }

    /** Closes [view] first, then sends the Bedrock action picker 2 ticks later so Geyser finishes closing the chest screen before the form arrives. */
    private fun openBedrockPicker(
        player: Player,
        view: MenuView,
        item: Item,
        ctx: Context,
        choices: List<ClickChoice>,
        candidates: List<Pair<String, Item>>?,
    ) {
        view.closing = true
        val token = plugin.menus.nextOpenToken(player)
        player.scheduler.run(plugin, {
            if (!player.isOnline || !plugin.menus.isCurrentToken(player, token)) return@run
            if (plugin.menus.view(player) !== view) return@run
            player.closeInventory()
            player.scheduler.runDelayed(plugin, {
                if (!player.isOnline || !plugin.menus.isCurrentToken(player, token)) return@runDelayed
                if (plugin.menus.view(player) != null || plugin.bedrockForms.session(player) != null) return@runDelayed
                if (plugin.menus.menu(view.name)?.menu != view.menu) return@runDelayed
                plugin.bedrockForms.showActionPicker(player, item, ctx, choices, candidates)
            }, null, 2)
        }, null)
    }

    private companion object {
        /** The clicks that put the cursor's item down. */
        val OFFERING = setOf(ClickType.LEFT, ClickType.RIGHT)
        val NON_USER_CLOSE_REASONS = setOf(
            InventoryCloseEvent.Reason.DISCONNECT,
            InventoryCloseEvent.Reason.DEATH,
            InventoryCloseEvent.Reason.UNLOADED,
            InventoryCloseEvent.Reason.CANT_USE,
        )
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDrag(event: InventoryDragEvent) {
        val holder = event.inventory.getHolder(false)
        val inMenu = holder is MenuView || holder is DialogFallbacks.FallbackHolder
        val marked = MenuClicks.isMenuDisplayItem(event.oldCursor) || MenuClicks.isMenuDisplayItem(event.cursor)
        if (!inMenu && !marked) return
        event.isCancelled = true
        (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = marked || it.gameMode == GameMode.CREATIVE) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onDragMonitor(event: InventoryDragEvent) {
        if (event.isCancelled) return
        val holder = event.inventory.getHolder(false)
        val name = when (holder) {
            is MenuView -> holder.name
            is DialogFallbacks.FallbackHolder -> holder.name
            else -> return
        }
        val player = event.whoClicked as? Player ?: return
        plugin.logger.warning("Another plugin un-cancelled an inventory drag in menu '$name' for ${player.name}; resyncing inventory.")
        scheduleResync(player, sweep = true)
    }

    /** Recipe-book auto-fill moves items without firing InventoryClickEvent; block it while any menu is open. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onRecipeBookClick(event: PlayerRecipeBookClickEvent) {
        if (plugin.menus.view(event.player) == null && plugin.dialogFallbacks.session(event.player) == null) return
        event.isCancelled = true
        scheduleResync(event.player)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareCraft(event: PrepareItemCraftEvent) {
        if (event.inventory.getHolder(false) is MenuView || event.inventory.matrix.any(MenuClicks::isMenuDisplayItem)) event.inventory.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onCraft(event: CraftItemEvent) {
        if (event.inventory.getHolder(false) !is MenuView &&
            !event.inventory.matrix.any(MenuClicks::isMenuDisplayItem) &&
            !MenuClicks.isMenuDisplayItem(event.currentItem)
        ) return
        event.isCancelled = true
        (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCrafterCraft(event: CrafterCraftEvent) {
        if (MenuClicks.isMenuDisplayItem(event.result)) {
            event.isCancelled = true
            return
        }
        val crafter = event.block.getState(false) as? Crafter ?: return
        if (crafter.inventory.contents.any(MenuClicks::isMenuDisplayItem)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareAnvil(event: PrepareAnvilEvent) {
        if (plugin.anvils.isManaged(event.view)) return
        if (event.inventory.getHolder(false) is MenuView || event.inventory.contents.any(MenuClicks::isMenuDisplayItem)) event.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareSmithing(event: PrepareSmithingEvent) {
        if (event.inventory.getHolder(false) is MenuView || event.inventory.contents.any(MenuClicks::isMenuDisplayItem)) event.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onSmith(event: SmithItemEvent) {
        if (event.inventory.getHolder(false) !is MenuView && !event.inventory.contents.any(MenuClicks::isMenuDisplayItem)) return
        event.isCancelled = true
        (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareGrindstone(event: PrepareGrindstoneEvent) {
        if (event.inventory.getHolder(false) is MenuView || event.inventory.contents.any(MenuClicks::isMenuDisplayItem)) event.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareEnchant(event: PrepareItemEnchantEvent) {
        if (event.inventory.getHolder(false) is MenuView || plugin.menus.view(event.enchanter) != null || MenuClicks.isMenuDisplayItem(event.item)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onEnchant(event: EnchantItemEvent) {
        if (event.inventory.getHolder(false) !is MenuView && plugin.menus.view(event.enchanter) == null && !MenuClicks.isMenuDisplayItem(event.item)) return
        event.isCancelled = true
        scheduleResync(event.enchanter, sweep = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onTakeLecternBook(event: PlayerTakeLecternBookEvent) {
        if (plugin.menus.view(event.player) == null && !MenuClicks.isMenuDisplayItem(event.book)) return
        event.isCancelled = true
        scheduleResync(event.player, sweep = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDispense(event: BlockDispenseEvent) {
        if (MenuClicks.isMenuDisplayItem(event.item)) event.isCancelled = true
    }

    /** Stops leaked menu display or anvil-input blocks from being placed in the world (where placing strips PDC). */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onBlockPlace(event: BlockPlaceEvent) {
        if (!MenuClicks.isMenuDisplayItem(event.itemInHand)) return
        event.isCancelled = true
        scheduleResync(event.player, sweep = true)
    }

    /** Stops leaked menu display or anvil-input items from being used (pearls, buckets, spawn eggs, consumables, etc.). */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInteract(event: PlayerInteractEvent) {
        if (!MenuClicks.isMenuDisplayItem(event.item)) return
        event.isCancelled = true
        scheduleResync(event.player, sweep = true)
    }

    /** Stops leaked menu display or anvil-input items from being placed into item frames or handed to entities. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        val held = if (event.hand == EquipmentSlot.OFF_HAND) event.player.inventory.itemInOffHand else event.player.inventory.itemInMainHand
        if (!MenuClicks.isMenuDisplayItem(held)) return
        event.isCancelled = true
        scheduleResync(event.player, sweep = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onArmorStandManipulate(event: PlayerArmorStandManipulateEvent) {
        if (!MenuClicks.isMenuDisplayItem(event.playerItem) && !MenuClicks.isMenuDisplayItem(event.armorStandItem)) return
        event.isCancelled = true
        scheduleResync(event.player, sweep = true)
    }

    /**
     * Blocks out-of-band hand swaps while any menu or anvil prompt is open (vanilla clients cannot send world F-swap
     * inside a container; modified or desynced clients do), and blocks swapping leaked marked items.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) {
        val marked = MenuClicks.isMenuDisplayItem(event.mainHandItem) || MenuClicks.isMenuDisplayItem(event.offHandItem)
        val inMenu = plugin.menus.view(event.player) != null ||
            plugin.dialogFallbacks.session(event.player) != null ||
            plugin.anvils.hasOpen(event.player)
        if (!marked && !inMenu) return
        event.isCancelled = true
        scheduleResync(event.player, sweep = marked)
    }

    /** Strips any marked display/anvil items from death drops and closes open menus/prompts so death-tick clicks cannot run. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDeath(event: PlayerDeathEvent) {
        event.drops.removeIf { MenuClicks.isMenuDisplayItem(it) }
        val player = event.entity
        MenuClicks.sweepDisplayItems(player)
        plugin.menus.detachAndClose(player)
        plugin.inputs.cancel(player)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDrop(event: PlayerDropItemEvent) {
        if (MenuClicks.isMenuDisplayItem(event.itemDrop.itemStack)) {
            event.itemDrop.remove()
            scheduleResync(event.player, sweep = true)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPickup(event: EntityPickupItemEvent) {
        if (MenuClicks.isMenuDisplayItem(event.item.itemStack)) {
            event.isCancelled = true
            event.item.remove()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onHopperPickup(event: InventoryPickupItemEvent) {
        if (MenuClicks.isMenuDisplayItem(event.item.itemStack)) {
            event.isCancelled = true
            event.item.remove()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onItemMerge(event: ItemMergeEvent) {
        if (MenuClicks.isMenuDisplayItem(event.entity.itemStack) || MenuClicks.isMenuDisplayItem(event.target.itemStack)) {
            event.isCancelled = true
            if (MenuClicks.isMenuDisplayItem(event.entity.itemStack)) event.entity.remove()
            if (MenuClicks.isMenuDisplayItem(event.target.itemStack)) event.target.remove()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryMove(event: InventoryMoveItemEvent) {
        if (MenuClicks.isMenuDisplayItem(event.item)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurnaceSmelt(event: FurnaceSmeltEvent) {
        if (MenuClicks.isMenuDisplayItem(event.source)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurnaceBurn(event: FurnaceBurnEvent) {
        if (MenuClicks.isMenuDisplayItem(event.fuel)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBrew(event: BrewEvent) {
        if (event.contents.contents.any(MenuClicks::isMenuDisplayItem)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onConsume(event: PlayerItemConsumeEvent) {
        if (!MenuClicks.isMenuDisplayItem(event.item)) return
        event.isCancelled = true
        scheduleResync(event.player, sweep = true)
    }

    /** Blocks taking unmarked outputs from workstations when a leaked display item sits in an input slot, and blocks beacon consumption. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onWorkstationClick(event: InventoryClickEvent) {
        val top = event.view.topInventory
        val isResultWorkstation = top is MerchantInventory || top is StonecutterInventory || top is CartographyInventory || top is LoomInventory
        if (isResultWorkstation && event.slotType == InventoryType.SlotType.RESULT) {
            if (top.contents.any(MenuClicks::isMenuDisplayItem)) {
                event.isCancelled = true
                (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
            }
            return
        }
        if (top is BeaconInventory && (top.contents.any(MenuClicks::isMenuDisplayItem) || MenuClicks.hasMarkedInClick(event))) {
            event.isCancelled = true
            (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
        }
    }

    @EventHandler
    fun onClose(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        val fallback = event.inventory.getHolder(false) as? DialogFallbacks.FallbackHolder
        if (fallback != null) {
            plugin.dialogFallbacks.handleClose(player, fallback)
            if (player.isOnline && player.isConnected) scheduleResync(player, sweep = true)
            return
        }
        val view = event.inventory.getHolder(false) as? MenuView ?: return
        val nonUserClose = event.reason in NON_USER_CLOSE_REASONS
        plugin.menus.closed(player, view, runCloseActions = !nonUserClose)
        if (!nonUserClose && player.isOnline && player.isConnected) {
            // Resync on the next tick to repair any ghost item from a click right before Escape and sweep leaked display stacks.
            scheduleResync(player, sweep = true)
        }
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        MenuClicks.sweepDisplayItems(event.player)
        plugin.heads.remember(event.player)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        resyncPending.remove(event.player.uniqueId)
        plugin.heads.remember(event.player)
        plugin.menus.left(event.player)
    }

    /**
     * Opens a menu for commands that cannot be registered as commands (multi-word labels or `register = false`), and
     * for single-word menu commands that were loaded after startup (e.g. from an extension whose plugin enabled later
     * or via `/xmenu extensions reload`) and therefore were not registered with Brigadier.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onCommand(event: PlayerCommandPreprocessEvent) {
        val typed = event.message.removePrefix("/").trim()
        val lower = typed.lowercase()
        val match = plugin.menus.commandsToIntercept(OpenCommands.registered).entries
            .filter { lower == it.key || lower.startsWith("${it.key} ") }
            .maxByOrNull { it.key.length } ?: return
        event.isCancelled = true
        val args = typed.substring(match.key.length).trim().split(' ').filter { it.isNotEmpty() }
        plugin.menus.open(event.player, match.value, args)
    }
}
