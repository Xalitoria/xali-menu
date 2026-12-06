package net.xalitoria.menu

import org.bukkit.inventory.ItemStack

/**
 * A custom property on a menu item, registered through [XaliMenuApi.registerItemProperty] or
 * [ExtensionContext.registerItemProperty] and written on an item under its namespaced key. A scalar or list value is
 * passed to [ItemPropertyType.create] as a [Settings] with a single `value` key.
 *
 * Implement [ValidatedItemProperty] when the property also reports non-fatal load-time checks through `/xmenu validate`.
 */
fun interface ItemProperty {
    /**
     * Shapes [item] for [MenuContext.player], after XaliMenu has applied the built-in item properties. Called on the
     * player's region thread when the item is built (and on every refresh for an item marked `update`), so it must be
     * cheap. Use [MenuContext.parse] on text from settings that may contain placeholders or `{name}` values.
     */
    fun apply(item: ItemStack, ctx: MenuContext)
}

/**
 * An [ItemProperty] that also checks its own configuration at menu load time and on `/xmenu validate`, reporting
 * non-fatal problems without refusing the menu. For a key that makes the property unusable at all, throw an
 * [IllegalArgumentException] from [ItemPropertyType.create] instead.
 */
interface ValidatedItemProperty : ItemProperty {
    /** Problems with this property that do not depend on who views the item; empty when valid. */
    fun validate(): List<String>
}
