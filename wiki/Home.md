# XaliMenu

**XaliMenu** is a menu plugin for **Paper** and **Folia** (`26.2+`). You write menus in clean `.conf` files — or build them visually in the web editor. It supports chest menus, Java 1.21.6+ dialog screens, native Bedrock forms, paged lists, saved variables, animations, triggers, and third-party extensions.

## Features

- **Inventory menus** — Build chest, hopper, and container menus using `slot`, `slots`, character `matrix` grids, player-inventory overlays (`inventory-slots`), item deposit slots (`accept`), and timed animations.
- **Java 1.21.6+ dialogs** — Show native notice, confirmation, multi-button, dialog list, and server links screens. Bedrock players get native forms and older Java players get automatic fallbacks.
- **Bedrock support** — Detects each Bedrock player's device, input type, and UI style via Floodgate or Geyser, and renders native Bedrock forms or touch-friendly chest pickers.
- **Paged lists (catalogs)** — Fill menus automatically with players, worlds, custom values, number ranges, inventory items, menus, nearby entities, or custom plugin/extension lists. Supports sorting and filtering.
- **Actions, conditions, and checks** — Run ordered action lists that stop safely if a charge or check fails. Combine conditions with `and`, `or`, `one-of`, `at-least`, `not`, and atomic cooldowns (checked and locked in one step so rapid clicks cannot double-claim).
- **Saved variables** — Store global or per-player values in memory, local SQLite, or shared MariaDB/MySQL. Open menus redraw automatically when variables change.
- **Flexible triggers** — Open menus from commands, items, player join, chat messages, hand-swap, blocks, entities, WorldGuard regions, or FancyNpcs.
- **Live web editor** — Design menus visually at [menu.xali.to](https://menu.xali.to) with resource-pack textures, Java and Bedrock previews, instant validation, and encrypted server sync.
- **Plugin folders and extensions** — Other plugins can ship their own namespaced menus (`<plugin>:<name>`), and standalone extension jars drop into `plugins/XaliMenu/extensions/`.

## Requirements

| Component | Requirement | Notes |
|---|---|---|
| Server | [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) `26.2+` | Fully Folia-safe. |
| Java | Java 25 | Required for Paper/Folia `26.2+` and XaliMenu `0.15.1`. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | **Required** | Fills placeholders in menu text and conditions, and adds `%xmenu_...%` placeholders. |
| [VaultUnlocked](https://modrinth.com/plugin/vaultunlocked) or [Vault](https://www.spigotmc.org/resources/vault.34315/) | Optional | Adds `money` actions and checks (multi-currency with VaultUnlocked) plus `permission` and `group` support. |
| [PacketEvents](https://modrinth.com/plugin/packetevents) or [ProtocolLib](https://github.com/dmulloy2/ProtocolLib/releases) | Optional | Powers `inventory-slots` overlays in the player's own inventory. |
| [Floodgate](https://geysermc.org/download/?project=floodgate) or [Geyser-Spigot](https://geysermc.org/download/) | Optional | Detects Bedrock players and opens native Bedrock forms. |
| [ViaVersion](https://modrinth.com/plugin/viaversion) | Optional | Detects older Java versions for dialog fallbacks and pre-1.21.5 inventory refreshes. |
| [Nexo](https://polymart.org/product/6901/nexo), [ItemsAdder](https://www.spigotmc.org/resources/itemsadder.73355/), [HeadDatabase](https://www.spigotmc.org/resources/head-database.14280/), or [SkinsRestorer](https://modrinth.com/plugin/skinsrestorer) | Optional | Custom items, resource-pack icons, and player head skins. |
| [WorldGuard](https://enginehub.org/worldguard), [FancyNpcs](https://modrinth.com/plugin/fancynpcs), or [LuckPerms](https://luckperms.net/download) | Optional | Region triggers and checks, NPC triggers, and LuckPerms `meta` actions. |

## Quick Start

1. Install **PlaceholderAPI** and copy `xali-menu-<version>-paper.jar` into `plugins/` (see [Installation](Installation)).
2. Start the server. XaliMenu generates `plugins/XaliMenu/config.yml`, `language/en-us.yml`, `menus/example.conf`, and `menus/example-pages.conf`.
3. Try a sample menu with `/xmenu open example`, or open the web editor with `/xmenu edit`.
4. Create your own menu file:

   **File:** `plugins/XaliMenu/menus/servermenu.conf`
   ```hocon
   title = "&8Server Menu"              # Title shown at the top of the chest
   size = 27                             # 3 rows (27 slots, numbered 0 to 26)
   commands = ["servermenu"]             # Lets players run /servermenu

   items {
       spawn {
           material = "compass"          # Vanilla item key
           slot = 11                     # Center-left slot in row 2
           name = "&aSpawn"
           lore = ["&7Click to teleport to spawn."]
           click.any.actions = [
               { type = "player", command = "spawn" }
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

   **What players see when they run `/xmenu open servermenu`:**

   ```text
   +-------------------------------------+
   | Server Menu                         |
   | [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] |
   | [ ] [ ] [S] [ ] [ ] [ ] [C] [ ] [ ] |
   | [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] |
   +-------------------------------------+
   [S] Compass: Spawn  |  [C] Barrier: Close
   ```

5. Check and load your file with `/xmenu validate` and `/xmenu reload`, then test it with `/xmenu open servermenu`.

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
