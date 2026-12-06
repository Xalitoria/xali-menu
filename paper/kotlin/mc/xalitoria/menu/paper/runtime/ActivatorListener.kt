package mc.xalitoria.menu.paper.runtime

import com.xalitoria.util.message.PLAIN
import com.xalitoria.util.message.toComponent
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.event.player.AsyncChatEvent
import mc.xalitoria.menu.paper.XaliMenu
import net.kyori.adventure.text.Component
import net.xalitoria.menu.model.Activator
import net.xalitoria.menu.model.BlockClick
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Tag
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Opens menus for what the players do: the `open-with` of the menus. The events of a player come on the thread of the
 * region they are in, where a gate and the opening are done at once. The chat is the one that does not, and only has its
 * message looked at there.
 */
class ActivatorListener(private val plugin: XaliMenu) : Listener {
    private val index: ActivatorIndex get() = plugin.menus.activators

    /** The name a text gives an item or an entity, without its colors, as it reads on the item. */
    private val wantedName: (String) -> String = { PLAIN.serialize(it.toComponent()) }

    private fun plain(component: Component?): String? = component?.let(PLAIN::serialize)

    /**
     * Opens the menu of [entry] if its gate holds. [values] are the activator's own (`message`, `block`...) and reach the
     * gate and the menu's arguments as `{name}`. @return whether the menu was opened (or is open already)
     */
    private fun <A : Activator> trigger(player: Player, entry: Entry<A>, values: Map<String, String>): Boolean {
        val ctx = Context(player, entry.menu, emptyMap(), plugin.actions).with(values)
        if (!entry.activator.require.passes(ctx, run = true)) return false
        // Standing on a plate must not open the menu again and again.
        if (plugin.menus.view(player)?.name != entry.menu) plugin.menus.open(player, entry.menu, entry.activator.args.map(ctx::parse))
        return true
    }

