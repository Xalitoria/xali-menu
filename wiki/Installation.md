# Installation

This page covers requirements, plugin installation, optional integrations, database setup, and building from source.

## Requirements

| Requirement | Version | Notes |
|---|---|---|
| Server | [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) 26.x | Targets `api-version: 26.2`; `folia-supported: true`. |
| Java | Java 25 | Required by Paper/Folia 26.x and XaliMenu `0.15.0`. |
| [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/) | Required (`2.12.3` tested) | Evaluates placeholders in text/conditions and registers `%xmenu_...%`. |

## Installing the plugin

1. Download `xali-menu-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-menu/releases) or build from source.
2. Copy the PlaceholderAPI jar and the XaliMenu jar into `plugins/`.
3. Start the server. First startup generates:
   - `plugins/XaliMenu/config.yml`
   - `plugins/XaliMenu/language/en-us.yml`
   - `plugins/XaliMenu/menus/example.conf` and `example-pages.conf`
   - `plugins/XaliMenu/extensions/`
   - `plugins/XaliMenu/xalimenu.db` (local SQLite variable store)
4. Check the startup log to verify detected integrations:

```text
Item sources: nexo, hdb; economy: yes; skins: SkinsRestorer; player inventory: PacketEvents; bedrock: Floodgate
```

> [!TIP]
> XaliMenu loads at `POSTWORLD` and parses menus only after every plugin has enabled. Addon actions, conditions, catalogs, and item sources registered during `onEnable` are always available before menus load.

## Optional integrations

All plugins below are soft dependencies (`required = false`). XaliMenu detects them automatically on startup.

| Plugin | Integration |
|---|---|
| **[VaultUnlocked](https://modrinth.com/plugin/vaultunlocked)** / **[Vault](https://www.spigotmc.org/resources/vault.34315/)** | `money` conditions/actions (multi-currency with VaultUnlocked) and Vault `permission`/`group` hooks. |
| **[LuckPerms](https://luckperms.net/download)** | `meta` action for setting or removing LuckPerms user metadata. |
| **[Nexo](https://polymart.org/product/6901/nexo)** | `nexo:<id>` item source, `<glyph:id>` / `<shift:n>` tags, live pack reload updates, and web editor pack discovery. |
| **[ItemsAdder](https://www.spigotmc.org/resources/itemsadder.73355/)** | `itemsadder:<ns>:<id>` and `ia:<ns>:<id>` item sources, font images and offsets (`:ns:id:`, `:offset_N:`, `%img_ns:id%`, `%img_offset_N%`, `<glyph:ns:id>`, `<shift:N>`), refresh on `ItemsAdderLoadDataEvent`, and web editor discovery. **[Paper](https://papermc.io/downloads/paper) only** (see [Troubleshooting](Troubleshooting#itemsadder-items-do-not-appear-on-folia)). |
| **[HeadDatabase](https://www.spigotmc.org/resources/head-database.14280/)** | `hdb:<id>` item source, plus `head:hdb:<id>` and `skull = "hdb:<id>"`. |
| **[SkinsRestorer](https://modrinth.com/plugin/skinsrestorer)** | Resolves skins for `head:<player>` (applied skin, then stored skin) and enables `skin` and `skin-reset` actions. |
| **[PacketEvents](https://modrinth.com/plugin/packetevents)** / **[ProtocolLib](https://github.com/dmulloy2/ProtocolLib/releases)** | Enables `inventory-slots` packet overlays in the player's own inventory. PacketEvents is preferred if both are installed. |
| **[Floodgate](https://geysermc.org/download/?project=floodgate)** / **[Geyser-Spigot](https://geysermc.org/download/)** | Detects Bedrock clients (OS, device kind, input mode, Classic/Pocket UI) and renders Cumulus forms (`SimpleForm`, `ModalForm`, `CustomForm`, action pickers, `input` forms). Floodgate is preferred; Geyser-Spigot covers Bedrock players on Java accounts. |
| **[ViaVersion](https://modrinth.com/plugin/viaversion)** | Reports client protocol versions for older-Java (< 1.21.6) dialog fallbacks and next-tick inventory resyncs on 1.13–1.21.4 clients (pair with a [ViaBackwards](https://modrinth.com/plugin/viabackwards) build containing PR #1243 for 1.13–1.16.5). |
| **[WorldGuard](https://enginehub.org/worldguard)** | `region-enter` and `region-leave` activators and the `region` condition. |
| **[FancyNpcs](https://modrinth.com/plugin/fancynpcs)** | `npc` activator. Citizens is not supported; use the `entity` activator for entity-backed NPCs. |

### Database for shared variables

Local variables use SQLite (`plugins/XaliMenu/xalimenu.db`) with no configuration. To share `network` variables across servers, configure MariaDB or MySQL:

**File:** `plugins/XaliMenu/config.yml`
```yaml
database:
  type: mariadb
  table-prefix: xalimenu_
  mysql:
    host: 127.0.0.1
    port: 3306
    database: xalimenu
    username: xalimenu
    password: "password"
```

See [Configuration](Configuration#database-and-shared-variables) for variable routing rules.

> [!WARNING]
> Set `database.type: mariadb` when connecting to MariaDB (especially MariaDB 11+). Using `database.type: mysql` against MariaDB breaks Exposed's metadata query and prevents the plugin from enabling.

## Building from source

Requires Java 25. The repository includes the Gradle wrapper (`Kotlin 2.4.21`, `Gradle 9.9.2`):

```console
user $ git clone https://github.com/Xalitoria/xali-menu.git
user $ cd xali-menu
user $ ./gradlew :paper:shadowJar
```

The shaded plugin jar is written to `paper/build/libs/xali-menu-<version>-paper.jar`. The API module (`net.xalitoria.menu:api`) is bundled in the jar with `minimize` excluding it so addon plugins resolve it via Paper's `join-classpath`.

Start a local dev server (downloads PlaceholderAPI and VaultUnlocked automatically):

```console
user $ ./gradlew :paper:runServer
```

Run unit tests without starting a server:

```console
user $ ./gradlew test
user $ node --test editor/web/test/
```

## Removing XaliMenu

Delete `xali-menu-<version>-paper.jar` from `plugins/`. The `plugins/XaliMenu/` directory (menus, extensions, SQLite database) and any MariaDB/MySQL `<prefix>variable` and `<prefix>revision` tables are preserved. Other plugins that ship XaliMenu menus (such as XaliFriends or XaliRedeem) report those menus unavailable until XaliMenu is reinstalled.
