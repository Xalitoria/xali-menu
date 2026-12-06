package mc.xalitoria.menu.paper.hook

import net.milkbowl.vault.permission.Permission
import net.milkbowl.vault2.economy.Economy
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.math.BigDecimal

/**
 * The economy and permission providers VaultUnlocked offers. They are looked up on every use: providers such as
 * EssentialsX register them when they enable, which can be after this plugin has. Permissions go through the original
 * Vault interface, which VaultUnlocked keeps and permission plugins such as LuckPerms still register.
 *
 * VaultUnlocked has several currencies; the one named is used, and the economy's default one without a name.
 */
class Economy(private val plugin: Plugin) {
    // Neither Vault nor VaultUnlocked is required: without them their classes are not there, and naming one throws.
    private val hasEconomyApi = present("net.milkbowl.vault2.economy.Economy")
    private val hasLegacyEconomyApi = present("net.milkbowl.vault.economy.Economy")
    private val hasPermissionApi = present("net.milkbowl.vault.permission.Permission")

    private val economy: Economy? get() = if (hasEconomyApi) plugin.server.servicesManager.load(Economy::class.java) else null
    @Suppress("DEPRECATION")
    private val legacyEconomy: net.milkbowl.vault.economy.Economy?
        get() = if (hasLegacyEconomyApi) plugin.server.servicesManager.load(net.milkbowl.vault.economy.Economy::class.java) else null
    @Suppress("DEPRECATION") // VaultUnlocked deprecates the Vault permission API but still provides it
    private val permission: Permission? get() = if (hasPermissionApi) plugin.server.servicesManager.load(Permission::class.java) else null

    private fun present(className: String) = runCatching { Class.forName(className, false, plugin.javaClass.classLoader) }.isSuccess

    val available: Boolean get() = economy != null || legacyEconomy != null

    fun has(player: Player, amount: BigDecimal, currency: String?): Boolean {
        if (amount.signum() < 0) return false
        economy?.let { eco ->
            return if (currency == null) eco.has(plugin.name, player.uniqueId, amount)
            else eco.has(plugin.name, player.uniqueId, player.world.name, currency, amount)
        }
        if (currency != null) return false
        val legacy = legacyEconomy ?: return false
        val value = amount.toDouble()
        return value.isFinite() && legacy.has(player, value)
    }

    /** Whether the whole of [amount] was taken. */
    fun withdraw(player: Player, amount: BigDecimal, currency: String?): Boolean {
        if (amount.signum() <= 0 || !amount.toDouble().let { it.isFinite() && it > 0.0 }) return false
        if (!has(player, amount, currency)) return false
        economy?.let { eco ->
            return if (currency == null) eco.withdraw(plugin.name, player.uniqueId, amount).transactionSuccess()
            else eco.withdraw(plugin.name, player.uniqueId, player.world.name, currency, amount).transactionSuccess()
        }
        if (currency != null) return false
        val legacy = legacyEconomy ?: return false
        val value = amount.toDouble()
        return value.isFinite() && value > 0.0 && legacy.withdrawPlayer(player, value).transactionSuccess()
    }

    fun deposit(player: Player, amount: BigDecimal, currency: String?): Boolean {
        if (amount.signum() <= 0 || !amount.toDouble().let { it.isFinite() && it > 0.0 }) return false
        economy?.let { eco ->
            return if (currency == null) eco.deposit(plugin.name, player.uniqueId, amount).transactionSuccess()
            else eco.deposit(plugin.name, player.uniqueId, player.world.name, currency, amount).transactionSuccess()
        }
        if (currency != null) return false
        val legacy = legacyEconomy ?: return false
        val value = amount.toDouble()
        return value.isFinite() && value > 0.0 && legacy.depositPlayer(player, value).transactionSuccess()
    }

    /** Whether a permission provider took the change. */
    fun permission(player: Player, node: String, take: Boolean): Boolean {
        val permission = permission ?: return false
        return if (take) permission.playerRemove(player, node) else permission.playerAdd(player, node)
    }

    /** Whether a permission provider put [player] in [group], or with [take] took them out. */
    fun group(player: Player, group: String, take: Boolean): Boolean {
        val permission = permission ?: return false
        return if (take) permission.playerRemoveGroup(player, group) else permission.playerAddGroup(player, group)
    }

    val hasPermissionProvider: Boolean get() = permission != null

    fun inGroup(player: Player, group: String): Boolean = permission?.playerInGroup(player, group) == true
}
