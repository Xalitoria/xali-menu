package mc.xalitoria.menu.paper.runtime

import net.xalitoria.menu.Variable
import net.xalitoria.menu.model.Clicks
import net.xalitoria.menu.model.Handler
import org.bukkit.NamespacedKey
import org.bukkit.block.Container
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import java.math.BigDecimal

/**
 * Pure click-routing, resync and item-marking rules that harden menus against duplication, action replay and
 * ViaVersion/ViaBackwards (1.13–26.3) desyncs. Kept server-free where possible so every rule has unit tests.
 */
object MenuClicks {
    /** Persistent-data marker stamped only onto stacks displayed inside a menu window or packet overlay, never onto real rewards. */
    val MENU_ITEM_MARK = NamespacedKey("xalimenu", "menu_item")

    /** Persistent-data marker stamped onto the temporary paper used by anvil text-input prompts. */
    val ANVIL_ITEM_MARK = NamespacedKey("xalimenu", "anvil_input")

    /**
     * Click types that represent intentional button presses in the menu schema. Other gestures (`DOUBLE_CLICK`,
     * `NUMBER_KEY`, `DROP`, `CONTROL_DROP`, `SWAP_OFFHAND`, `CREATIVE`, border clicks, `UNKNOWN`) stay cancelled
     * and never trigger `click.any`, preventing double-click action replays and stray hotbar/drop activations.
     */
    val HANDLED_CLICKS: Set<ClickType> = setOf(
        ClickType.LEFT,
        ClickType.RIGHT,
        ClickType.SHIFT_LEFT,
        ClickType.SHIFT_RIGHT,
        ClickType.MIDDLE,
    )

    /** Click types that are prone to leaving client-side ghost items or stale cursor/offhand state after cancellation. */
    val RESYNC_CLICKS: Set<ClickType> = setOf(
        ClickType.NUMBER_KEY,
        ClickType.SWAP_OFFHAND,
        ClickType.DROP,
        ClickType.CONTROL_DROP,
        ClickType.DOUBLE_CLICK,
        ClickType.CREATIVE,
        ClickType.MIDDLE,
        ClickType.UNKNOWN,
    )

    /**
     * Bottom-inventory-only [InventoryAction]s allowed through in menus with `accept` slots so players can pick up
     * and arrange their own items to place on the cursor. Cross-inventory actions (`MOVE_TO_OTHER_INVENTORY`,
     * `COLLECT_TO_CURSOR`, `HOTBAR_SWAP`, `CLONE_STACK`, `DROP_*`, `UNKNOWN`) are never permitted through.
     */
    val BOTTOM_DEPOSIT_ACTIONS: Set<InventoryAction> = setOf(
        InventoryAction.NOTHING,
        InventoryAction.PICKUP_ALL,
        InventoryAction.PICKUP_SOME,
        InventoryAction.PICKUP_HALF,
        InventoryAction.PICKUP_ONE,
        InventoryAction.PLACE_ALL,
        InventoryAction.PLACE_SOME,
        InventoryAction.PLACE_ONE,
        InventoryAction.SWAP_WITH_CURSOR,
        InventoryAction.PICKUP_FROM_BUNDLE,
        InventoryAction.PICKUP_ALL_INTO_BUNDLE,
        InventoryAction.PICKUP_SOME_INTO_BUNDLE,
        InventoryAction.PLACE_FROM_BUNDLE,
        InventoryAction.PLACE_ALL_INTO_BUNDLE,
        InventoryAction.PLACE_SOME_INTO_BUNDLE,
    )

    /** Storage-only container type names with no vanilla recipe, crafting, repair or result-slot logic. */
    val SAFE_CONTAINER_TYPES: Set<String> = setOf(
        "CHEST",
        "HOPPER",
        "DISPENSER",
        "DROPPER",
        "SHULKER_BOX",
        "BARREL",
    )

    /** Whether [typeName] names a plain storage container without vanilla recipe or result-slot logic. */
    fun isSafeContainerType(typeName: String): Boolean = typeName.trim().uppercase() in SAFE_CONTAINER_TYPES

    /** Resolves the handler for [click] on [clicks], returning null for non-button click types so `any` cannot replay on double-click or stray keys. */
    fun resolveHandler(clicks: Clicks, click: ClickType): Handler? = when (click) {
        ClickType.LEFT -> clicks.left ?: clicks.any
        ClickType.RIGHT -> clicks.right ?: clicks.any
        ClickType.SHIFT_LEFT -> clicks.shiftLeft ?: clicks.any
        ClickType.SHIFT_RIGHT -> clicks.shiftRight ?: clicks.any
        ClickType.MIDDLE -> clicks.middle ?: clicks.any
        else -> null
    }

