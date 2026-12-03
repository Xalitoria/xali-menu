import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import net.xalitoria.menu.ActivatorFilter;
import net.xalitoria.menu.ActivatorSource;
import net.xalitoria.menu.XaliMenuApi;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Part of the live tests of XaliMenu, see ../README.md: a plugin written in Java that adds an activator. `/xmwave <emote> [times]`
 * says that the player did an emote; the answer is whether the activator asks for the event to be canceled. `/xmsave` saves the
 * player's data (bot/inventory.js uses it to leave a crash behind). `/xmdump <player> <label>`, for the console, logs what the server
 * holds for a player (inventory, cursor, ender chest, items lying near), with `*` on a stack that carries XaliMenu's display mark;
 * bot/clicks.js asserts on that rather than on what the bot believes. It also keeps two menus in its own folder and registers the folder
 * (`xmdemo:greeting` and `xmdemo/deep:inner`; bot/namespaces.js opens them).
 */
public class XmDemo extends JavaPlugin {
    private ActivatorSource emotes;

    @Override
    public void onEnable() {
        emotes = XaliMenuApi.get().registerActivator(this, "xmdemo:emote", settings -> {
            String wanted = settings.requireString("name");
            int least = settings.getInt("times", 1);
            return values -> wanted.equals(values.get("emote")) && Integer.parseInt(values.get("times")) >= least;
        });
        File menus = new File(getDataFolder(), "menus");
        try {
            Files.createDirectories(new File(menus, "deep").toPath());
            Files.writeString(new File(menus, "greeting.conf").toPath(), "title = \"Hello from XmDemo\"\nsize = 9\nitems { a { material = stone, slot = 0, name = \"hi\" } }\n");
            Files.writeString(new File(menus, "deep/inner.conf").toPath(), "title = \"Deep in XmDemo\"\nsize = 9\nitems { a { material = dirt, slot = 0, name = \"deep\" } }\n");
        } catch (IOException e) {
            getLogger().warning("Could not write the menus: " + e.getMessage());
        }
        getLogger().info("Menus registered under the namespace " + XaliMenuApi.get().registerMenuFolder(this, menus));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // `/xmsave` writes the player's data now, as an autosave does: a server that goes down after it has what the player had then.
        if (command.getName().equals("xmsave") && sender instanceof Player saved) {
            saved.saveData();
            return true;
        }
        if (command.getName().equals("xmdump") && args.length == 2) {
            Player target = getServer().getPlayerExact(args[0]);
            if (target == null) getLogger().info("DUMP " + args[1] + " offline");
            else target.getScheduler().run(this, task -> getLogger().info("DUMP " + args[1] + " " + dump(target)), null);
            return true;
        }
        if (!(sender instanceof Player player) || args.length < 1) return false;
        boolean cancel = emotes.fire(player, Map.of("emote", args[0], "times", args.length > 1 ? args[1] : "1"));
        player.sendMessage("fired " + args[0] + ", cancel=" + cancel);
        return true;
    }

    private static final NamespacedKey MARK = new NamespacedKey("xalimenu", "menu_item");

    private static String dump(Player player) {
        StringBuilder out = new StringBuilder("inv=[").append(list(player.getInventory())).append(']');
        out.append(" cursor=[").append(stack(player.getItemOnCursor())).append(']');
        out.append(" ender=[").append(list(player.getEnderChest())).append(']');
        StringBuilder ground = new StringBuilder();
        for (var entity : player.getNearbyEntities(12, 12, 12)) {
            if (entity instanceof Item item) ground.append(stack(item.getItemStack())).append(' ');
        }
        return out.append(" ground=[").append(ground.toString().trim()).append(']').toString();
    }

    private static String list(Inventory inventory) {
        StringBuilder out = new StringBuilder();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && !item.isEmpty()) out.append(slot).append(':').append(stack(item)).append(' ');
        }
        return out.toString().trim();
    }

    private static String stack(ItemStack item) {
        if (item == null || item.isEmpty()) return "";
        boolean marked = item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(MARK, PersistentDataType.BYTE);
        return item.getType().getKey().getKey() + "x" + item.getAmount() + (marked ? "*" : "");
    }
}
