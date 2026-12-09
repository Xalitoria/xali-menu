# Web Editor and Relay

The **XaliMenu web editor** at <https://menu.xali.to> is a zero-build static web application (plain HTML, CSS, and JavaScript) that edits the exact HOCON files read by XaliMenu. Its form controls, help text, and validation rules are generated directly from the plugin's Kotlin schema.

## Live editing workflow

1. Run `/xmenu edit` (to browse and switch between all loaded menus) or `/xmenu edit <menu>` in game or console. Pass `--auto-reload` if you want saved edits to reload live immediately.
2. Click the printed 12-character link (`https://menu.xali.to/#<code>`).
3. Edit visually using:
   - **Window canvas**: Click or drag items between slots (hold `Alt`/`Ctrl` to copy), click player-inventory rows to assign `inventory-slots`, or use **Place in more slots**.
   - **Specialized editors**: Visual pickers for `matrix` painting, `banner` layers, `firework` bursts, `potion` effects, `book` pages, `food` drumsticks, `tool` rules, worn armor `trim` galleries, `fish` buckets, `attributes`, and `color`.
   - **Safe / Unsafe mode**: Safe mode (default) filters **+ Add property** to components valid for the item's material while preserving any non-applicable keys untouched.
   - **Device preview switcher (**View as**)**: Preview `Java (1.21.6+)`, `Java (< 1.21.6)`, `Bedrock (PC)`, `Bedrock (Mobile)`, and `Bedrock (Console)` including live Java dialogs, legacy fallbacks, and Bedrock Cumulus forms.
   - **Raw tab**: Edit HOCON directly with live syntax/schema diagnostics (`Ctrl+S` applies and saves).
   - **Pack & glyph bar**: Search Nexo, Oraxen, or ItemsAdder glyphs and custom items rendered directly from your resource pack and insert aligned title offsets.
4. Save (`Ctrl+S` or **Save to server**). XaliMenu validates the menu with the exact startup parser before atomically writing the `.conf` file and backing up the previous version to `<name>.conf.bak`.
5. Run `/xmenu reload [menu]` to apply saved changes live (skipped when `--auto-reload` was passed). Run `/xmenu edit stop` to revoke active edit links early.

> [!TIP]
> If the Minecraft server restarts or disconnects while you are editing, unsaved edits stay protected in browser memory and `localStorage` draft recovery. Use the disconnect banner's **Reconnect / Save to another server**, download `.conf`, or copy a `#data=` share link.

## Connection modes

| Mode | When used | Notes |
|---|---|---|
| **Encrypted relay (default)** | `editor.enabled: false` and `editor.relay.url` is set (`https://menu.xali.to/relay`) | Outbound connections only—no firewall ports needed. Produces 12-character links (`https://menu.xali.to/#<code>`). |
| **Direct HTTP endpoint** | `editor.enabled: true` | Plugin listens on `editor.host:editor.port`. Works directly on `localhost`/`127.0.0.1` or remotely behind an HTTPS reverse proxy (`editor.public-url`). |
| **Offline `#data=` link** | Both `editor.enabled` and `editor.relay.url` are disabled | Requires `/xmenu edit <menu>`. Compresses a single menu into the URL fragment; save by downloading `.conf`. |

### Direct HTTP reverse proxy examples

When `editor.enabled: true` on a remote host, keep `editor.host: 127.0.0.1` and place an HTTPS proxy in front of `editor.port` (do not expose the raw port in your firewall):

**Caddy:**

```caddyfile
menu-api.example.com {
    reverse_proxy 127.0.0.1:8123
}
```

**nginx:**

```nginx
location / {
    proxy_pass http://127.0.0.1:8123;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $remote_addr;
}
```

Set `editor.public-url: "https://menu-api.example.com"` and `editor.trust-proxy: true` in `config.yml`, then run `/xmenu reload`.

## Encrypted relay architecture and security

Both `/xmenu edit` and `/xmenu share` use the relay at `editor.relay.url` (default `https://menu.xali.to/relay`):

- **End-to-end encryption**: The 12-character base64url code (72 bits of entropy) lives solely in the URL `#fragment`, which browsers never send to static hosts or relays. Both the plugin and browser derive a 22-character opaque session ID and a 256-bit AES-GCM key using PBKDF2-HMAC-SHA256 (100,000 iterations).
- **Zero knowledge, zero storage**: The relay sees only an opaque session ID and encrypted bytes, stores nothing on disk, and drops sessions when the plugin disconnects or `editor.session-minutes` (default 60) expires.
- **Replay and framing protection**: The plugin rejects requests that fail AES-GCM authentication, are older than 2 minutes, exceed the body limit, or reuse a request ID. The web app enforces a strict Content-Security-Policy and clears session codes from the browser address bar after connecting.
- **IP verification (`editor.verify-ip`, default `admin`)**: Verified both on editor load (showing an immediate banner if mismatched) and on save. In `admin` mode, saves apply directly only if the verified browser IP matches an online `xalimenu.admin` player and is not shared with any online non-admin player. Unrecognized IPs, console links without a matching online admin, and all `/xmenu share` saves are held in `/xmenu edits`.
- **Shared collaboration and privileged-action review**: `/xmenu share [readonly|stop] [menu]` lets builders inspect menus and submit proposed edits without direct write access. Held edits are inspected with `/xmenu edits inspect <id>`, which reports client IP, hold reason, and every privileged action (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, command `chat`) before an admin runs `/xmenu edits apply <id>` or `drop <id>`.
- **Cross-server transfer**: `/xmenu push <menu> <link-or-code>` sends a local menu directly to another server's edit or share session (direct HTTP push targets require `https://`, except loopback).

