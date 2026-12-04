import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.action.Effects
import mc.xalitoria.menu.paper.runtime.Clients
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.MenuClicks
import net.xalitoria.menu.Action
import net.xalitoria.menu.ActionsAborted
import net.xalitoria.menu.model.Clicks
import net.xalitoria.menu.model.Handler
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import java.lang.reflect.Proxy
import java.math.BigDecimal
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pure anti-duplication and legacy-client resync rules (DUPLICATION.md F1–F8). */
class ClickHardening {
    private val originalVersionOf = Clients.versionOf

    @AfterTest
    fun restoreClients() {
        Clients.versionOf = originalVersionOf
    }

    private fun proxyPlayer(): Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getName" -> "Tester"
                else -> null
            }
        } as Player

    private val noopHost = object : Host {
        override fun run(actions: List<Action>, ctx: Context) = Unit
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    @Test
    fun clickAnyOnlyMatchesTheFiveButtonClicksAndNeverDoubleClickOrStrayKeys() {
        val anyHandler = Handler(actions = listOf(Actions.Close))
        val leftHandler = Handler(actions = listOf(Actions.Refresh))
        val clicks = Clicks(any = anyHandler, left = leftHandler)

        // The five schema button clicks resolve cleanly.
        assertSame(leftHandler, MenuClicks.resolveHandler(clicks, ClickType.LEFT))
        for (button in listOf(ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.MIDDLE)) {
            assertSame(anyHandler, MenuClicks.resolveHandler(clicks, button), "button $button should fall back to any")
        }

        // Non-button click types (double-click, number keys, drops, offhand, creative, border, unknown) never trigger any.
        for (click in ClickType.entries) {
            if (click in MenuClicks.HANDLED_CLICKS) {
                assertNotNull(MenuClicks.resolveHandler(clicks, click), "handled click $click")
            } else {
                assertNull(MenuClicks.resolveHandler(clicks, click), "non-button click $click must not trigger click.any")
            }
        }
    }

    @Test
    fun resyncPolicyCoversLegacyClientsCreativeModeAndSwapDropDoubleClicks() {
        // Pre-1.17 legacy clients (1.8.9..1.16.5 via ViaVersion) resync on every cancelled click.
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.LEFT, creative = false, legacyClient = true))
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.RIGHT, creative = false, legacyClient = true))
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.SHIFT_LEFT, creative = false, legacyClient = true))

        // Bedrock/Geyser clients resync on every cancelled click to clear translated inventory ghosts.
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.LEFT, creative = false, legacyClient = false, bedrock = true))
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.RIGHT, creative = false, legacyClient = false, bedrock = true))
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.SHIFT_LEFT, creative = false, legacyClient = false, bedrock = true))

        // Creative mode resyncs on every cancelled click.
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.LEFT, creative = true, legacyClient = false))
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.MIDDLE, creative = true, legacyClient = false))

        // Pre-1.21.5 ViaBackwards clients (1.13..1.21.4) also resync on every cancelled click to avoid HashedStack/component ghosts.
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.LEFT, creative = false, legacyClient = false, preHashedClient = true))
        assertTrue(MenuClicks.needsResyncAfterCancel(ClickType.SHIFT_LEFT, creative = false, legacyClient = false, preHashedClient = true))

        // Modern survival clients skip redundant resyncs on plain left/right/shift clicks, but resync on swaps, drops and double-clicks.
        assertFalse(MenuClicks.needsResyncAfterCancel(ClickType.LEFT, creative = false, legacyClient = false))
        assertFalse(MenuClicks.needsResyncAfterCancel(ClickType.RIGHT, creative = false, legacyClient = false))
        assertFalse(MenuClicks.needsResyncAfterCancel(ClickType.SHIFT_LEFT, creative = false, legacyClient = false))
        for (risky in listOf(ClickType.NUMBER_KEY, ClickType.SWAP_OFFHAND, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.DOUBLE_CLICK, ClickType.CREATIVE, ClickType.MIDDLE, ClickType.UNKNOWN)) {
            assertTrue(MenuClicks.needsResyncAfterCancel(risky, creative = false, legacyClient = false), "expected resync for $risky")
        }
    }

    @Test
    fun legacyAndPreHashedClientDetectionCovers113Through263Bands() {
        val player = proxyPlayer()
        Clients.versionOf = { 393 } // 1.13 (oldest supported ViaBackwards version)
        assertTrue(Clients.isLegacyInventoryClient(player))
        assertTrue(Clients.isPreHashedClickClient(player))
        Clients.versionOf = { 754 } // 1.16.5
        assertTrue(Clients.isLegacyInventoryClient(player))
        assertTrue(Clients.isPreHashedClickClient(player))
        Clients.versionOf = { 755 } // 1.17
        assertFalse(Clients.isLegacyInventoryClient(player))
        assertTrue(Clients.isPreHashedClickClient(player))
        Clients.versionOf = { 769 } // 1.21.4 (last full-stack click protocol)
        assertFalse(Clients.isLegacyInventoryClient(player))
        assertTrue(Clients.isPreHashedClickClient(player))
        Clients.versionOf = { 770 } // 1.21.5 (first HashedStack click protocol)
        assertFalse(Clients.isLegacyInventoryClient(player))
        assertFalse(Clients.isPreHashedClickClient(player))
        Clients.versionOf = { 777 } // 26.3
        assertFalse(Clients.isLegacyInventoryClient(player))
        assertFalse(Clients.isPreHashedClickClient(player))
        Clients.versionOf = { null } // native / no ViaVersion
        assertFalse(Clients.isLegacyInventoryClient(player))
        assertFalse(Clients.isPreHashedClickClient(player))
    }

    @Test
    fun bottomDepositActionsAllowOnlyLocalInventoryMovesAndBlockCrossInventoryActions() {
        for (allowed in listOf(
            InventoryAction.PICKUP_ALL,
            InventoryAction.PICKUP_HALF,
            InventoryAction.PLACE_ALL,
            InventoryAction.PLACE_ONE,
            InventoryAction.SWAP_WITH_CURSOR,
            InventoryAction.PICKUP_FROM_BUNDLE,
            InventoryAction.PLACE_ALL_INTO_BUNDLE,
            InventoryAction.NOTHING,
        )) {
            assertTrue(allowed in MenuClicks.BOTTOM_DEPOSIT_ACTIONS, "$allowed should be allowed in bottom deposit area")
        }
        for (blocked in listOf(
            InventoryAction.MOVE_TO_OTHER_INVENTORY,
            InventoryAction.COLLECT_TO_CURSOR,
            InventoryAction.HOTBAR_SWAP,
            InventoryAction.CLONE_STACK,
            InventoryAction.DROP_ALL_CURSOR,
            InventoryAction.DROP_ONE_CURSOR,
            InventoryAction.DROP_ALL_SLOT,
            InventoryAction.DROP_ONE_SLOT,
            InventoryAction.UNKNOWN,
        )) {
            assertFalse(blocked in MenuClicks.BOTTOM_DEPOSIT_ACTIONS, "$blocked must never pass through in deposit menus")
        }
    }

    @Test
    fun positiveNumericParsersAndActionsRejectNegativeZeroScientificAndNonFiniteAmounts() {
        assertEquals(10, MenuClicks.positiveInt(" 10 "))
        assertNull(MenuClicks.positiveInt("0"))
        assertNull(MenuClicks.positiveInt("-50"))
        assertNull(MenuClicks.positiveInt("abc"))

        assertEquals(BigDecimal("12.50"), MenuClicks.positiveDecimal("12.50"))
        assertNull(MenuClicks.positiveDecimal("0"))
        assertNull(MenuClicks.positiveDecimal("-100"))
        assertNull(MenuClicks.positiveDecimal("1e-500"))
        assertNull(MenuClicks.positiveDecimal("1e9999999"))
        assertNull(MenuClicks.positiveDecimal("0.000000000000000000000000000000000000000000001"))
        assertNull(MenuClicks.positiveDecimal("not-a-number"))

        assertEquals(BigDecimal("0"), MenuClicks.nonNegativeDecimal("0"))
        assertEquals(BigDecimal("25.5"), MenuClicks.nonNegativeDecimal("25.5"))
        assertNull(MenuClicks.nonNegativeDecimal("-1"))
        assertNull(MenuClicks.nonNegativeDecimal("1e500"))

        assertEquals(0.0, MenuClicks.nonNegativeDouble("0"))
        assertEquals(5.5, MenuClicks.nonNegativeDouble("5.5"))
        assertNull(MenuClicks.nonNegativeDouble("-1"))
        assertNull(MenuClicks.nonNegativeDouble("NaN"))
        assertNull(MenuClicks.nonNegativeDouble("Infinity"))

        val ctx = Context(proxyPlayer(), "shop", mapOf("n" to "-50"), noopHost)
        assertFailsWith<ActionsAborted> { Actions.Money("{n}", take = true).run(ctx) }
        assertFailsWith<ActionsAborted> { Actions.Money("0", take = true).run(ctx) }
        assertFailsWith<ActionsAborted> { Actions.Experience("{n}", take = true).run(ctx) }
        assertFailsWith<ActionsAborted> { Effects.Levels("{n}", take = true).run(ctx) }
        assertFailsWith<ActionsAborted> { Effects.Health("{n}", Effects.Change.TAKE).run(ctx) }
        assertFailsWith<ActionsAborted> { Effects.Food("NaN", Effects.Change.ADD).run(ctx) }
    }

    @Test
    fun safeContainerTypesExcludeVanillaCraftingAndResultWindows() {
        for (safe in listOf("chest", "HOPPER", "dispenser", "dropper", "shulker_box", "barrel")) {
            assertTrue(MenuClicks.isSafeContainerType(safe), "$safe should be allowed")
        }
        for (unsafe in listOf("workbench", "crafting", "anvil", "smithing", "grindstone", "stonecutter", "cartography", "loom")) {
            assertFalse(MenuClicks.isSafeContainerType(unsafe), "$unsafe has vanilla slot logic and should warn")
        }
    }
}
