# Web Editor and Relay

The **XaliMenu web editor** at [menu.xali.to](https://menu.xali.to) is a zero-build static web application (plain HTML, CSS, and JavaScript) that edits the exact HOCON files XaliMenu reads. Its fields, help text, and validation rules are generated directly from XaliMenu's Kotlin schema.

## Live editing workflow

1. Start an edit session in game or from console:

```text
/xmenu edit
/xmenu edit shop --auto-reload
```

   `--auto-reload` reloads changed menus immediately on save.
2. Open the printed 12-character link (`https://menu.xali.to/#<code>`).
3. Edit menus in the browser:
   - **Window canvas**: Click or drag items between slots (hold `Alt`/`Ctrl` to copy), click player-inventory rows to assign `inventory-slots`, or use **Place in more slots**.
   - **Visual pickers**: Dedicated editors for `matrix` grids, `banner` layers, `firework` bursts, `potion` effects, `book` pages, `food`, `tool` rules, armor `trim`, `fish` buckets, `attributes`, and `color`.
   - **Safe / Unsafe mode**: Safe mode (default) filters **+ Add property** to components valid for the item's material while keeping non-applicable keys untouched.
   - **Device preview (**View as**)**: Preview `Java (1.21.6+)`, `Java (< 1.21.6)`, `Bedrock (PC)`, `Bedrock (Mobile)`, and `Bedrock (Console)` including live Java dialogs, legacy fallbacks, and Bedrock forms.
   - **Raw tab**: Edit HOCON directly with live syntax and schema diagnostics (`Ctrl+S` applies and saves).
   - **Pack & glyph bar**: Browse Nexo, Oraxen, or ItemsAdder glyphs and custom items rendered from the server's resource pack and insert aligned title offsets.
4. Save (`Ctrl+S` or **Save to server**). XaliMenu validates the file with the startup parser, backs up the previous file to `<name>.conf.bak`, and writes the new `.conf` atomically.
5. Apply changes with `/xmenu reload [menu]` (not needed with `--auto-reload`). Revoke active links early with `/xmenu edit stop`.

> [!TIP]
> If the server restarts or disconnects during editing, unsaved edits remain in browser memory and `localStorage` draft recovery. Use the disconnect banner to reconnect, save to another server, download `.conf`, or copy a `#data=` share link.

## Connection modes

| Mode | Configuration | Notes |
|---|---|---|
| **Encrypted relay (default)** | `editor.enabled: false`, `editor.relay.url` set (`https://menu.xali.to/relay`) | Outbound connections only; no firewall ports required. Produces 12-character links (`https://menu.xali.to/#<code>`). |
| **Direct HTTP endpoint** | `editor.enabled: true` | Plugin listens on `editor.host:editor.port`. Works on `localhost`/`127.0.0.1` or remotely behind an HTTPS reverse proxy (`editor.public-url`). |
| **Offline `#data=` link** | Both `editor.enabled` and `editor.relay.url` disabled | Requires `/xmenu edit <menu>`. Compresses one menu into the URL fragment; save by downloading `.conf`. |

### Direct HTTP behind a reverse proxy

Keep `editor.host: 127.0.0.1` on remote hosts and terminate HTTPS in a reverse proxy rather than exposing `editor.port` directly.

**File:** `/etc/caddy/Caddyfile`
```caddyfile
menu-api.example.com {
    reverse_proxy 127.0.0.1:8123
}
```

**File:** `/etc/nginx/conf.d/xalimenu.conf`
```nginx
location / {
    proxy_pass http://127.0.0.1:8123;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $remote_addr;
}
```

**File:** `plugins/XaliMenu/config.yml`
```yaml
editor:
  enabled: true
  host: 127.0.0.1
  port: 8123
  public-url: "https://menu-api.example.com"
  trust-proxy: true
```

Apply with `/xmenu reload`.

## Relay security and collaboration

Both `/xmenu edit` and `/xmenu share` use `editor.relay.url` (default `https://menu.xali.to/relay`):

- **End-to-end encryption**: The 12-character base64url code (72 bits of entropy) stays in the URL `#fragment`, which browsers never send to static hosts or relays. Plugin and browser derive a 22-character opaque session ID and a 256-bit AES-GCM key via PBKDF2-HMAC-SHA256 (100,000 iterations).
- **Zero storage**: The relay sees only opaque session IDs and encrypted payloads, writes nothing to disk, and drops sessions when the plugin disconnects or `editor.session-minutes` (default `60`) expires.
- **Replay and framing protection**: The plugin rejects requests failing AES-GCM authentication, older than 2 minutes, exceeding the body limit, or reusing a request ID. The web app enforces a strict Content-Security-Policy and strips session codes from the address bar after connecting.
- **IP verification (`editor.verify-ip`, default `admin`)**: Checked on editor load and on save. In `admin` mode, saves write directly only when the browser IP matches an online `xalimenu.admin` player and no online non-admin player. Unmatched saves, console links with no matching online admin, and all `/xmenu share` saves are held in `/xmenu edits`.
- **Shared collaboration and review**: `/xmenu share [readonly|stop] [menu]` lets builders inspect menus and submit edits for approval. Review and apply held edits from game or console:

```text
/xmenu edits
/xmenu edits inspect <id>
/xmenu edits apply <id>
/xmenu edits drop <id>
```

   `/xmenu edits inspect <id>` displays the client IP, hold reason, schema checks, and every privileged action (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, command `chat`).
- **Cross-server push**: `/xmenu push <menu> <link-or-code>` sends a local menu to another server's edit or share session (direct HTTP targets require `https://`, except loopback).

## Resource pack delivery

With `editor.pack: ""` (default), XaliMenu auto-detects packs from Nexo (`plugins/Nexo/pack/pack.zip`), Oraxen (`plugins/Oraxen/pack/pack.zip`), and ItemsAdder (`plugins/ItemsAdder/output/generated.zip`, `output/pack.zip`, or `data/resource_pack/generated.zip`). When Nexo or ItemsAdder reloads its pack, open editor tabs refresh glyphs and custom items without losing unsaved work.

For large packs, the editor prefers:

1. **Direct pack URL (`editor.pack-url`)**: Downloads from your CDN or S3 bucket (auto-queried from Nexo/ItemsAdder when empty) so pack traffic bypasses both the Minecraft server and the relay. The host must return a CORS header allowing `GET` from `https://menu.xali.to` over HTTPS.
2. **HTTP Range chunking (`GET /v1/pack`)**: Reads the zip central directory first and fetches 1 MB slices (up to 4 MB per request) only for needed fonts and textures, caching chunks in browser IndexedDB by `packHash`.

## Editing plugin-shipped menus

Menus registered by plugins or extensions (`registerMenuFolder`, such as `xalicrates:history` or `kits:kits`) appear under their namespace in the editor switcher. Saving updates that plugin's `.conf` file directly (preserving its header comment and backing up to `<name>.conf.bak`). Menus created with **+ New** always save under `plugins/XaliMenu/menus/`.

## Self-hosting the relay

The relay source is in [`relay/`](https://github.com/Xalitoria/xali-menu/tree/main/relay) and serves both `/s/...` and `/relay/s/...` (plus `/health` and `/relay/health`).

### Cloudflare Workers (recommended)

`worker.js` and `wrangler.toml` deploy a serverless relay using Hibernatable Durable Objects (`wss://.../relay/s/<id>/ws`) with zero idle GB-second cost:

```console
user $ cd relay
user $ npx wrangler login
user $ npx wrangler deploy
user $ curl -i https://menu.xali.to/relay/health
```

For a private relay, set a bearer token and match it in `editor.relay.token`:

```console
user $ npx wrangler secret put XM_RELAY_TOKEN
```

### Node.js

Requires Node.js 20+ with no npm dependencies:

```console
user $ cd relay
user $ node relay.js
```

Run behind an HTTPS reverse proxy and configure via environment variables:

| Variable | Default | Description |
|---|---|---|
| `PORT`, `HOST` | `8787`, `127.0.0.1` | Listen port and bind address. |
| `XM_RELAY_TOKEN` | unset | Optional bearer token required to open sessions (`editor.relay.token`). |
| `XM_RELAY_ORIGINS` | any | Comma-separated allowed browser origins (e.g. `https://menu.xali.to`). |
| `XM_RELAY_TRUST_PROXY` | `false` | Set to `1` behind a local reverse proxy to forward `X-Forwarded-For` for `editor.verify-ip`. |
| `XM_RELAY_TRUST_CF` | `false` | Set to `1` alongside `XM_RELAY_TRUST_PROXY=1` only when all traffic arrives via Cloudflare. |
| `XM_RELAY_RECONNECT_GRACE` | `10` | (`worker.js`) Seconds to wait after an unexpected plugin WebSocket drop before returning `503`. |

See [relay/README.md](https://github.com/Xalitoria/xali-menu/blob/main/relay/README.md) and [editor/README.md](https://github.com/Xalitoria/xali-menu/blob/main/editor/README.md) for deployment checklists.

## Schema and reference generation

After modifying any menu model class, built-in action/condition/catalog/activator, or KDoc comment in the repository, regenerate `editor/web/schema.json` and `REFERENCE.md`:

```console
user $ ./gradlew :editor:schema :editor:test
user $ node editor/tools/reference.mjs
user $ node --test editor/web/test/
```

Both `:editor:test` and `editor/web/test/` fail if `schema.json` or `REFERENCE.md` is out of date.
