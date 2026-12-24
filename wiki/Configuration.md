# Configuration

This page covers XaliMenu's folder layout, starter `config.yml` setups, every config key, `language/<language>.yml`, and performance notes.

## Folder Structure

```text
plugins/XaliMenu/
├── config.yml                  # Core settings, database, variables, editor/relay, Bedrock defaults
├── language/
│   └── en-us.yml               # Plugin messages (selected by `language` in config.yml)
├── menus/
│   ├── example.conf            # Created on first start
│   ├── example-pages.conf      # Created on first start
│   └── shop/
│       └── food.conf           # Subfolders create namespaces (shop:food)
├── extensions/
│   └── <name>.jar              # Standalone extension jars loaded on startup or /xmenu extensions reload
├── cache/
│   └── game/                   # Cached Mojang font zips (e.g. unifont.zip) for the web editor
└── xalimenu.db                 # SQLite database for `local` variables
```

Other plugins and extensions can also register their own menu folders outside `plugins/XaliMenu/menus/` (for example `plugins/XaliCrates/menus/` as `xalicrates:<name>`). See [Menu Format](Menu-Format#namespaces) and [Public API](Public-API#registering-plugin-menu-folders).

> [!NOTE]
> XaliMenu only creates `config.yml` and `language/<language>.yml` when they are missing and **never overwrites your edits**. Missing keys use defaults. To generate a fresh file with all comments, rename the old file and run `/xmenu reload`. If a YAML file has a syntax error on reload, XaliMenu logs the error and keeps your previous working config active.

## Common Setups

### Single Server (SQLite + Encrypted Relay)

**File:** `plugins/XaliMenu/config.yml`
```yaml
debug: false                         # Set true for detailed console logs
language: en-us                      # Loads plugins/XaliMenu/language/en-us.yml
click-cooldown: 150                  # Minimum milliseconds between player clicks

database:
  type: sqlite                       # Local SQLite database
  table-prefix: xalimenu_
  sqlite:
    filename: xalimenu.db            # Saved inside plugins/XaliMenu/

variables:
  default: local                     # Save variables in SQLite by default
  rules:
    - { match: 'tmp_*', store: memory } # Keep tmp_* values in memory only

editor:
  enabled: false                     # Keep false to use the encrypted relay
  site: https://menu.xali.to         # Web editor address
  session-minutes: 60                # How long /xmenu edit links stay active
  verify-ip: admin                   # Check admin IP before writing saves directly
  relay:
    url: https://menu.xali.to/relay  # Hosted relay (no open ports needed)
    trust-ip: true

bedrock:
  default-mode: touch-form           # Forms for touch/controller; chest for Bedrock PC
  input-forms: true                  # Native Bedrock input forms
  click-fallback: true               # Action picker for multi-click items on Bedrock
```

### Multi-Server Network (MariaDB)

Variables matching `net_*` sync across every server sharing the database. `tmp_*` values stay in memory, and everything else stays local in SQLite.

**File:** `plugins/XaliMenu/config.yml`
```yaml
database:
  type: mariadb                      # Use "mariadb" for MariaDB, "mysql" for MySQL
  table-prefix: xalimenu_            # Must match on all servers
  sqlite:
    filename: xalimenu.db            # Still used for `local` variables
  remote:
    host: db.internal.example.com
    port: 3306
    database: xalimenu
    username: xalimenu
    password: "replace-with-strong-pass"  # Replace this placeholder password!
    use-ssl: false
    pool-size: 10

variables:
  default: local
  rules:
    - { match: 'tmp_*', store: memory }
    - { match: 'net_*', store: network }
  poll-interval: 1000                # Check database for peer changes every 1000 ms
```

### Important Database Notes

> [!WARNING]
> Always set `database.type: mariadb` for MariaDB (especially MariaDB 11+). Changing `database` settings or `variables.rules` requires a **full server restart** and does not move existing values between stores.

### Web Editor via Direct HTTPS Reverse Proxy

Only use this if you want to host XaliMenu's built-in HTTP server behind Nginx or Caddy instead of using the default encrypted relay (see [Web Editor and Relay](Web-Editor-and-Relay)).

**File:** `plugins/XaliMenu/config.yml`
```yaml
editor:
  enabled: true                               # Turn on local HTTP server
  host: 127.0.0.1                             # Listen locally behind your reverse proxy
  port: 8123
  public-url: "https://menu-api.example.com"  # External HTTPS URL from Nginx or Caddy
  site: https://menu.xali.to
  session-minutes: 60
  verify-ip: admin
  trust-proxy: true                           # Read browser IP from reverse proxy headers
  trust-cloudflare: false
  pack: ""
  pack-url: ""
```

## Full `config.yml` Reference

**File:** `plugins/XaliMenu/config.yml`
```yaml
debug: false
language: en-us
click-cooldown: 150

database:
  type: sqlite
  table-prefix: xalimenu_
  sqlite:
    filename: xalimenu.db
  remote:
    host: localhost
    port: 3306
    database: xalimenu
    username: root
    password: ""
    use-ssl: false
    pool-size: 10

variables:
  default: local
  rules: []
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

### Core Settings

| Key | Default | Description |
|---|---|---|
| `debug` | `false` | Logs detailed debug info and full error traces to console. |
| `language` | `"en-us"` | Loads `plugins/XaliMenu/language/<language>.yml`. Cannot be blank. |
| `click-cooldown` | `150` | Minimum milliseconds between clicks per player (`>= 0`). Faster clicks are ignored. |

### Database and Shared Variables

| Key | Default | Description |
|---|---|---|
| `database.type` | `sqlite` | `sqlite`, `mariadb`, `mysql`, or `postgresql` (`postgres`). Use `mariadb` for MariaDB (required for MariaDB 11+). |
| `database.table-prefix` | `"xalimenu_"` | Prefix for `<prefix>variable` and `<prefix>revision` tables (letters, digits, underscore). Changing it starts fresh tables and needs a restart. |
| `database.sqlite.filename` | `"xalimenu.db"` | Local SQLite filename inside `plugins/XaliMenu/`. Always used for `local` variables. |
| `database.remote.host` | `"localhost"` | Remote database host address. |
| `database.remote.port` | `3306` | Remote database port (`3306` for MariaDB/MySQL, `5432` for PostgreSQL). |
| `database.remote.database` | `"xalimenu"` | Database name. |
| `database.remote.username` | `"root"` | Database username (`root` for MariaDB/MySQL, `postgres` for PostgreSQL). |
| `database.remote.password` | `""` | Database password. |
| `database.remote.use-ssl` | `false` | Turns on TLS (encrypted traffic) and checks the database server's certificate and address (`sslMode=verify-full` for MariaDB, `sslMode=VERIFY_IDENTITY` for MySQL, `sslmode=verify-full` for PostgreSQL). |
| `database.remote.pool-size` | `10` | Maximum number of open database connections kept ready. |
| `variables.default` | `local` | Default store when no rule matches: `memory` (clears on restart), `local` (SQLite), or `network` (MariaDB/MySQL/PostgreSQL). |
| `variables.rules` | `[]` | Ordered `{ match: '<pattern>', store: memory\|local\|network }` rules using name patterns (`*` matches any text, `?` matches one character; first match wins). Requires a restart; does not move old values. |
| `variables.poll-interval` | `1000` | How often (in milliseconds) to check the shared database for changes from other servers. Values `50`–`99` pass validation, but XaliMenu raises them to `100` ms while running so it does not overload the database. |

#### How Shared (`network`) Variables Behave

- If `database.type` is `sqlite`, any `network` rule falls back to `local` with a startup warning.
- SQLite loads right away on startup. MariaDB/MySQL connects in the background (5-second timeout, retrying up to every 30 seconds) so server startup is never stuck waiting.
- **Startup connection failure vs. mid-run disconnect**:
  - **Before the first connection succeeds (startup)**: `network` variables are marked unavailable. `/xvar` and `variable` actions refuse changes, and `%xmenu_var_<name>%` stays unexpanded (ignoring `:<default>`) so checks fail safely.
  - **Temporary mid-run disconnect**: Once the database has loaded, cached values stay readable in memory while new writes queue up and retry automatically when the database comes back.
- **Single server vs. multi-server**: On a single server, `replace = false` and cooldowns stop duplicate claims right away. Across multiple servers, `network` variables update each server's local cache first and sync to the database in the background (polling every `poll-interval`, default `1000` ms). Simultaneous claims on two servers can both pass before sync finishes, so use a dedicated database-backed plugin (like [XaliRedeem](https://wiki.xalitoria.com/xali-redeem/)) for strict cross-server once-only rewards.
- Number updates from two servers at the same time apply in order in the database so counters add up without overwriting each other. Deletions stay tracked for 10 minutes so other servers see them. Keep server clocks synced for variable expirations, and note shutdown waits up to 5 seconds per store to flush pending saves.

### Editor and Relay Settings

| Key | Default | Description |
|---|---|---|
| `editor.enabled` | `false` | Starts the direct HTTP server on `host:port`. Keep `false` to use the outbound encrypted relay. |
| `editor.host` | `"127.0.0.1"` | Network address (bind address) the HTTP server listens on when `editor.enabled` is `true`. Keep `127.0.0.1` behind an HTTPS reverse proxy. |
| `editor.port` | `8123` | Direct HTTP port (`1..65535`). |
| `editor.public-url` | `""` | Public HTTPS URL of your reverse proxy (e.g. `https://menu-api.example.com`). Blank uses `http://<host>:<port>`. |
| `editor.site` | `"https://menu.xali.to"` | Allowed editor website (`localhost` and `127.0.0.1` are always allowed for local tests). |
| `editor.session-minutes` | `60` | How many minutes `/xmenu edit` and `/xmenu share` session codes stay valid (`>= 1`). Relay servers enforce their own maximums (2 hours on the hosted relay, 4 hours default on self-hosted Node.js). |
| `editor.verify-ip` | `admin` | Controls when `/xmenu edit` saves write straight to disk instead of waiting in `/xmenu edits` (see the table below). |
| `editor.trust-proxy` | `false` | Reads browser IP from proxy headers (`X-Forwarded-For`) when direct HTTP runs behind a local reverse proxy (`127.0.0.1`/`::1`). |
| `editor.trust-cloudflare` | `false` | Also reads `CF-Connecting-IP` when `trust-proxy` is `true` (only enable if all traffic comes through Cloudflare). |
| `editor.pack` | `""` | Path to a resource pack `.zip`. Blank auto-detects Nexo, Oraxen, or ItemsAdder in that order. |
| `editor.pack-url` | `""` | Public HTTPS URL of your resource pack (needs CORS headers — browser sharing rules that let `https://menu.xali.to` download the file). Blank checks Nexo or ItemsAdder for a hosted URL first. |
| `editor.relay.url` | `"https://menu.xali.to/relay"` | Outbound encrypted relay URL for `/xmenu edit` and `/xmenu share`. Set to `""` to turn off. |
| `editor.relay.token` | `""` | Optional secret token for a private self-hosted relay (`XALI_RELAY_TOKEN`). |
| `editor.relay.trust-ip` | `true` | Trusts browser IP info sent by an `https://` or local relay for `verify-ip`. Set `false` for untrusted third-party relays. |

#### `editor.verify-ip` Modes

| Mode | Saves Write Straight to Disk When... | Otherwise |
|---|---|---|
| `admin` *(default)* | Browser IP matches the session creator **or** any online `xalimenu.admin` player, and no online non-admin shares that IP. | Save waits in `/xmenu edits` for manual review. |
| `owner` | Browser IP matches the session creator's IP, and no other online player shares that IP. | Save waits in `/xmenu edits` for manual review. |
| `off` | Always (no IP check for `/xmenu edit`; `/xmenu share` still waits in `/xmenu edits`). | — |

Player-created `/xmenu edit` sessions stop automatically if the creator goes offline or loses `xalimenu.admin`. See [Web Editor and Relay](Web-Editor-and-Relay) for reverse proxy examples and security details.

### Bedrock Settings

| Key | Default | Description |
|---|---|---|
| `bedrock.default-mode` | `inventory` | Default display when a menu omits `bedrock`: `inventory` (chest GUI), `touch-form` (simple form for touch, controller, and Pocket UI; chest GUI for Bedrock PC Classic UI), or `always-form` (simple form for all Bedrock players). Menus with `accept` deposit slots stay chests unless a form mode is set directly. |
| `bedrock.input-forms` | `true` | Opens a native Bedrock input form for `input` actions when `mode` is `AUTO` (`FORM` always opens a form on Bedrock when possible). |
| `bedrock.click-fallback` | `true` | On Bedrock chest menus, runs an item's only click action — or opens a choice form when the item has multiple click types (like left and right click). |
| `bedrock.pocket-inventory-overlay` | `false` | Sends `inventory-slots` overlays to Bedrock Pocket UI players (off by default due to Pocket UI glitches). |
| `bedrock.strip-private-use-title` | `true` | Removes Java resource-pack font icons from Bedrock chest titles when `bedrock.title` is not set. |
| `bedrock.icon-url` | `""` | Optional HTTPS image URL template for vanilla form icons, replacing `{material}` with the lowercase item key (e.g. `https://example.com/icons/{material}.png`). Blank uses Bedrock's built-in icons. |

## `language/<language>.yml`

All plugin messages live in `plugins/XaliMenu/language/<language>.yml` (default `en-us.yml`):

**File:** `plugins/XaliMenu/language/en-us.yml`
```yaml
commands:
  no-permission: "You don't have permission to use this command."
  reload:
    pass: "Configuration reloaded."
    # Placeholders: {reason}
    fail: "Reload failed (keeping previous configuration): {reason}"
  tools:
    # Placeholders: {menus}, {problems}
    validated: "{menus|number} {menus|plural:menu,menus} checked; {problems|number} with problems."
    # How many lines of /xmenu inspect show in chat (console always sees all lines)
    inspect-shown: 30
  import:
    # How many DeluxeMenus import notes show in chat
    notes-shown: 8

input:
  # Placeholders: {limit}
  too-long: "&cThat is longer than {limit|number} characters."
  not-accepted: "That isn't accepted. Try again."
```

- **Colors**: Supports `&` codes, `&#RRGGBB`, CMI gradients (`{#a0a>}text{#fff<}`), and MiniMessage tags.
- **Safe placeholders**: Each message has a `# Placeholders: ...` comment showing which placeholders it accepts (such as `{menu}`, `{player}`, `{count|number}`, and `{count|plural:menu,menus}`). Player input is escaped automatically to prevent color or click injection.
- **Display limits**: `commands.tools.inspect-shown` (default `30`) limits `/xmenu inspect` chat lines, and `commands.import.notes-shown` (default `8`) limits DeluxeMenus import notes in chat.

> [!IMPORTANT]
> Versions up to `0.11` used numbered placeholders (`{0}`, `{1}`). Current versions use named placeholders only. If you upgrade from `0.11` or earlier, update your language file — or rename it and run `/xmenu reload` to generate a fresh one.

## Performance and Refresh Behavior

- **Click cooldown**: `click-cooldown` (default `150` ms) ignores rapid double-clicks before checks or actions run.
- **Smart refreshes**: When a menu sets `refresh = "2s"`, only items with `update = true` (plus dynamic titles and `view` checks) rebuild. Static items stay untouched.
- **Automatic variable redraws**: Open menus showing variable placeholders (`%xmenu_var_...%`, `%xmenu_varp_...%`, etc.) redraw automatically about 100 ms after a variable changes. You do not need a `refresh` timer just for variables.
- **Folia thread safety**: Everything touching a player runs on that player's region thread, and console commands run on the global thread.
