# XaliMenu

**XaliMenu** is a Folia-safe menu plugin for Paper and Folia 26.x. Menus are configured in HOCON (`.conf`) files and support inventory GUIs, native Java 1.21.6+ dialog screens with automatic Bedrock and legacy fallbacks, paged catalogs, persistent variables, animations, player activators, a live encrypted web editor, and a stable addon and extension API.

## Key features

- **HOCON inventory menus**: Chest, hopper, dispenser, and other container layouts with `slot`, `slots`, global `matrix` grids, packet-based player-inventory overlays (`inventory-slots`), server-authoritative item deposit slots (`accept`), and frame-based animations.
- **Java 1.21.6+ dialog menus**: Native `NOTICE`, `CONFIRMATION`, `MULTI_ACTION`, `DIALOG_LIST`, and `SERVER_LINKS` dialogs with body paragraphs, item previews, and interactive inputs (`text`, `boolean`, `number-range`, `single-option`). Automatically maps to native Bedrock Cumulus forms and falls back to an inventory, anvil, chat prompt, or dedicated menu on older Java clients.
- **Bedrock and multi-device support**: Detects Bedrock edition, OS, device category, input mode, and Classic/Pocket UI through Floodgate or Geyser-Spigot, rendering native `SimpleForm`, `ModalForm`, and `CustomForm` screens or adapting inventory clicks with an action picker.
- **Catalogs and pagination**: Built-in `players`, `worlds`, `values`, `range`, `inventory`, `menus`, and `entities` catalogs (plus custom plugin/extension catalogs) with sorting, view-gate filtering, page placeholders, and `slots`, `layout`, or `matrix` templates.
- **Gates, actions, and conditions**: Ordered action lists with atomic failure and abort semantics, composable logic conditions (`and`, `or`, `one-of`, `at-least`, `not`), atomic cooldowns, click-type handlers, and text formatting supporting `&` codes, `&#RRGGBB`, CMI gradients, MiniMessage, and Nexo/ItemsAdder glyphs.
- **Persistent variables**: Global and per-player variables routed by glob pattern to `memory`, `local` (SQLite), or `network` (shared MariaDB/MySQL) stores, with reactive redraws of open menus when values change.
- **Activators**: Open menus from commands, items in hand, player join, chat messages, hand-swap key, blocks and pressure plates, entities, WorldGuard regions, FancyNpcs NPCs, or custom addon activators.
- **Web editor and encrypted relay**: Edit menus visually at <https://menu.xali.to> with live resource-pack rendering, device preview switching, real-time schema checks, and end-to-end AES-256-GCM encryption through a zero-storage relay (`https://menu.xali.to/relay`).
- **Plugin namespaces and extensions**: Other plugins register their own menu folders (`<plugin>:<name>`) through `XaliMenuApi`, and standalone jars in `plugins/XaliMenu/extensions/` integrate third-party plugins without requiring a separate Bukkit plugin.

## Platform summary

| Platform / Dependency | Version / Status | Notes |
|---|---|---|
| Server | Paper or Folia 26.x (`api-version: 26.2`) | Folia-native; menu logic executes on player region threads and console commands on the global region. |
| Java | Java 25 | Required runtime for Paper/Folia 26.x and XaliMenu `0.14.0`. |
| PlaceholderAPI | Required | Evaluates placeholders in menu text and conditions and registers `%xmenu_...%` placeholders. |
| VaultUnlocked / Vault | Optional | Multi-currency `money` conditions/actions and Vault `permission`/`group` hooks. |
| PacketEvents / ProtocolLib | Optional | Enables `inventory-slots` packet overlays in the player's own inventory. |
| Floodgate / Geyser-Spigot | Optional | Enables Bedrock client profiling and native Cumulus forms. |
| ViaVersion | Optional | Enables client protocol detection for dialog/anvil fallbacks and pre-1.21.5 inventory resyncs. |
| Nexo / ItemsAdder / HeadDatabase / SkinsRestorer | Optional | Custom item sources, pack glyphs, and player head textures. |
| WorldGuard / FancyNpcs / LuckPerms | Optional | Region activators/conditions, NPC activators, and LuckPerms `meta` action. |

## Quick start

1. Install **PlaceholderAPI** and copy `xali-menu-<version>-paper.jar` into `plugins/` (see [Installation](Installation)).
2. Start the server. XaliMenu generates `plugins/XaliMenu/config.yml`, `language/en-us.yml`, `menus/example.conf`, and `menus/example-pages.conf`.
3. Open an example menu with `/xmenu open example` or open the web editor with `/xmenu edit`.
4. After editing `.conf` files on disk, validate and reload with `/xmenu validate` and `/xmenu reload`.

## Wiki pages

- **[Installation](Installation)** — Requirements, optional integrations, installing the jar, and building from source.
- **[Configuration](Configuration)** — `config.yml`, `language/<lang>.yml`, folder structure, database and shared variable stores, editor/relay settings, and Bedrock defaults.
- **[Menu Format](Menu-Format)** — Practical guide to HOCON `.conf` menus: metadata, layouts, global `matrix`, item properties, `accept` slots, catalogs and pagination, animations, Bedrock forms, activators, and Java 1.21.6+ dialog menus.
- **[Actions and Conditions](Actions-and-Conditions)** — Built-in actions, conditions, gates, click handlers, placeholders, and atomic reward/cooldown patterns.
- **[Commands and Permissions](Commands-and-Permissions)** — Every `/xalimenu` (`/xmenu`, `/menu`), `/xvar`, and `/xvarp` command, menu commands, DeluxeMenus import, and permission nodes.
- **[Web Editor and Relay](Web-Editor-and-Relay)** — Using <https://menu.xali.to>, `/xmenu edit` and `/xmenu share`, IP verification, encrypted relay architecture, self-hosting, and schema generation.
- **[Public API](Public-API)** — Compiling against `net.xalitoria.menu:api`, API surface rules, plugin menu folders, custom actions/conditions/catalogs/activators/item sources/item properties/completers, and variables in Kotlin and Java.
- **[Extensions](Extensions)** — Writing standalone extension jars for `plugins/XaliMenu/extensions/`, third-party class isolation, bundling default menus, and plugin-registered extensions.
- **[Troubleshooting](Troubleshooting)** — Resolving HOCON errors, catalog color stripping, item sources, Bedrock/dialog fallbacks, relay connections, and extension classloading.

For an auto-generated reference of every menu key, type, default, and numeric range, see [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md) in the repository.
