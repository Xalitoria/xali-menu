# Web Editor and Relay

The **XaliMenu web editor** at [menu.xali.to](https://menu.xali.to) lets you build and edit your server's exact `.conf` menu files right in your browser — with live error checks, visual item pickers, and resource-pack previews.

## Live Editing Workflow

1. Start an edit session in game or from console:

   ```text
   /xmenu edit
   /xmenu edit shop --auto-reload
   ```

   Adding `--auto-reload` reloads each menu automatically as soon as you save.

2. Open the link printed in chat (`https://menu.xali.to/#<code>`), which includes a 12-character session code.
3. Edit your menus in the browser:
   - **Visual slot grid**: Click or drag items between slots (hold `Alt` or `Ctrl` to copy), click player-inventory rows to set `inventory-slots`, or use **Place in more slots**.
   - **Visual pickers**: Built-in editors for `matrix` grids, `banner` layers, `firework` bursts, `potion` effects, `book` pages, `food`, `tool` rules, armor `trim`, `fish` buckets, `attributes`, and `color`.
   - **Safe / Unsafe mode**: Safe mode (default) shows only item options that make sense for that item while leaving extra keys untouched.
   - **Device preview (`View as`)**: Preview `Java (1.21.6+)`, `Java (< 1.21.6)`, `Bedrock (PC)`, `Bedrock (Mobile)`, and `Bedrock (Console)` — including live Java dialogs, older-client fallbacks, and Bedrock forms.
   - **Raw tab**: Edit HOCON directly with instant syntax and error checks (`Ctrl+S` applies and saves).
   - **Pack & glyph bar**: Browse Nexo, Oraxen, or ItemsAdder custom icons and items rendered from your server's resource pack, and insert spacing shifts so custom background images line up behind the menu title.
4. Save (`Ctrl+S` or **Save to server**). XaliMenu checks the file, backs up your old file to `<name>.conf.bak`, and writes the new `.conf` safely. (If IP verification in `editor.verify-ip` does not match an online admin, the save pauses safely in `/xmenu edits` for manual approval.)
5. Apply changes with `/xmenu reload [menu]` (skipped automatically with `--auto-reload`). Close sessions early anytime with `/xmenu edit stop`. Sessions also expire after `editor.session-minutes` (default `60`, capped at **2 hours** on the hosted Cloudflare Worker relay and **4 hours** by default on a self-hosted Node.js relay).

> [!TIP]
> If your server restarts or disconnects while you are editing, your unsaved changes stay safe in browser draft recovery. Use the disconnect banner to reconnect, save to another server, download the `.conf` file, or copy a `#data=` share link.

## Connection Modes

| Mode | Settings | Notes |
|---|---|---|
| **Encrypted relay (default)** | `editor.enabled: false`, `editor.relay.url` set (`https://menu.xali.to/relay`) | Outbound connection only — no open firewall ports needed. Gives links with a 12-character session code (`https://menu.xali.to/#<code>`). |
| **Direct HTTP endpoint** | `editor.enabled: true` | Plugin listens directly on `editor.host:editor.port`. Works locally on `127.0.0.1`, or remotely behind an HTTPS reverse proxy (a web server like Caddy or Nginx that handles HTTPS for you) using `editor.public-url`. |
| **Offline `#data=` link** | Both `editor.enabled` and `editor.relay.url` disabled | Requires `/xmenu edit <menu>`. Packs one menu inside the URL so you can edit offline and download the `.conf` file. |

### Direct HTTP Behind a Reverse Proxy

On remote servers, keep `editor.host: 127.0.0.1` and put a reverse proxy (Caddy or Nginx with HTTPS) in front of `editor.port`:

**File:** `/etc/caddy/Caddyfile`
```caddyfile
menu-api.example.com {
    reverse_proxy 127.0.0.1:8123
}
```

**File:** `/etc/nginx/conf.d/xalimenu.conf`
```nginx
server {
    listen 443 ssl;
    server_name menu-api.example.com;

    # Point these to your real TLS certificate files (e.g. from Certbot / Let's Encrypt)
    ssl_certificate     /etc/letsencrypt/live/menu-api.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/menu-api.example.com/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8123;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

If you use Nginx, test your config with `sudo nginx -t` before reloading Nginx. Then point XaliMenu at your HTTPS address:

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

Both `/xmenu edit` and `/xmenu share` support the encrypted relay (`editor.relay.url`, default `https://menu.xali.to/relay`) and direct HTTP (`editor.enabled: true`). When **both** are enabled, `/xmenu edit` prefers direct HTTP while `/xmenu share` prefers the relay.

> [!WARNING]
> **Treat edit links like temporary passwords.** Anyone with an active `/xmenu edit` or `/xmenu share` link can read menus or submit edits until the session expires or you run `/xmenu edit stop` / `/xmenu share stop`.

How each connection mode stays safe:

- **Encrypted relay mode**: Your 12-character session code sits in the `#` part of the URL, which browsers never send to websites or relays. Your server and browser encrypt all menu data directly between themselves, so the relay cannot read your menus or write files.
- **Direct HTTP mode**: Traffic goes straight from your browser to your server's web address. Always place an HTTPS reverse proxy (Caddy or Nginx) in front of `127.0.0.1:8123` on remote hosts so traffic is encrypted.
- **Blocks edited or re-sent requests**: Requests that are modified, oversized, re-sent, or older than 2 minutes are rejected automatically. The web editor also clears the session code from your browser address bar right after connecting.
- **IP checks (`editor.verify-ip`, default `admin`)**: In `admin` mode, `/xmenu edit` saves write straight to disk only if your browser IP matches the session creator **or** an online `xalimenu.admin` player (and no online non-admin shares that IP). Unmatched saves, console links with no matching online admin, and all `/xmenu share` saves wait safely in `/xmenu edits`. Player-created edit sessions stop if the creator goes offline or loses `xalimenu.admin`.

### Builder Sharing and Review

Choose the right share command for your team:

- **Let builders propose edits (waits for admin approval)**: `/xmenu share [menu]`
- **Read-only preview link (cannot submit edits)**: `/xmenu share readonly [menu]`
- **Close your active share links early**: `/xmenu share stop`

Review pending edits from game or console:

1. List waiting edits and inspect one:
   ```text
   /xmenu edits
   /xmenu edits inspect <id>
   ```
   `/xmenu edits inspect <id>` shows the browser IP, why it was held, error checks, and every privileged action (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, `chat` with commands or placeholders, `dialog-click: RUN_COMMAND`, `json` click events, and addon actions).
2. Then **either** approve and apply the edit **or** discard it:
   - Approve and reload: `/xmenu edits apply <id>`
   - Discard without saving: `/xmenu edits drop <id>`

- **Push menus between servers**: `/xmenu push <menu> <link-or-code>` sends a local menu directly to another XaliMenu server using its edit or share link or 12-character session code (direct HTTP targets require `https://` except on localhost).

## Resource Pack Delivery

With `editor.pack: ""` (default), XaliMenu auto-detects packs from Nexo (`plugins/Nexo/pack/pack.zip`), Oraxen (`plugins/Oraxen/pack/pack.zip`), and ItemsAdder (`plugins/ItemsAdder/output/generated.zip`, `output/pack.zip`, or `data/resource_pack/generated.zip`). When Nexo or ItemsAdder rebuilds its pack, open editor tabs refresh icons and items without losing unsaved edits.

To keep large packs fast, the editor uses:

1. **Direct pack URL (`editor.pack-url`)**: Downloads straight from your CDN (content delivery network, a fast file host) or S3 bucket (cloud file storage). Blank checks Nexo/ItemsAdder automatically so large files bypass your Minecraft server and relay. Make sure your host allows `GET` CORS requests (browser cross-site download rules) from `https://menu.xali.to` over HTTPS.
2. **Smart chunk loading**: If no direct URL is set, the editor downloads only the exact texture and font pieces it needs in small chunks. It caches them in your browser so repeat opens are instant.

## Editing Plugin-Shipped Menus

Menus registered by plugins or extensions (such as `xalicrates:history` or `kits:kits`) appear under their namespace in the editor's menu picker. Saving updates that plugin's `.conf` file directly (keeping its header comment and backing up to `<name>.conf.bak`). Brand-new menus made with **+ New** always save inside `plugins/XaliMenu/menus/`.

## Self-Hosting the Relay

Want to run your own relay instead of `https://menu.xali.to/relay`? The source lives in [`xali-web/relay`](https://github.com/Xalitoria/xali-web/tree/main/relay) and responds on `/s/...`, `/relay/s/...`, `/health`, and `/relay/health`.

### Cloudflare Workers (Recommended)

Deploy the serverless relay with zero idle cost using `worker.js` and `wrangler.toml`:

1. Open `relay/wrangler.toml` and **remove or replace** Xalitoria's `menu.xali.to` and `crate.xali.to` routes with your own domain (or leave routes empty to use your `workers.dev` URL). Set `XALI_RELAY_ORIGINS` (for example `https://menu.xali.to`) if you want to restrict which editor sites can connect.
2. Log in, deploy, and test the health endpoint:

```bash
cd relay
npx wrangler login
npx wrangler deploy
curl -i "https://my-relay.example.workers.dev/relay/health"
```

3. Set `editor.relay.url` in `plugins/XaliMenu/config.yml` to your deployed relay URL (such as `https://my-relay.example.workers.dev/relay`). To make your relay private, set a secret token and put the exact same token in `editor.relay.token`:

```bash
npx wrangler secret put XALI_RELAY_TOKEN
```

### Node.js

Needs Node.js 20+ with no npm packages to install:

```bash
cd relay
node relay.js
```

Run `relay.js` behind an HTTPS reverse proxy such as Caddy or Nginx, then point `editor.relay.url` in `plugins/XaliMenu/config.yml` at your HTTPS URL.

### Relay Environment Variables and Checklists

| Variable | Default | Description |
|---|---|---|
| `PORT`, `HOST` | `8787`, `127.0.0.1` | Listen port and bind address (`relay.js`). |
| `XALI_RELAY_TOKEN` | unset | Optional secret token required to open sessions (match in `editor.relay.token`). |
| `XALI_RELAY_ORIGINS` | any | Comma-separated allowed browser origins (for example `https://menu.xali.to`). |
| `XALI_RELAY_TRUST_PROXY` | `0` | Set to `1` behind a local reverse proxy so browser IPs forward for `editor.verify-ip`. |
| `XALI_RELAY_TRUST_CF` | `0` | Set to `1` alongside `XALI_RELAY_TRUST_PROXY=1` only when all traffic arrives through Cloudflare. |
| `XALI_RELAY_RECONNECT_GRACE` | `10` | Seconds (`worker.js`) to wait after a brief plugin disconnect before returning `503`. |

See [xali-web/relay/README.md](https://github.com/Xalitoria/xali-web/blob/main/relay/README.md) and [editor/README.md](https://github.com/Xalitoria/xali-menu/blob/main/editor/README.md) for full self-hosting checklists.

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