    /** Tries [entries] in order until one opens its menu; cancels [event] if that one asks for it. @return whether one did */
    private fun <A : Activator> first(player: Player, entries: List<Entry<A>>, event: Cancellable, values: (A) -> Map<String, String>, matches: (A) -> Boolean): Boolean {
        for (entry in entries) {
            if (!matches(entry.activator)) continue
            if (trigger(player, entry, values(entry.activator))) {
                if (entry.activator.cancel) event.isCancelled = true
                return true
            }
        }
        return false
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onInteract(event: PlayerInteractEvent) {
        if (index.isEmpty || event.hand != EquipmentSlot.HAND && event.action != Action.PHYSICAL) return
        val player = event.player
        val sneaking = player.isSneaking
        val block = event.clickedBlock
        val click = when (event.action) {
            Action.LEFT_CLICK_AIR, Action.LEFT_CLICK_BLOCK -> BlockClick.LEFT
            Action.RIGHT_CLICK_AIR, Action.RIGHT_CLICK_BLOCK -> BlockClick.RIGHT
            Action.PHYSICAL -> BlockClick.PHYSICAL
        }

        if (block != null) {
            val type = block.type.key.key
            val opened = first(player, index.blocks, event, { values(block) }) {
                it.matches(type, click, block.world.name, block.x, block.y, block.z, sneaking) { tag -> inTag(tag, block.type) }
            }
            if (opened) return
        }

        if (click == BlockClick.PHYSICAL || index.items.isEmpty()) return
        val item = event.item ?: return
        val itemKey = item.type.key.key
        var nameResolved = false
        var itemName: String? = null
        var modelResolved = false
        var itemModel: Int? = null
        val isLeft = click == BlockClick.LEFT
        first(player, index.items, event, { mapOf("item" to itemKey) }) { activator ->
            if (activator.name != null && !nameResolved) {
                itemName = plain(item.getData(DataComponentTypes.CUSTOM_NAME))
                nameResolved = true
            }
            if (activator.model != null && !modelResolved) {
                itemModel = model(item)
                modelResolved = true
            }
            activator.matches(itemKey, itemName, itemModel, isLeft, sneaking, wantedName)
        }
    }

    private fun values(block: org.bukkit.block.Block) = mapOf(
        "block" to block.type.key.key, "world" to block.world.name, "x" to block.x.toString(), "y" to block.y.toString(), "z" to block.z.toString(),
    )

    private fun model(item: ItemStack): Int? = item.getData(DataComponentTypes.CUSTOM_MODEL_DATA)?.floats()?.firstOrNull()?.toInt()

    private fun inTag(key: String, material: Material): Boolean {
        val tag = NamespacedKey.fromString(key)?.let { Bukkit.getTag(Tag.REGISTRY_BLOCKS, it, Material::class.java) }
        return tag?.isTagged(material) == true
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        if (index.entities.isEmpty() || event.hand != EquipmentSlot.HAND) return
        val entity = event.rightClicked
        val type = entity.type.key.key
        val name = plain(entity.customName())
        first(event.player, index.entities, event, { mapOf("entity" to type, "entity_name" to name.orEmpty()) }) {
            it.matches(type, name, event.player.isSneaking, wantedName)
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onSwap(event: PlayerSwapHandItemsEvent) {
        if (index.swaps.isEmpty()) return
        first(event.player, index.swaps, event, { emptyMap() }) { it.matches(event.player.isSneaking) }
    }

    /**
     * A player clicked the NPC called [name] (with the id [id]); [left] says which click, null if it is not known. The event
     * may come on any thread, so only the NPC is looked at here and the gate is asked on the player's own thread.
     */
    fun onNpc(player: Player, event: Cancellable, name: String, id: String, left: Boolean?) {
        if (index.npcs.isEmpty()) return
        val sneaking = player.isSneaking
        val matching = index.npcs.filter { it.activator.matches(name, id, left, sneaking) }
        val first = matching.firstOrNull() ?: return
        if (first.activator.cancel) event.isCancelled = true
        player.scheduler.run(plugin, { for (entry in matching) if (trigger(player, entry, mapOf("npc" to name, "npc_id" to id))) break }, null)
    }

    /**
     * [player] did what the activators of the plugin type [name] stand for, described by [values]. Matching is done here, on
     * the thread of the caller, and the gate on the player's own. @return whether the first activator that matches asks for
     * the event to be canceled
     */
    fun onAdded(name: String, player: Player, values: Map<String, String>): Boolean {
        val matching = index.added.filter { it.entry.activator.name == name && matches(it, values) }
        val first = matching.firstOrNull() ?: return false
        player.scheduler.run(plugin, { for (added in matching) if (trigger(player, added.entry, values)) break }, null)
        return first.entry.activator.cancel
    }

    private val complained = ConcurrentHashMap.newKeySet<String>()

    /** A filter is another plugin's code; one that throws does not match, and is noted once. */
    private fun matches(added: Added, values: Map<String, String>): Boolean = try {
        added.filter.matches(values)
    } catch (e: RuntimeException) {
        if (complained.add(added.entry.activator.name)) plugin.logger.warning("The activator '${added.entry.activator.name}' threw while matching, so it doesn't: $e")
        false
    }

    /** The regions each player stood in when they last moved, with the world; kept only while a menu has a region activator. */
    private val standing = ConcurrentHashMap<UUID, Pair<UUID, Set<String>>>()

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) = onMove(event)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMove(event: PlayerMoveEvent) {
        val regions = plugin.regions ?: return
        if (index.regionEnters.isEmpty() && index.regionLeaves.isEmpty()) return
        val from = event.from
        val to = event.to
        if (event !is PlayerTeleportEvent && from.world == to.world && from.blockX == to.blockX && from.blockY == to.blockY && from.blockZ == to.blockZ) return

        val player = event.player
        val before = standing[player.uniqueId] ?: (from.world.uid to regions.at(from))
        val after = to.world.uid to regions.at(to)
        if (before.first == after.first && before.second == after.second) {
            if (!standing.containsKey(player.uniqueId)) standing[player.uniqueId] = after
            return
        }
        standing[player.uniqueId] = after
        val change = if (before.first == after.first) RegionChange.within(before.second, after.second) else RegionChange.between(before.second, after.second)
        if (!change.any) return

        // A teleport is not done yet when its event is heard, and it closes the menu a player has open, so this waits for it.
        val values = { id: String -> mapOf("region" to id, "world" to to.world.name) }
        player.scheduler.runDelayed(plugin, {
            for (id in change.entered) {
                val matching = index.regionEnters.filter { it.activator.matches(id) }
                if (matching.any { trigger(player, it, values(id)) }) return@runDelayed
            }
            for (id in change.left) {
                val matching = index.regionLeaves.filter { it.activator.matches(id) }
                if (matching.any { trigger(player, it, values(id)) }) return@runDelayed
            }
        }, null, 2)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        standing.remove(event.player.uniqueId)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        for (entry in index.joins) {
            player.scheduler.runDelayed(plugin, { if (player.isOnline) trigger(player, entry, emptyMap()) }, null, entry.activator.delay.toLong().coerceAtLeast(1))
        }
    }

    /** Said off the main thread: only the text is looked at here, the rest is done on the player's thread. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onChat(event: AsyncChatEvent) {
        if (index.chats.isEmpty()) return
        val message = PLAIN.serialize(event.message())
        val player = event.player
        for (entry in index.chats) {
            if (!entry.activator.matches(message)) continue
            if (entry.activator.cancel) event.isCancelled = true
            player.scheduler.run(plugin, { trigger(player, entry, mapOf("message" to message)) }, null)
            return
        }
    }
}
