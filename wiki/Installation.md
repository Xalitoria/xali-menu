# Installation

This page covers requirements, installing XaliMenu, optional plugin integrations, setting up a database for shared variables, and building from source.

## Requirements

| Requirement | Version | Notes |
|---|---|---|
| Server | [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) `26.2+` | Fully Folia-safe. |
| Java | Java 25 | Required by Paper/Folia `26.2+` and XaliMenu. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | **Required** (`2.12.3` tested) | Fills placeholders in menus and conditions, and adds `%xmenu_...%` placeholders. |

## Installing the Plugin

1. Download `xali-menu-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-menu/releases) or build it from source.
2. Put **PlaceholderAPI** and `xali-menu-<version>-paper.jar` into `plugins/`.
3. Start the server. First startup creates:
   - `plugins/XaliMenu/config.yml`
   - `plugins/XaliMenu/language/en-us.yml`
   - `plugins/XaliMenu/menus/example.conf` and `example-pages.conf`
   - `plugins/XaliMenu/extensions/`
   - `plugins/XaliMenu/xalimenu.db` (local SQLite variable store)
4. Check the startup log to confirm detected integrations:

   ```text
   Item sources: nexo, hdb; economy: yes; skins: SkinsRestorer; player inventory: PacketEvents; bedrock: Floodgate
   ```

> [!TIP]
> XaliMenu loads all menus after every other plugin finishes enabling. Custom actions, conditions, catalogs, and items added by other plugins are always ready before menus are read.

## Optional Integrations

All plugins below are optional. XaliMenu detects them automatically on startup.

| Plugin | What It Adds |
|---|---|
| **[VaultUnlocked](https://modrinth.com/plugin/vaultunlocked)** / **[Vault](https://www.spigotmc.org/resources/vault.34315/)** | `money` actions and checks (multi-currency with VaultUnlocked) plus `permission` and `group` hooks. |
| **[LuckPerms](https://luckperms.net/download)** | `meta` action to set or remove LuckPerms user metadata. |
| **[Nexo](https://polymart.org/product/6901/nexo)** | `nexo:<id>` items, `<glyph:id>` and `<shift:n>` icons, live pack reload updates, and web editor pack detection. |
| **[ItemsAdder](https://www.spigotmc.org/resources/itemsadder.73355/)** | `itemsadder:<ns>:<id>` and `ia:<ns>:<id>` items, font images and offsets (`:ns:id:`, `:offset_N:`, `%img_ns:id%`, `%img_offset_N%`, `<glyph:ns:id>`, `<shift:N>`), automatic refresh when ItemsAdder finishes loading, and web editor detection. **[Paper](https://papermc.io/downloads/paper) only** (see [Troubleshooting](Troubleshooting#itemsadder-items-do-not-appear-on-folia)). |
| **[HeadDatabase](https://www.spigotmc.org/resources/head-database.14280/)** | `hdb:<id>` items, plus `head:hdb:<id>` and `skull = "hdb:<id>"`. |
| **[SkinsRestorer](https://modrinth.com/plugin/skinsrestorer)** | Loads skins for `head:<player>` and adds `skin` and `skin-reset` actions. |
| **[PacketEvents](https://modrinth.com/plugin/packetevents)** / **[ProtocolLib](https://github.com/dmulloy2/ProtocolLib/releases)** | Enables `inventory-slots` overlays in the player's own inventory. PacketEvents is preferred if both are installed. |
| **[Floodgate](https://geysermc.org/download/?project=floodgate)** / **[Geyser-Spigot](https://geysermc.org/download/)** | Detects Bedrock players (OS, device, input mode, Classic/Pocket UI) and renders native Bedrock forms and click pickers. Floodgate is used first; Geyser-Spigot covers Bedrock players using Java accounts. |
| **[ViaVersion](https://modrinth.com/plugin/viaversion)** | Detects older Java clients (< 1.21.6) for dialog fallbacks and smooth inventory resyncs on 1.13–1.21.4 clients (pair with a recent [ViaBackwards](https://modrinth.com/plugin/viabackwards) build for 1.13–1.16.5). |
| **[WorldGuard](https://enginehub.org/worldguard)** | `region-enter` and `region-leave` triggers and the `region` condition. |
| **[FancyNpcs](https://modrinth.com/plugin/fancynpcs)** | `npc` trigger. Citizens is not supported; use the `entity` trigger for entity-based NPCs. |

## Database Setup

Choose SQLite for a single server, or MariaDB/MySQL to share `network` variables across a multi-server network.

### SQLite

Local variables work right away in `plugins/XaliMenu/xalimenu.db` with no setup needed:

**File:** `plugins/XaliMenu/config.yml`
```yaml
database:
  type: sqlite                 # Local database file (default)
  table-prefix: xalimenu_      # Prefix added to variable tables
  sqlite:
    filename: xalimenu.db      # File saved inside plugins/XaliMenu/
```

### MariaDB / MySQL

To sync `network` variables across multiple servers, point every server at the same MariaDB or MySQL host (use a shared private address like `db.internal`, not `127.0.0.1`, unless every server runs on the same machine) and add at least one `network` rule under `variables.rules`:

**File:** `plugins/XaliMenu/config.yml`
```yaml
database:
  type: mariadb                           # "mariadb", "mysql", or "postgresql" ("postgres")
  table-prefix: xalimenu_                 # Must match across all servers sharing variables
  remote:
    host: db.internal                     # Shared private database address
    port: 3306                            # 3306 for MariaDB/MySQL, 5432 for PostgreSQL
    database: xalimenu                    # Database name
    username: xalimenu                    # Database username
    password: "replace-with-strong-pass"  # Replace this placeholder password!
    use-ssl: false                        # Set true to require encrypted TLS connections
    pool-size: 10                         # Maximum open database connections

variables:
  default: local
  rules:
    - { match: 'net_*', store: network }  # Share every net_* variable across servers
```

### Database Notes

> [!WARNING]
> Always set `database.type: mariadb` when using MariaDB (especially MariaDB 11+). Using `database.type: mysql` against MariaDB breaks table setup and stops the plugin from starting.

- **Restart and test sync**: After saving `database` or `variables.rules`, restart every server. To verify sync, run `/xvar set net_test hello` on Server A, wait a second, and run `/xvar get net_test` on Server B.
- See [Configuration](Configuration#database-and-shared-variables) for how to route variables to `memory`, `local`, or `network`.

## Building from Source

Requires Java 25. The repository includes the Gradle wrapper (`Kotlin 2.5.0`, `Gradle 9.9.4`):

```bash
git clone https://github.com/Xalitoria/xali-menu.git
cd xali-menu
./gradlew :paper:shadowJar
```

The built plugin jar is saved to `build/libs/xali-menu-<version>-paper.jar`. It already includes `net.xalitoria.menu:api`, so addon plugins can compile against it without packing a second copy inside their own jar.

Start a local test server (downloads PlaceholderAPI and VaultUnlocked automatically):

```bash
./gradlew :paper:runServer
```

Run unit and web editor tests without starting a server:

```bash
./gradlew test
node --test editor/web/test/
```

## Removing XaliMenu

Delete `xali-menu-<version>-paper.jar` from `plugins/`. Your `plugins/XaliMenu/` folder (menus, extensions, SQLite file) and any MariaDB/MySQL `<prefix>variable` and `<prefix>revision` tables stay untouched. Plugins that ship XaliMenu menus (such as [XaliFriends](https://wiki.xalitoria.com/xali-friends/) or [XaliRedeem](https://wiki.xalitoria.com/xali-redeem/)) simply hide those menus until XaliMenu is installed again.