    /**
     * Whether a cancelled click should trigger a debounced next-tick `player.updateInventory()` resync:
     * always for legacy (< 1.17) and pre-hashed (< 1.21.5) ViaVersion/ViaBackwards clients (1.13–1.21.4),
     * always for Bedrock/Geyser clients (whose translated inventory transactions can leave ghost items),
     * always in creative mode, and for swap/drop/double-click/unknown gestures on any version.
     */
    fun needsResyncAfterCancel(
        click: ClickType,
        creative: Boolean,
        legacyClient: Boolean,
        bedrock: Boolean = false,
        preHashedClient: Boolean = false,
    ): Boolean = legacyClient || preHashedClient || bedrock || creative || click in RESYNC_CLICKS

    /** Parses [text] as a strictly positive whole number (> 0), or null if invalid, zero or negative. */
    fun positiveInt(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it > 0 }

    /**
     * Parses [text] as a strictly positive plain decimal (> 0), rejecting scientific notation (`1e-500`, `1e9999999`)
     * and values whose `Double` representation underflows to zero or overflows to infinity.
     */
    fun positiveDecimal(text: String): BigDecimal? = Variable.parseNumber(text)?.takeIf {
        it.signum() > 0 && it.toDouble().let { d -> d.isFinite() && d > 0.0 }
    }

    /** Parses [text] as a non-negative plain decimal (>= 0), rejecting scientific notation and non-finite magnitudes. */
    fun nonNegativeDecimal(text: String): BigDecimal? = Variable.parseNumber(text)?.takeIf {
        it.signum() >= 0 && it.toDouble().isFinite()
    }

    /** Parses [text] as a finite non-negative number (>= 0), or null if invalid, NaN, infinite or negative. */
    fun nonNegativeDouble(text: String): Double? = text.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

    /** Marks [stack] as a menu display item so creative clones or leaked stacks are recognized and swept. */
    fun markDisplayItem(stack: ItemStack): ItemStack {
        if (!stack.isEmpty) {
            stack.editMeta { it.persistentDataContainer.set(MENU_ITEM_MARK, PersistentDataType.BYTE, 1) }
        }
        return stack
    }

    /** Whether [stack] carries the anvil-input prompt marker directly. */
    fun isAnvilInputItem(stack: ItemStack?): Boolean =
        stack != null && !stack.isEmpty && stack.hasItemMeta() &&
            stack.itemMeta.persistentDataContainer.has(ANVIL_ITEM_MARK, PersistentDataType.BYTE)

    /**
     * Whether [stack] carries a XaliMenu display or anvil-input marker, or is a container (bundle or shulker/chest
     * block-state item) holding a marked stack nested inside it.
     */
    fun isMenuDisplayItem(stack: ItemStack?): Boolean = containsMarkedItem(stack, depth = 0)

    private fun containsMarkedItem(stack: ItemStack?, depth: Int): Boolean {
        if (stack == null || stack.isEmpty || depth > 4 || !stack.hasItemMeta()) return false
        val meta = stack.itemMeta ?: return false
        val pdc = meta.persistentDataContainer
        if (pdc.has(MENU_ITEM_MARK, PersistentDataType.BYTE) || pdc.has(ANVIL_ITEM_MARK, PersistentDataType.BYTE)) return true
        if (meta is BundleMeta && meta.hasItems()) {
            if (meta.items.any { containsMarkedItem(it, depth + 1) }) return true
        }
        if (meta is BlockStateMeta && meta.hasBlockState()) {
            val state = runCatching { meta.blockState }.getOrNull()
            if (state is Container && state.inventory.contents.any { containsMarkedItem(it, depth + 1) }) return true
        }
        return false
    }

    /**
     * Whether any stack touched by [event] — clicked slot, cursor, number-key hotbar slot, or offhand on an offhand
     * swap — is a marked menu display or anvil-input item.
     */
    fun hasMarkedInClick(event: InventoryClickEvent): Boolean {
        if (isMenuDisplayItem(event.currentItem) || isMenuDisplayItem(event.cursor)) return true
        val player = event.whoClicked as? Player ?: return false
        val hotbar = event.hotbarButton
        if (hotbar in 0..8 && isMenuDisplayItem(player.inventory.getItem(hotbar))) return true
        if (event.click == ClickType.SWAP_OFFHAND && isMenuDisplayItem(player.inventory.itemInOffHand)) return true
        return false
    }

    /** Removes any marked menu display or anvil-input stacks from [player]'s inventory, ender chest and cursor. @return how many slots were cleared */
    fun sweepDisplayItems(player: Player): Int {
        var removed = 0
        for (inventory in listOf(player.inventory, player.enderChest)) {
            for (slot in 0 until inventory.size) {
                if (isMenuDisplayItem(inventory.getItem(slot))) {
                    inventory.setItem(slot, null)
                    removed++
                }
            }
        }
        if (isMenuDisplayItem(player.itemOnCursor)) {
            player.setItemOnCursor(null)
            removed++
        }
        return removed
    }
}
