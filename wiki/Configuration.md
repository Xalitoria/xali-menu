# Configuration

This page documents `config.yml`, `language/<language>.yml`, XaliMenu's directory layout, variable stores, web editor and relay settings, Bedrock defaults, and refresh/performance behavior.

## Folder structure

```text
plugins/XaliMenu/
├── config.yml                  # Core settings, database, variables, editor/relay, and Bedrock defaults
├── language/
│   └── en-us.yml               # All plugin messages (named by config.yml `language`)
├── menus/
│   ├── example.conf            # Generated on first start
│   ├── example-pages.conf      # Generated on first start
│   └── shop/
│       └── food.conf           # Subfolders create namespaces (shop:food)
├── extensions/
│   └── <name>.jar              # Standalone extension jars loaded at startup or /xmenu extensions reload
├── cache/
│   └── game/                   # Cached Mojang font zips (such as unifont.zip) fetched on demand by the web editor
└── xalimenu.db                 # SQLite database for `local` variables
```

Other plugins and extensions can also register their own menu directories outside `plugins/XaliMenu/menus/` via `XaliMenuApi.registerMenuFolder` or `ExtensionContext.registerMenuFolder` (for example `plugins/XaliCrates/menus/` as `xalicrates:<name>`). See [Menu Format](Menu-Format#namespaces) and [Public API](Public-API#registering-plugin-menu-folders).

> [!NOTE]
> XaliMenu writes `config.yml` and `language/<language>.yml` with defaults only when missing and **never overwrites existing YAML files**. Your comments and formatting stay intact. New settings added in later versions use their defaults until you add them; to generate a fresh file with every key and comment, rename the existing file and run `/xmenu reload`. If an edited YAML file fails to parse or validate on `/xmenu reload`, XaliMenu logs a clean error summary and keeps the previous working configuration.

## `config.yml`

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
| `debug` | `false` | Logs detailed plugin diagnostics and full stack traces on config errors. |
| `language` | `"en-us"` | Loads `plugins/XaliMenu/language/<language>.yml`. Must not be blank. |
| `click-cooldown` | `150` | Minimum milliseconds between processed clicks per player (`>= 0`). Closer clicks are ignored. |

### Database and shared variables

| Key | Default | Description |
|---|---|---|
| `database.type` | `sqlite` | `sqlite`, `mariadb`, or `mysql`. Always use `mariadb` for MariaDB servers (required for MariaDB 11+). |
| `database.table-prefix` | `"xalimenu_"` | Prefix for `<prefix>variable` and `<prefix>revision` tables (letters, digits, underscore). Changing it starts with new tables and requires a restart. |
| `database.sqlite.file` | `"xalimenu.db"` | Local SQLite file under `plugins/XaliMenu/`. Always used for `local` store variables. |
| `database.mysql.*` | `database: xalimenu` | Connection settings for shared `mariadb` / `mysql` databases. |
| `variables.default` | `local` | Default store when no rule matches: `memory` (lost on restart), `local` (this server's SQLite file), or `network` (shared MariaDB/MySQL). |
| `variables.rules` | `[]` | Ordered list of `{ match: '<glob>', store: memory\|local\|network }`. Supports `*` (any text) and `?` (one character). First match wins. Changing rules requires a restart and does not migrate existing data. |
| `variables.poll-interval` | `1000` | Milliseconds between polls of the shared database for changes written by other servers (`>= 50`). |

#### How shared (`network`) variables behave

- If `database.type` is `sqlite`, `network` rules fall back to `local` with a startup warning.
- The local SQLite file loads synchronously at startup, while the shared `network` database connects **in the background** (5-second timeout, retrying at 2, 4, ... up to 30 seconds) so a slow or unreachable database never stalls server startup.
- Until the shared database connects, `network` variables are **unavailable**: `/xvar` and the `variable` action refuse changes, the API returns `false`, and PlaceholderAPI leaves `%xmenu_var_<name>%` **unexpanded** (even if `:<default>` is specified). Conditions such as `claimed == 0` therefore fail closed instead of passing accidentally.
- Every shared write takes a serialized revision lock in `<prefix>revision`, so concurrent increments from two servers add up rather than overwriting each other. Removals are retained in the revision log for 10 minutes so peers observe deletions. Server clocks should agree for variable expiries.
- Failed writes due to transient database outages are queued and retried; on shutdown XaliMenu waits up to 5 seconds per store to flush pending writes.

### Editor and relay settings

| Key | Default | Description |
|---|---|---|
| `editor.enabled` | `false` | Enables the plugin's built-in direct HTTP server on `host:port`. Leave `false` to use the default outbound encrypted relay. |
| `editor.host` | `"127.0.0.1"` | Bind address when `editor.enabled` is `true`. Keep on loopback behind an HTTPS reverse proxy. |
| `editor.port` | `8123` | Port for the direct HTTP endpoint (`1..65535`). |
| `editor.public-url` | `""` | External HTTPS URL of your reverse proxy (e.g. `https://menu-api.example.com`). Empty uses `http://<host>:<port>`. |
| `editor.site` | `"https://menu.xali.to"` | Allowed editor origin (plus `localhost` / `127.0.0.1` for local development). |
| `editor.session-minutes` | `60` | Lifetime of `/xmenu edit` and `/xmenu share` links in minutes (`>= 1`). |
| `editor.verify-ip` | `admin` | IP check on `/xmenu edit` saves: `admin` (browser IP must match an online `xalimenu.admin` player and no non-admin player), `owner` (must match the exact creator), or `off`. Unmatched saves are held in `/xmenu edits`. |
| `editor.trust-proxy` | `false` | For direct HTTP behind a local reverse proxy (`127.0.0.1`/`::1`): read browser IP from `X-Forwarded-For`. |
| `editor.trust-cloudflare` | `false` | Also honor `CF-Connecting-IP` when `trust-proxy` is `true` (enable only when traffic arrives exclusively via Cloudflare). |
| `editor.pack` | `""` | Path to a resource pack `.zip` for the web editor. Empty auto-detects Nexo, Oraxen, or ItemsAdder packs in that order. |
| `editor.pack-url` | `""` | Public HTTPS URL of your resource pack (e.g. S3/CDN with CORS enabled). Empty asks Nexo/ItemsAdder for its hosted URL before falling back to range-based server serving. |
| `editor.relay.url` | `"https://menu.xali.to/relay"` | Outbound encrypted relay URL for `/xmenu edit` and `/xmenu share`. Set to `""` to disable the relay. |
| `editor.relay.token` | `""` | Optional bearer token for a private self-hosted relay (`XM_RELAY_TOKEN`). |
| `editor.relay.trust-ip` | `true` | Trust client IP metadata reported by an `https://` or loopback relay for `verify-ip`. Set to `false` for untrusted third-party relays. |

See [Web Editor and Relay](Web-Editor-and-Relay) for full setup and security details.

### Bedrock settings

| Key | Default | Description |
|---|---|---|
| `bedrock.default-mode` | `inventory` | Default display when a menu has no explicit `bedrock` form settings: `inventory` (chest window), `touch-form` (`SimpleForm` for touch/controller/Pocket UI, chest window for Bedrock PC Classic UI), or `always-form` (`SimpleForm` for all Bedrock players). Menus with `accept` slots remain inventories unless a form mode is explicitly requested. |
| `bedrock.input-forms` | `true` | Uses a native Bedrock `CustomForm` for `input` actions when `mode` is `AUTO` or `FORM`. |
| `bedrock.click-fallback` | `true` | On Bedrock inventory menus, falls back to an item's sole click handler or opens an action-picker form when multiple click handlers exist. |
| `bedrock.pocket-inventory-overlay` | `false` | Whether to send `inventory-slots` packet overlays to Bedrock Pocket UI players (disabled by default because Pocket UI handles them poorly). |
| `bedrock.strip-private-use-title` | `true` | Strips Private Use Area font glyphs (Java resource-pack shifts/overlays) from Bedrock inventory titles when `bedrock.title` is not set. |
| `bedrock.icon-url` | `""` | Optional HTTPS URL template for vanilla item icons on Bedrock forms, replacing `{material}` with the lowercase key (e.g. `https://example.com/icons/{material}.png`). Empty uses Bedrock's built-in `textures/...` paths. |

## `language/<language>.yml`

Every player-facing message lives in `plugins/XaliMenu/language/<language>.yml` (default `en-us.yml`).

- **Formatting**: Supports legacy `&` codes, hex (`&#RRGGBB`), CMI gradients (`{#a0a>}text{#fff<}`), and MiniMessage tags.
- **Named placeholders**: Messages use named placeholders documented in the `# Placeholders: ...` comment above each key (for example `{menu}`, `{player}`, `{count|number}`, `{count|plural:menu,menus}`). Player-supplied text is passed through `SafeFiller` so it cannot inject colors or click events.
- **Display limits**: `commands.tools.inspect-shown` (default `30`) caps how many lines `/xmenu inspect` prints in chat (the console always receives all lines); `commands.import.notes-shown` (default `8`) caps DeluxeMenus import warnings printed in chat.

> [!IMPORTANT]
> Versions up to `0.11` used positional placeholders (`{0}`, `{1}`). Current versions use named placeholders exclusively. If upgrading from `0.11` or earlier, update your language file or rename it and run `/xmenu reload` to generate a fresh one.

## Performance and refresh behavior

- **Click throttling**: `click-cooldown` (default `150` ms) drops rapid double-clicks per player before gates or actions run.
- **Targeted refreshes**: When a menu sets `refresh` (e.g. `refresh = "2s"`), only items marked `update = true` (and dynamic titles/view gates) are rebuilt—static items are left untouched.
- **Reactive variable redraws**: Open menus that reference a variable placeholder (`%xmenu_var_...%`, `%xmenu_varp_...%`, etc.) subscribe to `VariableStore.changes` (a Kotlin `Flow`). When a variable changes or expires, matching open menus redraw about 100 ms later with burst coalescing—no periodic `refresh` timer is needed, and idle menus cost nothing.
- **Folia thread safety**: Menu views, item building, gates, conditions, catalogs, animations, and Bedrock/dialog callbacks all execute on the viewer's own Folia region thread. Console commands dispatch to the global region thread.
