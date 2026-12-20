# XaliMenu Relay

Zero-visibility encrypted mailbox server for **[menu.xali.to](https://menu.xali.to)** and **[crate.xali.to](https://crate.xali.to)**, letting servers behind NAT connect outbound without opening inbound ports.

For plugin configuration (`/xmenu edit`, `/xmenu share`, `editor.relay.*`), see **[Web Editor and Relay](../wiki/Web-Editor-and-Relay.md)** ([Xalitoria Wiki](https://wiki.xalitoria.com/xali-menu/web-editor-and-relay/)).

## Security Model

- The `#<code>` fragment stays in the browser; both ends derive the session ID and AES-256-GCM key locally, so the relay only forwards opaque encrypted bytes.
- Nothing is saved to disk; sessions stay in memory (up to 2 hours on Cloudflare Workers, 4 hours on self-hosted `relay.js`).
- Supports both `/s/...` and `/relay/s/...` (plus `/health` and `/relay/health`).

## Deployment

### Cloudflare Workers (`worker.js` + `wrangler.toml`)

Uses Hibernatable Durable Objects at `https://menu.xali.to/relay/*` and `https://crate.xali.to/relay/*` (works on Free and Paid plans; set Cloudflare DNS `menu` CNAME to Proxied + SSL Full):

```console
user $ cd menu/relay
user $ npx wrangler login
user $ npx wrangler deploy
user $ curl -i https://menu.xali.to/relay/health   # -> {"ok":true,"ws":true}
```

For open relays, add Cloudflare WAF rate limits on `POST .../relay/s` (10/min/IP) and `POST .../relay/s/*/call` (120/min/IP). For private relays, run `npx wrangler secret put XM_RELAY_TOKEN` (matching `editor.relay.token`).

### Self-Hosted Node.js (`relay.js`)

Requires Node.js 20+ (no npm packages). Run behind an HTTPS reverse proxy:

```console
user $ node relay.js
```

## Environment Variables

| Variable | Default | Purpose |
|---|---|---|
| `PORT`, `HOST` | `8787`, `127.0.0.1` | Listen address for `relay.js`. |
| `XM_RELAY_TOKEN` | none | Optional bearer token required to open sessions (`editor.relay.token`). |
| `XM_RELAY_ORIGINS` | any | Comma-separated allowed browser origins (e.g. `https://menu.xali.to`). |
| `XM_RELAY_TRUST_PROXY` | `false` | Set `1` on `relay.js` behind a loopback reverse proxy to forward `X-Forwarded-For`. |
| `XM_RELAY_TRUST_CF` | `false` | Set `1` with `XM_RELAY_TRUST_PROXY=1` only when all traffic arrives via Cloudflare. |
| `XM_RELAY_RECONNECT_GRACE` | `10` | (`worker.js`) Seconds to wait after an unexpected plugin WebSocket drop. |

## Testing

```console
user $ cd menu/relay && node --test test
```

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`../LICENSE`](../LICENSE).
