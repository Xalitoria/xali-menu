# Installation

This page covers server requirements, installing XaliMenu, optional plugin integrations, and building from source.

## Requirements

| Requirement | Version / Status | Notes |
|---|---|---|
| Server software | Paper or Folia 26.x | Targets `api-version: 26.2`; `folia-supported: true`. |
| Java | Java 25 | Required by Paper/Folia 26.x and XaliMenu `0.14.0`. |
| [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/) | Required (`2.12.3` tested) | Expands placeholders in menu text and conditions and registers XaliMenu's `%xmenu_...%` expansion. |

## Installing the plugin

1. Download `xali-menu-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-menu/releases) (or build from source below).
2. Place both the PlaceholderAPI jar and the XaliMenu jar in your server's `plugins/` folder.
3. Start the server. On first start, XaliMenu creates:
   - `plugins/XaliMenu/config.yml`
   - `plugins/XaliMenu/language/en-us.yml`
   - `plugins/XaliMenu/menus/example.conf` and `example-pages.conf`
   - `plugins/XaliMenu/extensions/`
   - `plugins/XaliMenu/xalimenu.db` (SQLite database for local variables)
4. Check the startup log to confirm detected integrations:

```text
Item sources: nexo, hdb; economy: yes; skins: SkinsRestorer; player inventory: PacketEvents; bedrock: Floodgate
```

> [!TIP]
> XaliMenu loads at `POSTWORLD` and reads menu files only after every plugin has enabled. Addon actions, conditions, catalogs, and item sources registered in other plugins' `onEnable` are always available before menus are parsed.

## Optional integrations

All plugins below are optional soft dependencies (`required = false`, loaded before XaliMenu when installed).

| Plugin | Purpose |
|---|---|
| **VaultUnlocked** (or **Vault**) | Enables `money` conditions and actions (including multiple currencies with VaultUnlocked) and Vault `permission`/`group` hooks. |
| **LuckPerms** | Enables the `meta` action for setting or removing LuckPerms user metadata. |
| **Nexo** | Enables the `nexo:<id>` item source, `<glyph:id>` and `<shift:n>` tags in text and titles, live pack reload updates, and web editor pack/glyph discovery. |
| **ItemsAdder** | Enables `itemsadder:<ns>:<id>` and `ia:<ns>:<id>` item sources, font images and pixel offsets (`:ns:id:`, `:offset_N:`, `%img_ns:id%`, `%img_offset_N%`, `<glyph:ns:id>`, `<shift:N>`), automatic refresh on `ItemsAdderLoadDataEvent`, and web editor discovery. **Paper only** (see [Troubleshooting](Troubleshooting)). |
| **HeadDatabase** | Enables the `hdb:<id>` item source as well as `head:hdb:<id>` and `skull = "hdb:<id>"`. |
| **SkinsRestorer** | Resolves player skins for `head:<player>` (applied skin first, then stored skin) and enables the `skin` and `skin-reset` actions. |
| **PacketEvents** or **ProtocolLib** | Enables `inventory-slots` packet overlays in the player's inventory. PacketEvents is preferred if both are installed. |
| **Floodgate** or **Geyser-Spigot** | Detects Bedrock players (OS, device kind, input mode, Classic/Pocket UI) and renders native Cumulus forms (`SimpleForm`, `ModalForm`, `CustomForm`, action pickers, and `input` text forms). Floodgate is preferred when both are present; Geyser-Spigot serves as fallback for Bedrock players on Java accounts. |
| **ViaVersion** | Reports client protocol versions so Java clients older than 1.21.6 automatically fall back from dialogs to anvil/inventory/chat, and triggers next-tick inventory resyncs for translated 1.13–1.21.4 clients (pair with a ViaBackwards build containing PR #1243 for 1.13–1.16.5). |
| **WorldGuard** | Enables `region-enter` and `region-leave` activators and the `region` condition. |
| **FancyNpcs** | Enables the `npc` activator. Citizens is not supported; use `entity` for entity-backed NPCs. |

### Database for shared variables

Local variables always use SQLite (`plugins/XaliMenu/xalimenu.db`). To share variables across multiple servers (`store: network`), configure a **MariaDB** or **MySQL** database in `config.yml` (see [Configuration](Configuration#database-and-shared-variables)).

> [!WARNING]
> Set `database.type: mariadb` when using MariaDB (especially MariaDB 11+). Using `database.type: mysql` against MariaDB breaks Exposed's metadata query and prevents the plugin from enabling.

## Building from source

XaliMenu builds as part of the Xali Gradle workspace (`Kotlin 2.4.21`, `Gradle 9.9.2`, `Java 25`). Run Gradle from the workspace root:

```console
user $ ./gradlew :menu:paper:shadowJar
```

The shaded plugin jar is output to `build/libs/menu/xali-menu-<version>-paper.jar`. The API module (`net.xalitoria.menu:api`) is shaded into the plugin jar with `minimize` excluding it so addon plugins resolve it through Paper's `join-classpath`.

To run a local Folia dev server with PlaceholderAPI and VaultUnlocked downloaded automatically:

```console
user $ ./gradlew :menu:paper:runServer
```

To run the unit test suites without starting a server:

```console
user $ ./gradlew :menu:api:test :menu:paper:test :menu:editor:test
user $ node --test menu/editor/web/test/
```

## Removing XaliMenu

Delete `xali-menu-<version>-paper.jar` from `plugins/`. The `plugins/XaliMenu/` directory (menus, extensions, and local SQLite data) and any MariaDB/MySQL `<prefix>variable` and `<prefix>revision` tables are preserved. Other plugins that ship menus depending on XaliMenu (such as XaliFriends or XaliRedeem) report their menus unavailable until XaliMenu is reinstalled or their menu files are removed.
