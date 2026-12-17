# XaliMenu

**XaliMenu** is a menu plugin for **Paper** and **Folia** (`26.2+`). You can build menus in clean `.conf` config files — or visually in your browser with the live web editor. It supports chest menus, Minecraft Java Edition `1.21.6+` pop-up dialogs, native Bedrock forms, paged lists, saved variables, animations, triggers, and third-party extensions.

## What XaliMenu Does

- **Inventory menus** — Build chest, hopper, and container menus using single slots, slot lists, character `matrix` grids, buttons shown over the player's own inventory (`inventory-slots`), item deposit slots (`accept`), and timed animations.
- **Minecraft Java Edition 1.21.6+ dialogs** — Show native notice, confirm, multi-button, dialog list, and server-link screens. Bedrock players get native forms, and older Java clients get automatic fallbacks.
- **Bedrock support** — Detects each Bedrock player's device, controls, and UI style via Floodgate or Geyser, and renders native Bedrock forms or touch-friendly chest pickers.
- **Paged lists (catalogs)** — Fill slots automatically with players, worlds, custom values, number ranges, inventory items, menus, nearby entities, or lists from other plugins. Supports sorting and filtering.
- **Safe actions and checks** — Run actions in order and stop immediately if a payment or check fails. Combine conditions with `and`, `or`, `one-of`, `at-least`, `not`, and atomic cooldowns (checked and locked in one step to stop a reward from being claimed twice on the same server).
- **Saved variables** — Store global or per-player values in memory, local SQLite, or shared MariaDB/MySQL. Open menus redraw automatically when variables change.
- **Flexible triggers** — Open menus from commands, items, player join, chat messages, hand-swap, blocks, entities, WorldGuard regions, or FancyNpcs.
- **Live web editor** — Build menus visually at [menu.xali.to](https://menu.xali.to) with resource-pack icons, Java and Bedrock previews, instant error checks, and encrypted server sync.
- **Plugin folders and extensions** — Give each plugin its own menu names (`<plugin>:<name>`), and load standalone extension jars dropped into `plugins/XaliMenu/extensions/`.

## Requirements

| Component | Requirement | Notes |
|---|---|---|
| Server | [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) `26.2+` | Fully Folia-safe. |
| Java | Java 25 | Required for Paper/Folia `26.2+` and XaliMenu. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | **Required** | Fills placeholders in menu text and conditions, and adds `%xmenu_...%` placeholders. |
| [VaultUnlocked](https://modrinth.com/plugin/vaultunlocked) or [Vault](https://www.spigotmc.org/resources/vault.34315/) | Optional | Adds `money` actions and checks (multi-currency with VaultUnlocked) plus `permission` and `group` support. |
| [PacketEvents](https://modrinth.com/plugin/packetevents) or [ProtocolLib](https://github.com/dmulloy2/ProtocolLib/releases) | Optional | Powers `inventory-slots` overlays over the player's own inventory. |
| [Floodgate](https://geysermc.org/download/?project=floodgate) or [Geyser-Spigot](https://geysermc.org/download/) | Optional | Detects Bedrock players and opens native Bedrock forms. |
| [ViaVersion](https://modrinth.com/plugin/viaversion) | Optional | Detects older Java versions for dialog fallbacks and pre-1.21.5 inventory refreshes. |
| [Nexo](https://polymart.org/product/6901/nexo), [ItemsAdder](https://www.spigotmc.org/resources/itemsadder.73355/), [HeadDatabase](https://www.spigotmc.org/resources/head-database.14280/), or [SkinsRestorer](https://modrinth.com/plugin/skinsrestorer) | Optional | Custom items, resource-pack icons, and player head skins. |
| [WorldGuard](https://enginehub.org/worldguard), [FancyNpcs](https://modrinth.com/plugin/fancynpcs), or [LuckPerms](https://luckperms.net/download) | Optional | Region triggers and checks, NPC triggers, and LuckPerms `meta` actions. |

## Quick Start

1. Install **PlaceholderAPI** and copy `xali-menu-<version>-paper.jar` into `plugins/` (see [Installation](Installation)).
2. Start the server. XaliMenu generates `plugins/XaliMenu/config.yml`, `language/en-us.yml`, `menus/example.conf`, and `menus/example-pages.conf`.
3. Make sure you are OP or have `xalimenu.admin` (required for `/xmenu` admin commands), then try a sample menu with `/xmenu open example` or launch the web editor with `/xmenu edit`.
4. Create your own menu file. The starter button below uses built-in actions so it works with no extra plugins (if another plugin adds `/spawn`, you can swap in `{ type = "player", command = "spawn" }`):

   **File:** `plugins/XaliMenu/menus/servermenu.conf`
   ```hocon
   title = "&8Server Menu"              # Title shown at the top of the chest
   size = 27                             # 3 rows (27 slots, numbered 0 to 26)
   commands = ["servermenu"]             # Lets players run /servermenu

   items {
       welcome {
           material = "compass"          # Vanilla item key
           slot = 11                     # Center-left slot in row 2
           name = "&aSay Hello"
           lore = ["&7Click for a friendly greeting!"]
           click.any.actions = [
               { type = "sound", sound = "entity.experience_orb.pickup" }
               { type = "message", text = "&aWelcome to the server, {player_name}!" }
               { type = "close" }
           ]
       }
       close {
           material = "barrier"
           slot = 15                     # Center-right slot in row 2
           name = "&cClose"
           click.any.actions = [{ type = "close" }]
       }
   }
   ```

   **What players see when they run `/servermenu` (or `/xmenu open servermenu`):**

   ```text
   +-------------------------------------+
   | Server Menu                         |
   | [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] |
   | [ ] [ ] [H] [ ] [ ] [ ] [C] [ ] [ ] |
   | [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] |
   +-------------------------------------+
   [H] Compass: Say Hello  |  [C] Barrier: Close
   ```

5. Check and load your file with `/xmenu validate` and `/xmenu reload`, then test it with `/servermenu` or `/xmenu open servermenu`.

> [!NOTE]
> Newly added one-word menu commands (like `/servermenu`) work for players right after `/xmenu reload`, but a server restart is required for tab completion, command highlighting, or removing previously registered ones.

## Documentation

| Page | Covers |
|---|---|
| [Installation](Installation) | Requirements, optional plugins, installation, databases, and building from source. |
| [Configuration](Configuration) | Folder layout, `config.yml`, database and variable stores, editor/relay settings, and Bedrock defaults. |
| [Menu Format](Menu-Format) | `.conf` syntax, layouts, `matrix`, item properties, `accept` slots, catalogs, animations, Bedrock forms, and dialogs. |
| [Actions and Conditions](Actions-and-Conditions) | Click handlers, gates, built-in actions and conditions, placeholders, and safe reward recipes. |
| [Commands and Permissions](Commands-and-Permissions) | `/xmenu`, `/xvar`, `/xvarp`, DeluxeMenus import, and LuckPerms setup. |
| [Web Editor and Relay](Web-Editor-and-Relay) | Using [menu.xali.to](https://menu.xali.to), `/xmenu edit`, `/xmenu share`, IP checks, reverse proxies, and self-hosting. |
| [Public API](Public-API) | Compiling against `net.xalitoria.menu:api`, plugin menu folders, custom types, and variables in Kotlin and Java. |
| [Extensions](Extensions) | Writing standalone jars for `plugins/XaliMenu/extensions/`, dependency isolation, and bundled menus. |
| [Troubleshooting](Troubleshooting) | Clear fixes for syntax errors, catalog colors, custom items, Bedrock/dialog fallbacks, and databases. |

For an auto-generated list of every menu key, type, default, and allowed range, see [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md).

## External Resources

- **Web Editor**: [menu.xali.to](https://menu.xali.to) (hosted live editor and encrypted relay)
- **Official Extensions**: [XaliMenu Extensions](https://wiki.xalitoria.com/xali-menu-ext/) (EssentialsX warps, homes, and kits)
- **GitHub**: [Xalitoria/xali-menu](https://github.com/Xalitoria/xali-menu) ([Releases](https://github.com/Xalitoria/xali-menu/releases), [Issues](https://github.com/Xalitoria/xali-menu/issues), [License](https://github.com/Xalitoria/xali-menu/blob/main/LICENSE))
- **Maven Repository**: [maven.xali.host/releases](https://maven.xali.host/releases) (`net.xalitoria.menu:api`)
- **Documentation**: [PaperMC Docs](https://docs.papermc.io/paper/), [HOCON Specification](https://github.com/lightbend/config/blob/main/HOCON.md), [Adventure MiniMessage](https://docs.advntr.dev/minimessage/format.html), [PlaceholderAPI Wiki](https://wiki.placeholderapi.com/), [Geyser & Floodgate Wiki](https://geysermc.org/wiki/), [Nexo Docs](https://docs.nexomc.com/), [ItemsAdder Docs](https://itemsadder.devs.beer/), [Cloudflare Workers Docs](https://developers.cloudflare.com/workers/)
