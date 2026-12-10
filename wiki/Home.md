# XaliMenu

**XaliMenu** is a Folia-safe menu plugin for Paper and Folia 26.x. Menus are defined in HOCON (`.conf`) files or edited visually in the web editor. XaliMenu supports inventory GUIs, Java 1.21.6+ dialog screens, native Bedrock forms, paged catalogs, persistent variables, animations, activators, and a plugin/extension API.

## Key features

- **Inventory menus**: Chest, hopper, dispenser, and other containers using `slot`, `slots`, global `matrix` grids, packet-based player-inventory overlays (`inventory-slots`), server-validated item deposit slots (`accept`), and frame-based animations.
- **Java 1.21.6+ dialogs**: Native `NOTICE`, `CONFIRMATION`, `MULTI_ACTION`, `DIALOG_LIST`, and `SERVER_LINKS` screens with text blocks, item previews, and inputs (`text`, `boolean`, `number-range`, `single-option`). Bedrock players receive matching Cumulus forms, and older Java clients fall back to an inventory, anvil, chat prompt, or custom menu.
- **Bedrock support**: Detects Bedrock edition, OS, device kind, input mode, and Classic/Pocket UI via Floodgate or Geyser-Spigot. Renders native `SimpleForm`, `ModalForm`, and `CustomForm` screens or adapts chest clicks with an action picker.
- **Catalogs and pagination**: Built-in `players`, `worlds`, `values`, `range`, `inventory`, `menus`, and `entities` catalogs (plus plugin catalogs) with sorting, view-gate filtering, and page placeholders.
- **Actions, conditions, and gates**: Ordered action lists with abort-on-failure behavior, logic combinators (`and`, `or`, `one-of`, `at-least`, `not`), atomic cooldowns, click-type handlers, and text formatting (`&` codes, `&#RRGGBB`, CMI gradients, MiniMessage, Nexo/ItemsAdder glyphs).
- **Persistent variables**: Global and per-player variables routed by glob pattern to `memory`, `local` (SQLite), or `network` (shared MariaDB/MySQL) stores. Open menus redraw automatically when a displayed variable changes.
- **Activators**: Open menus from commands, items in hand, player join, chat messages, hand-swap key, blocks, entities, WorldGuard regions, FancyNpcs NPCs, or custom addon triggers.
- **Web editor and relay**: Visual editor at <https://menu.xali.to> with live resource-pack rendering, Java/Bedrock device previews, live schema checks, and end-to-end AES-256-GCM encryption through a zero-storage relay (`https://menu.xali.to/relay`).
- **Plugin namespaces and extensions**: Plugins register menu folders (`<plugin>:<name>`) through `XaliMenuApi`, and standalone jars in `plugins/XaliMenu/extensions/` integrate third-party plugins without a separate Bukkit plugin.

## Platform summary

| Component | Requirement | Notes |
|---|---|---|
| Server | Paper or Folia 26.x (`api-version: 26.2`) | Folia-native; menu logic runs on the viewer's region thread and console commands on the global thread. |
| Java | Java 25 | Required runtime for Paper/Folia 26.x and XaliMenu `0.14.0`. |
| PlaceholderAPI | Required | Evaluates placeholders in text and conditions and registers `%xmenu_...%`. |
| VaultUnlocked / Vault | Optional | Multi-currency `money` actions/conditions and Vault `permission`/`group` hooks. |
| PacketEvents / ProtocolLib | Optional | Enables `inventory-slots` packet overlays in the player's own inventory. |
| Floodgate / Geyser-Spigot | Optional | Enables Bedrock client detection and native Cumulus forms. |
| ViaVersion | Optional | Detects client versions for older-Java dialog fallbacks and pre-1.21.5 inventory resyncs. |
| Nexo / ItemsAdder / HeadDatabase / SkinsRestorer | Optional | Custom item sources, resource-pack glyphs, and player head skins. |
| WorldGuard / FancyNpcs / LuckPerms | Optional | Region activators/conditions, NPC activators, and LuckPerms `meta` action. |

## Quick start

1. Install **PlaceholderAPI** and copy `xali-menu-<version>-paper.jar` into `plugins/` (see [Installation](Installation)).
2. Start the server. XaliMenu generates `plugins/XaliMenu/config.yml`, `language/en-us.yml`, `menus/example.conf`, and `menus/example-pages.conf`.
3. Open a sample menu with `/xmenu open example`, or launch the web editor with `/xmenu edit`.
4. Create a menu file:

`plugins/XaliMenu/menus/servermenu.conf`
```hocon
title = "&8Server Menu"
size = 27
commands = ["servermenu"]
items {
    spawn {
        material = "compass", slot = 11
        name = "&aSpawn"
        lore = ["&7Click to teleport to spawn."]
        click.any.actions = [{ type = "player", command = "spawn" }, { type = "close" }]
    }
    close {
        material = "barrier", slot = 15, name = "&cClose"
        click.any.actions = [{ type = "close" }]
    }
}
```

5. Validate and load the file with `/xmenu validate` and `/xmenu reload`, then test it with `/xmenu open servermenu`.

> [!NOTE]
> One-word commands registered with Brigadier (such as `/servermenu`) require a server restart to register.

## Wiki pages

- **[Installation](Installation)** — Requirements, optional integrations, installation, and building from source.
- **[Configuration](Configuration)** — Directory layout, `config.yml`, database and variable stores, editor/relay options, and Bedrock defaults.
- **[Menu Format](Menu-Format)** — HOCON `.conf` syntax, layouts, `matrix`, item properties, `accept` slots, catalogs, animations, Bedrock forms, activators, and Java 1.21.6+ dialogs.
- **[Actions and Conditions](Actions-and-Conditions)** — Click handlers, gates, built-in actions and conditions, placeholders, and atomic reward/cooldown patterns.
- **[Commands and Permissions](Commands-and-Permissions)** — `/xmenu`, `/xvar`, `/xvarp`, DeluxeMenus import, and LuckPerms setup.
- **[Web Editor and Relay](Web-Editor-and-Relay)** — Using <https://menu.xali.to>, `/xmenu edit`, `/xmenu share`, IP verification, reverse proxies, and self-hosting the relay.
- **[Public API](Public-API)** — Compiling against `net.xalitoria.menu:api`, plugin menu folders, custom types, and variables in Kotlin and Java.
- **[Extensions](Extensions)** — Writing standalone jars for `plugins/XaliMenu/extensions/`, third-party class isolation, and bundling default menus.
- **[Troubleshooting](Troubleshooting)** — Problem/Fix entries for HOCON errors, catalog colors, item sources, Bedrock/dialog fallbacks, databases, and extensions.

For an auto-generated reference of every menu key, type, default, and numeric range, see [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md).