## Resource pack delivery

By default (`editor.pack: ""`), XaliMenu auto-detects packs from Nexo (`plugins/Nexo/pack/pack.zip`), Oraxen (`plugins/Oraxen/pack/pack.zip`), and ItemsAdder (`plugins/ItemsAdder/output/generated.zip`, `output/pack.zip`, or `data/resource_pack/generated.zip`). When Nexo or ItemsAdder reloads its pack, open web-editor tabs automatically refresh glyphs and custom items without losing unsaved edits.

For large packs, the editor prefers:

1. **Direct pack host (`editor.pack-url`)**: Downloads directly from your CDN/S3 bucket (auto-queried from Nexo/ItemsAdder when `pack-url` is empty) so pack traffic bypasses both your Minecraft server and the relay. Your host must send a CORS header allowing `GET` from `https://menu.xali.to` over HTTPS.
2. **HTTP Range chunking (`GET /v1/pack`)**: Reads the zip central directory first and fetches 1 MB slices (up to 4 MB per range request) only for needed fonts/textures, caching chunks in the browser's IndexedDB by `packHash`.

## Editing plugin-shipped menus safely

Menus registered by plugins or extensions (`registerMenuFolder`, such as `xalicrates:history` or `kits:kits`) appear in their own namespace group in the editor switcher. Saving edits writes directly to that plugin's menu file (preserving the header comment at the top of the file and backing up the previous file to `<name>.conf.bak`), while newly created menus (**+ New**) are always saved in `plugins/XaliMenu/menus/`.

## Self-hosting the relay

The relay source lives in [`menu/relay/`](https://github.com/Xalitoria/xali-menu/tree/main/relay) and accepts both `/s/...` and `/relay/s/...` (plus `/health` and `/relay/health`).

### Cloudflare Workers (recommended)

`worker.js` + `wrangler.toml` deploy a serverless relay using **Hibernatable Durable Objects** (`wss://.../relay/s/<id>/ws`), costing zero Durable Object GB-seconds while sessions are idle:

```console
user $ cd menu/relay
user $ npx wrangler login
user $ npx wrangler deploy
user $ curl -i https://menu.xali.to/relay/health
```

For a private relay, set a shared bearer secret and configure the same value in `editor.relay.token`:

```console
user $ npx wrangler secret put XM_RELAY_TOKEN
```

### Self-hosted Node.js

Requires Node.js 20+ with zero npm dependencies:

```console
user $ cd menu/relay
user $ node relay.js
```

Run behind an HTTPS reverse proxy and configure with environment variables:

| Variable | Default | Description |
|---|---|---|
| `PORT`, `HOST` | `8787`, `127.0.0.1` | Listen address and port. |
| `XM_RELAY_TOKEN` | unset | Optional bearer token required to open sessions (`editor.relay.token`). |
| `XM_RELAY_ORIGINS` | any | Comma-separated allowed browser origins (e.g. `https://menu.xali.to`). |
| `XM_RELAY_TRUST_PROXY` | `false` | Set to `1` behind a local reverse proxy to forward `X-Forwarded-For` for `editor.verify-ip`. |
| `XM_RELAY_TRUST_CF` | `false` | Set to `1` alongside `XM_RELAY_TRUST_PROXY=1` only when traffic comes exclusively via Cloudflare. |
| `XM_RELAY_RECONNECT_GRACE` | `10` | (`worker.js`) Seconds to wait after an unexpected plugin WebSocket drop before returning `503`. |

See [relay/README.md](https://github.com/Xalitoria/xali-menu/blob/main/relay/README.md) and [editor/README.md](https://github.com/Xalitoria/xali-menu/blob/main/editor/README.md) for deployment checklists.

## Schema and reference generation

Whenever you change a menu model class, built-in action/condition/catalog/activator, or KDoc comment, regenerate `editor/web/schema.json` and `REFERENCE.md` from the workspace root:

```console
user $ ./gradlew :menu:editor:schema :menu:editor:test
user $ node menu/editor/tools/reference.mjs
user $ node --test menu/editor/web/test/
```

Both `:menu:editor:test` and `editor/web/test/` fail if `schema.json` or `REFERENCE.md` is stale.
