# Web Editor and Relay

The **XaliMenu web editor** at [menu.xali.to](https://menu.xali.to) lets you build and edit your server's exact `.conf` menu files right in your browser — with live validation, visual item pickers, and resource-pack previews.

## Live Editing Workflow

1. Start an edit session in game or from console:

   ```text
   /xmenu edit
   /xmenu edit shop --auto-reload
   ```

   Adding `--auto-reload` reloads each menu automatically as soon as you save.

2. Open the short 12-character link printed in chat (`https://menu.xali.to/#<code>`).
3. Edit your menus in the browser:
   - **Window canvas**: Click or drag items between slots (hold `Alt` or `Ctrl` to copy), click player-inventory rows to set `inventory-slots`, or use **Place in more slots**.
   - **Visual pickers**: Built-in editors for `matrix` grids, `banner` layers, `firework` bursts, `potion` effects, `book` pages, `food`, `tool` rules, armor `trim`, `fish` buckets, `attributes`, and `color`.
   - **Safe / Unsafe mode**: Safe mode (default) shows only item properties that make sense for that material while leaving extra keys untouched.
   - **Device preview (`View as`)**: Preview `Java (1.21.6+)`, `Java (< 1.21.6)`, `Bedrock (PC)`, `Bedrock (Mobile)`, and `Bedrock (Console)` — including live Java dialogs, older-client fallbacks, and Bedrock forms.
   - **Raw tab**: Edit HOCON directly with instant syntax and error checks (`Ctrl+S` applies and saves).
   - **Pack & glyph bar**: Browse Nexo, Oraxen, or ItemsAdder custom icons and items rendered from your server's resource pack, and insert aligned title offsets.
4. Save (`Ctrl+S` or **Save to server**). XaliMenu validates the file, backs up your old file to `<name>.conf.bak`, and writes the new `.conf` safely.
5. Apply changes with `/xmenu reload [menu]` (skipped automatically with `--auto-reload`). Close links early anytime with `/xmenu edit stop`.

> [!TIP]
> If your server restarts or disconnects while you are editing, your unsaved changes stay safe in browser draft recovery. Use the disconnect banner to reconnect, save to another server, download the `.conf` file, or copy a `#data=` share link.

## Connection Modes

| Mode | Settings | Notes |
|---|---|---|
| **Encrypted relay (default)** | `editor.enabled: false`, `editor.relay.url` set (`https://menu.xali.to/relay`) | Outbound connection only — no open firewall ports needed. Gives short 12-character links (`https://menu.xali.to/#<code>`). |
| **Direct HTTP endpoint** | `editor.enabled: true` | Plugin listens directly on `editor.host:editor.port`. Works locally on `127.0.0.1` or remotely behind an HTTPS reverse proxy (`editor.public-url`). |
| **Offline `#data=` link** | Both `editor.enabled` and `editor.relay.url` disabled | Requires `/xmenu edit <menu>`. Packs one menu inside the URL so you can edit offline and download the `.conf` file. |

### Direct HTTP Behind a Reverse Proxy

On remote servers, keep `editor.host: 127.0.0.1` and put Caddy or Nginx with HTTPS in front of `editor.port`:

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

## Security and Team Collaboration

Both `/xmenu edit` and `/xmenu share` support the relay (`editor.relay.url`, default `https://menu.xali.to/relay`) and direct HTTP (`editor.enabled: true`). When **both** are enabled, `/xmenu edit` prefers the direct HTTP server while `/xmenu share` prefers the relay:

- **End-to-end encrypted**: Your 12-character link code stays in the `#` part of the URL, which browsers never send to web servers or relays. Your server and browser encrypt all menu traffic directly between themselves, so the relay cannot read your menus or save anything to disk. Sessions end when you stop them or after `editor.session-minutes` (default `60`).
- **Tamper and replay protection**: Invalid, replayed, oversized, or expired requests (older than 2 minutes) are rejected automatically. The editor also removes the session code from your browser address bar right after connecting.
- **IP checks (`editor.verify-ip`, default `admin`)**: In `admin` mode, `/xmenu edit` saves write straight to disk only if your browser IP matches the session owner **or** an online `xalimenu.admin` player. No online non-admin may share that IP. Unmatched saves, console links with no matching online admin, and all `/xmenu share` saves wait safely in `/xmenu edits`. A player-created edit session is revoked if its owner goes offline or loses `xalimenu.admin`.
- **Builder sharing and review**: Use `/xmenu share [readonly|stop] [menu]` to let builders inspect menus and submit edits for approval. Review pending edits from game or console:

  ```text
  /xmenu edits
  /xmenu edits inspect <id>
  /xmenu edits apply <id>
  /xmenu edits drop <id>
  ```

  `/xmenu edits inspect <id>` shows the browser IP, hold reason, and validation checks. It also lists every privileged action (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, `chat` with commands or placeholders, `dialog-click: RUN_COMMAND`, `json` click events, and addon actions).
- **Push menus between servers**: `/xmenu push <menu> <link-or-code>` sends a local menu directly to another XaliMenu server using its edit or share link/code (direct HTTP targets require `https://` except on localhost).

## Resource Pack Delivery

With `editor.pack: ""` (default), XaliMenu auto-detects packs from Nexo (`plugins/Nexo/pack/pack.zip`), Oraxen (`plugins/Oraxen/pack/pack.zip`), and ItemsAdder (`plugins/ItemsAdder/output/generated.zip`, `output/pack.zip`, or `data/resource_pack/generated.zip`). When Nexo or ItemsAdder rebuilds its pack, open editor tabs refresh icons and items without losing unsaved edits.

To keep large packs fast, the editor uses:

1. **Direct pack URL (`editor.pack-url`)**: Downloads straight from your CDN (content delivery network, a fast file host) or S3 bucket (cloud file storage). Blank checks Nexo/ItemsAdder automatically so large files bypass your Minecraft server and relay. Make sure your host allows `GET` CORS requests (browser cross-site download rules) from `https://menu.xali.to` over HTTPS.
2. **Smart chunk loading**: If no direct URL is set, the editor downloads only the exact texture and font pieces it needs in small chunks. It caches them in your browser so repeat opens are instant.

## Editing Plugin-Shipped Menus

Menus registered by plugins or extensions (such as `xalicrates:history` or `kits:kits`) appear under their namespace in the editor's menu picker. Saving updates that plugin's `.conf` file directly (keeping its header comment and backing up to `<name>.conf.bak`). Brand-new menus made with **+ New** always save inside `plugins/XaliMenu/menus/`.

## Self-Hosting the Relay

Want to run your own relay instead of `https://menu.xali.to/relay`? The source lives in [`relay/`](https://github.com/Xalitoria/xali-menu/tree/main/relay) and responds on `/s/...`, `/relay/s/...`, `/health`, and `/relay/health`.

### Cloudflare Workers (Recommended)

Deploy the serverless relay with zero idle cost using `worker.js` and `wrangler.toml`:

```bash
cd relay
npx wrangler login
npx wrangler deploy
curl -i https://<your-worker>.workers.dev/relay/health
```

To make your relay private, set a secret token and match it in `editor.relay.token` in `config.yml`:

```bash
npx wrangler secret put XM_RELAY_TOKEN
```

### Node.js

Needs Node.js 20+ with no npm packages to install:

```bash
cd relay
node relay.js
```

Run `relay.js` behind an HTTPS reverse proxy such as Caddy or Nginx.

### Relay Environment Variables and Checklists

| Variable | Default | Description |
|---|---|---|
| `PORT`, `HOST` | `8787`, `127.0.0.1` | Listen port and bind address (`relay.js`). |
| `XM_RELAY_TOKEN` | unset | Optional secret token required to open sessions (match in `editor.relay.token`). |
| `XM_RELAY_ORIGINS` | any | Comma-separated allowed browser origins (for example `https://menu.xali.to`). |
| `XM_RELAY_TRUST_PROXY` | `false` | Set to `1` behind a local reverse proxy so browser IPs forward for `editor.verify-ip`. |
| `XM_RELAY_TRUST_CF` | `false` | Set to `1` alongside `XM_RELAY_TRUST_PROXY=1` only when all traffic arrives through Cloudflare. |
| `XM_RELAY_RECONNECT_GRACE` | `10` | Seconds (`worker.js`) to wait after a brief plugin disconnect before returning `503`. |

See [relay/README.md](https://github.com/Xalitoria/xali-menu/blob/main/relay/README.md) and [editor/README.md](https://github.com/Xalitoria/xali-menu/blob/main/editor/README.md) for full self-hosting checklists.

<details>
<summary>Contributor note: regenerating the editor schema and REFERENCE.md</summary>

After changing any menu option, built-in action, condition, catalog, trigger, or KDoc comment in the repository, refresh `editor/web/schema.json` and `REFERENCE.md`:

```bash
./gradlew :editor:schema :editor:test
node editor/tools/reference.mjs
node --test editor/web/test/
```

Both test suites fail if `schema.json` or `REFERENCE.md` is out of date.

</details>
