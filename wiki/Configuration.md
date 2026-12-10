# Configuration

This page covers directory layout, common `config.yml` profiles, all configuration keys, `language/<language>.yml`, and runtime refresh behavior.

## Folder structure

```text
plugins/XaliMenu/
├── config.yml                  # Core settings, database, variables, editor/relay, Bedrock defaults
├── language/
│   └── en-us.yml               # Plugin messages (selected by `language` in config.yml)
├── menus/
│   ├── example.conf            # Generated on first start
│   ├── example-pages.conf      # Generated on first start
│   └── shop/
│       └── food.conf           # Subfolders define namespaces (shop:food)
├── extensions/
│   └── <name>.jar              # Standalone extension jars loaded at startup or /xmenu extensions reload
├── cache/
│   └── game/                   # Cached Mojang font zips (e.g. unifont.zip) used by the web editor
└── xalimenu.db                 # SQLite database for `local` variables
```

Plugins and extensions can also register menu directories outside `plugins/XaliMenu/menus/` via `XaliMenuApi.registerMenuFolder` or `ExtensionContext.registerMenuFolder` (for example `plugins/XaliCrates/menus/` as `xalicrates:<name>`). See [Menu Format](Menu-Format#namespaces) and [Public API](Public-API#registering-plugin-menu-folders).

> [!NOTE]
> XaliMenu writes `config.yml` and `language/<language>.yml` only when missing and **never overwrites existing files**. Missing keys use defaults. To generate a fresh file with all keys and comments, rename the existing file and run `/xmenu reload`. If an edited YAML file fails to parse on reload, XaliMenu logs the error and keeps the previous working configuration.

## Common setups

### Single server (SQLite + encrypted relay)

**File:** `plugins/XaliMenu/config.yml`
```yaml
debug: false
language: en-us
click-cooldown: 150

database:
  type: sqlite
  table-prefix: xalimenu_
  sqlite:
    file: xalimenu.db

variables:
  default: local
  rules:
    - { match: 'tmp_*', store: memory }

editor:
  enabled: false
  site: https://menu.xali.to
  session-minutes: 60
  verify-ip: admin
  relay:
    url: https://menu.xali.to/relay
    trust-ip: true

bedrock:
  default-mode: touch-form
  input-forms: true
  click-fallback: true
```

### Multi-server variable sharing (MariaDB)

Variables matching `net_*` sync across all servers connected to the same database; `tmp_*` stay in memory; all others stay local in SQLite.

**File:** `plugins/XaliMenu/config.yml`
```yaml
database:
  type: mariadb
  table-prefix: xalimenu_
  sqlite:
    file: xalimenu.db
  mysql:
    host: db.internal.example.com
    port: 3306
    database: xalimenu
    username: xalimenu
    password: "password"

variables:
  default: local
  rules:
    - { match: 'tmp_*', store: memory }
    - { match: 'net_*', store: network }
  poll-interval: 1000
```

> [!WARNING]
> Changes to `database` settings or `variables.rules` require a full server restart and do not migrate existing values between stores.

### Web editor via direct HTTPS reverse proxy

Use this only when exposing the plugin's built-in HTTP server behind nginx or Caddy instead of the default encrypted relay (see [Web Editor and Relay](Web-Editor-and-Relay)).

**File:** `plugins/XaliMenu/config.yml`
```yaml
editor:
  enabled: true
  host: 127.0.0.1
  port: 8123
  public-url: "https://menu-api.example.com"
  site: https://menu.xali.to
  session-minutes: 60
  verify-ip: admin
  trust-proxy: true
  trust-cloudflare: false
  pack: ""
  pack-url: ""
```

## Full `config.yml` reference

**File:** `plugins/XaliMenu/config.yml`
```yaml
debug: false
language: en-us
click-cooldown: 150

database:
  type: sqlite
  table-prefix: xalimenu_
  sqlite:
    file: xalimenu.db
  mysql:
    host: localhost
    port: 3306
    database: xalimenu
    username: root
    password: ""

variables:
  default: local
  rules:
    - { match: 'tmp_*', store: memory }
    - { match: 'net_*', store: network }
  poll-interval: 1000

editor:
  enabled: false
  host: 127.0.0.1
  port: 8123
  public-url: ""
  site: https://menu.xali.to
  session-minutes: 60
  verify-ip: admin
  trust-proxy: false
  trust-cloudflare: false
  pack: ""
  pack-url: ""
  relay:
    url: https://menu.xali.to/relay
    token: ""
    trust-ip: true

bedrock:
  default-mode: inventory
  input-forms: true
  click-fallback: true
  pocket-inventory-overlay: false
  strip-private-use-title: true
  icon-url: ""
```

### Core settings

| Key | Default | Description |
|---|---|---|
| `debug` | `false` | Logs detailed diagnostics and full stack traces on config errors. |
| `language` | `"en-us"` | Loads `plugins/XaliMenu/language/<language>.yml`. Must not be blank. |
| `click-cooldown` | `150` | Minimum milliseconds between clicks per player (`>= 0`). Closer clicks are ignored. |

### Database and shared variables

| Key | Default | Description |
|---|---|---|
| `database.type` | `sqlite` | `sqlite`, `mariadb`, or `mysql`. Use `mariadb` for MariaDB (required for MariaDB 11+). |
| `database.table-prefix` | `"xalimenu_"` | Prefix for `<prefix>variable` and `<prefix>revision` tables (letters, digits, underscore). Changing it starts new tables and requires a restart. |
| `database.sqlite.file` | `"xalimenu.db"` | Local SQLite file under `plugins/XaliMenu/`. Always used for `local` variables. |
| `database.mysql.*` | `database: xalimenu` | Connection settings for `mariadb` / `mysql`. |
| `variables.default` | `local` | Default store when no rule matches: `memory` (cleared on restart), `local` (SQLite), or `network` (MariaDB/MySQL). |
| `variables.rules` | `[]` | Ordered `{ match: '<glob>', store: memory\|local\|network }` rules (`*` any text, `?` one character; first match wins). Requires a restart; does not migrate data. |
| `variables.poll-interval` | `1000` | Milliseconds between shared database polls for peer changes (`>= 50`). |

#### Shared (`network`) variable behavior

- If `database.type` is `sqlite`, `network` rules fall back to `local` with a startup warning.
- SQLite loads synchronously at startup; `network` databases connect in the background (5-second timeout, retrying every 2, 4, ... up to 30 seconds) so startup is never blocked.
- While the shared database is disconnected, `network` variables are unavailable: `/xvar` and the `variable` action refuse writes, the API returns `false`, and PlaceholderAPI leaves `%xmenu_var_<name>%` unexpanded (even with `:<default>`). Checks such as `claimed == 0` fail closed instead of passing.
- Writes take a serialized revision lock in `<prefix>revision` so concurrent increments across servers add up without overwriting. Removals remain in the revision log for 10 minutes so peers see deletions. Keep server clocks synchronized for expiries.
- Failed writes during transient outages are queued and retried; shutdown waits up to 5 seconds per store to flush pending writes.

### Editor and relay settings

| Key | Default | Description |
|---|---|---|
| `editor.enabled` | `false` | Enables the direct HTTP server on `host:port`. Keep `false` to use the outbound encrypted relay. |
| `editor.host` | `"127.0.0.1"` | Bind address when `editor.enabled` is `true`. Keep on loopback behind an HTTPS reverse proxy. |
| `editor.port` | `8123` | Direct HTTP port (`1..65535`). |
| `editor.public-url` | `""` | External HTTPS URL of your reverse proxy (e.g. `https://menu-api.example.com`). Empty uses `http://<host>:<port>`. |
| `editor.site` | `"https://menu.xali.to"` | Allowed editor origin (`localhost` / `127.0.0.1` are also permitted for local testing). |
| `editor.session-minutes` | `60` | Lifetime of `/xmenu edit` and `/xmenu share` links in minutes (`>= 1`). |
| `editor.verify-ip` | `admin` | IP check on `/xmenu edit` saves: `admin` (browser IP matches an online `xalimenu.admin` player and no non-admin player), `owner` (matches the creator), or `off`. Unmatched saves are held in `/xmenu edits`. |
| `editor.trust-proxy` | `false` | Reads browser IP from `X-Forwarded-For` when direct HTTP runs behind a local reverse proxy (`127.0.0.1`/`::1`). |
| `editor.trust-cloudflare` | `false` | Also reads `CF-Connecting-IP` when `trust-proxy` is `true` (enable only when all traffic arrives via Cloudflare). |
| `editor.pack` | `""` | Path to a resource pack `.zip`. Empty auto-detects Nexo, Oraxen, or ItemsAdder in that order. |
| `editor.pack-url` | `""` | Public HTTPS URL of your resource pack (CORS required). Empty checks Nexo/ItemsAdder for a hosted URL before serving chunks directly. |
| `editor.relay.url` | `"https://menu.xali.to/relay"` | Outbound encrypted relay URL for `/xmenu edit` and `/xmenu share`. Set to `""` to disable. |
| `editor.relay.token` | `""` | Optional bearer token for a private self-hosted relay (`XM_RELAY_TOKEN`). |
| `editor.relay.trust-ip` | `true` | Trusts client IP metadata from an `https://` or loopback relay for `verify-ip`. Set to `false` for untrusted third-party relays. |

See [Web Editor and Relay](Web-Editor-and-Relay) for proxy and security details.

### Bedrock settings

| Key | Default | Description |
|---|---|---|
| `bedrock.default-mode` | `inventory` | Default display when a menu omits `bedrock`: `inventory` (chest GUI), `touch-form` (`SimpleForm` for touch/controller/Pocket UI, chest GUI for PC Classic UI), or `always-form` (`SimpleForm` for all Bedrock players). Menus with `accept` slots stay inventories unless a form mode is explicitly set. |
| `bedrock.input-forms` | `true` | Uses a native Bedrock `CustomForm` for `input` actions when `mode` is `AUTO` or `FORM`. |
| `bedrock.click-fallback` | `true` | On Bedrock chest menus, runs an item's sole click handler or opens an action picker when multiple click handlers exist. |
| `bedrock.pocket-inventory-overlay` | `false` | Sends `inventory-slots` overlays to Bedrock Pocket UI players (disabled by default due to Pocket UI rendering issues). |
| `bedrock.strip-private-use-title` | `true` | Strips Private Use Area font glyphs from Bedrock inventory titles when `bedrock.title` is not set. |
| `bedrock.icon-url` | `""` | Optional HTTPS URL template for vanilla form icons, replacing `{material}` with the lowercase key (e.g. `https://example.com/icons/{material}.png`). Empty uses Bedrock's built-in `textures/...` paths. |

## `language/<language>.yml`

Player-visible plugin messages live in `plugins/XaliMenu/language/<language>.yml` (default `en-us.yml`).

- **Formatting**: Supports `&` codes, `&#RRGGBB`, CMI gradients (`{#a0a>}text{#fff<}`), and MiniMessage.
- **Named placeholders**: Available placeholders are listed in `# Placeholders: ...` comments above each key (e.g. `{menu}`, `{player}`, `{count|number}`, `{count|plural:menu,menus}`). Player input passes through `SafeFiller` to block color or click injection.
- **Display limits**: `commands.tools.inspect-shown` (default `30`) caps `/xmenu inspect` chat lines (console always receives all lines); `commands.import.notes-shown` (default `8`) caps DeluxeMenus import warnings in chat.

> [!IMPORTANT]
> Versions up to `0.11` used positional placeholders (`{0}`, `{1}`). Current versions use named placeholders only. When upgrading from `0.11` or earlier, update the language file or rename it and run `/xmenu reload` to generate a new one.

## Performance and refresh behavior

- **Click throttling**: `click-cooldown` (default `150` ms) drops rapid double-clicks per player before gates or actions run.
- **Targeted refreshes**: When `refresh` is set (e.g. `refresh = "2s"`), only items with `update = true` (plus dynamic titles and `view` gates) rebuild; static items remain unchanged.
- **Reactive variable redraws**: Open menus referencing variable placeholders (`%xmenu_var_...%`, `%xmenu_varp_...%`, etc.) subscribe to variable changes and redraw about 100 ms later with burst coalescing. No `refresh` timer is needed for live variable updates.
- **Folia thread safety**: Menu views, item building, gates, conditions, catalogs, animations, and Bedrock/dialog callbacks run on the viewer's region thread. Console commands dispatch to the global thread.
