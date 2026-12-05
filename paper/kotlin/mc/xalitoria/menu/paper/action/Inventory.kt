package mc.xalitoria.menu.paper.action

import net.xalitoria.menu.model.Within
import com.xalitoria.util.message.PLAIN
import io.papermc.paper.datacomponent.DataComponentTypes
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import mc.xalitoria.menu.paper.api.TypeRegistry
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.ItemFactory
import mc.xalitoria.menu.paper.runtime.MenuClicks
import net.xalitoria.menu.Action
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.model.Item
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/** The actions that put items into the viewer's inventory and take them out. */
object Inventory {
    fun register(registry: TypeRegistry) {
        registry.action<GiveItem>()
        registry.action<TakeItem>()
        registry.action<ClearItems>()
    }

    /**
     * Which items of the inventory an action means: the ones of [material] (any when absent), with the name [name] as it
     * reads without colors, and the custom model [model]. A material that is no item matches nothing.
     */
    class Filter(private val material: String?, private val name: String?, private val model: Int?) {
        fun matches(stack: ItemStack?, ctx: MenuContext): Boolean {
            if (stack == null || stack.isEmpty || MenuClicks.isMenuDisplayItem(stack)) return false
            if (material != null) {
                val wanted = ItemFactory.material(ctx.parse(material)) ?: return false
                if (stack.type != wanted) return false
            }
            if (name != null && stack.itemMeta?.displayName()?.let(PLAIN::serialize) != PLAIN.serialize(ctx.component(name))) return false
            if (model != null && stack.getData(DataComponentTypes.CUSTOM_MODEL_DATA)?.floats()?.firstOrNull()?.toInt() != model) return false
            return true
        }
    }

    /** What to do with the part of the items that does not fit into the inventory. */
    enum class Overflow {
        /** Drop it at the viewer's feet. */
        DROP,

        /** Give nothing, and stop the actions after this one. */
        ABORT,
    }

    /** Gives the viewer [item] (the same settings as an item of a menu, without its slot and clicks). */
    @Serializable @SerialName("give-item")
    data class GiveItem(val item: Item, val overflow: Overflow = Overflow.DROP) : Action {
        override fun run(ctx: MenuContext) {
            val player = ctx.player
            if (!player.isOnline || player.isDead) ctx.abort()
            val stack = XaliMenu.INSTANCE.items.build(item, ctx as Context)
            val stacks = splitLegal(stack)
            if (overflow == Overflow.ABORT && !fits(player, stacks)) {
                debug("{0} has no room for {1}", player.name, stack.type)
                ctx.abort()
            }
            for (part in stacks) {
                player.inventory.addItem(part).values.forEach { player.world.dropItem(player.location, it) }
            }
        }

        private fun splitLegal(stack: ItemStack): List<ItemStack> {
            val max = stack.maxStackSize.coerceAtLeast(1)
            if (stack.amount <= max) return listOf(stack)
            val out = ArrayList<ItemStack>((stack.amount + max - 1) / max)
            var remaining = stack.amount
            while (remaining > 0) {
                val part = minOf(remaining, max)
                out.add(stack.clone().also { it.amount = part })
                remaining -= part
            }
            return out
        }

        /** Whether all [stacks] fit whole, tried on a copy of the inventory so the real one is left alone. */
        private fun fits(player: Player, stacks: List<ItemStack>): Boolean {
            val copy = Bukkit.createInventory(null, 36)
            copy.contents = player.inventory.storageContents.map { it?.clone() }.toTypedArray()
            for (part in stacks) {
                if (copy.addItem(part.clone()).isNotEmpty()) return false
            }
            return true
        }
    }

    /**
     * Takes [amount] of the items that match from the viewer. If they have fewer nothing is taken and the actions after
     * this one do not run, so it can stand before what is given for them.
     */
    @Serializable @SerialName("take-item")
    data class TakeItem(
        val material: String? = null,
        @Within(min = 1, strict = true)
        val amount: Int = 1,
        val name: String? = null,
        @Within(min = 0)
        val model: Int? = null,
    ) : Action {
        init {
            require(amount >= 1) { "take-item takes at least one" }
        }

        override fun run(ctx: MenuContext) {
            val inventory = ctx.player.inventory
            val contents = inventory.contents
            val filter = Filter(material, name, model)
            val found = contents.indices.filter { filter.matches(contents[it], ctx) }
            val removals = removals(found.map { contents[it]!!.amount }, amount)
            if (removals == null) {
                debug("{0} has fewer than {1} of what is to be taken", ctx.player.name, amount)
                ctx.abort()
            }
            for ([i, slot] in found.withIndex()) {
                val remove = removals[i]
                if (remove <= 0) continue
                val stack = contents[slot]!!
                if (stack.amount <= remove) inventory.setItem(slot, null)
                else inventory.setItem(slot, stack.clone().also { it.amount = stack.amount - remove })
            }
        }
    }

    /** Takes every item that matches from the viewer (including any item held on the cursor): with nothing to match on, the whole inventory. */
    @Serializable @SerialName("clear-items")
    data class ClearItems(val material: String? = null, val name: String? = null, @Within(min = 0) val model: Int? = null) : Action {
        override fun run(ctx: MenuContext) {
            val player = ctx.player
            val inventory = player.inventory
            if (material == null && name == null && model == null) {
                inventory.clear()
                if (!player.itemOnCursor.isEmpty) player.setItemOnCursor(null)
                return
            }
            val filter = Filter(material, name, model)
            val contents = inventory.contents
            for (slot in contents.indices) if (filter.matches(contents[slot], ctx)) inventory.setItem(slot, null)
            if (filter.matches(player.itemOnCursor, ctx)) player.setItemOnCursor(null)
        }
    }

    /**
     * How much to take from each stack, in order, to take [wanted] in all; null if the stacks of [amounts] hold less.
     */
    fun removals(amounts: List<Int>, wanted: Int): List<Int>? {
        if (amounts.sum() < wanted) return null
        var left = wanted
        return amounts.map { have -> minOf(have, left).also { left -= it } }
    }
}
