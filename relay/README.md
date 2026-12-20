# XaliMenu relay

**The XaliMenu relay** is a small, encrypted mailbox server that lets the web editor at <https://menu.xali.to> (and the XaliCrates editor at <https://crate.xali.to>) talk to a Minecraft server that only makes outbound connections. Both `/xmenu edit` and `/xmenu share` use it—see [Share through a relay](../editor/README.md#3-share-through-a-relay-optional) for plugin setup.

> [!NOTE]
> `https://menu.xali.to/relay` (and `https://crate.xali.to/relay` for XaliCrates) are the default URLs in `config.yml`. Deploying the public Cloudflare Worker is tracked in [`PLAN.md`](../PLAN.md#web-editor-and-relay); until it is live, you can deploy `worker.js` to your own Cloudflare account or self-host `relay.js` with Node.js below.

## Contents

- [How it protects your data](#how-it-protects-your-data)
- [Deployment](#deployment): [Cloudflare Workers](#cloudflare-workers-recommended-for-public-use), [Self-hosted Node.js](#self-hosted-nodejs)
- [Configuration](#configuration)
- [Development](#development)
- [See also](#see-also)

## How it protects your data

- **End-to-end encrypted:** The editor link looks like `https://menu.xali.to/#<code>`. Everything after `#` stays in your browser and is never sent to the server. Both the plugin and the browser turn that 12-character code into a 22-character session ID and a 256-bit AES-GCM encryption key.
- **Zero visibility:** Because the relay never sees the code or the key, it only passes opaque encrypted bytes. It cannot read your menus or resource packs.
- **Nothing saved to disk:** Messages wait in memory for at most 30 seconds until the plugin replies, then disappear. A session is dropped when the plugin disconnects or its time limit runs out (up to 2 hours on the Cloudflare Worker, or 4 hours on self-hosted `relay.js`).
- **Flexible routing:** Both `/s/...` and `/relay/s/...` paths (plus `/health` and `/relay/health`) work out of the box. You can reverse-proxy `https://menu.xali.to/relay/` to `relay.js` whether or not your proxy strips the `/relay` prefix.

## Deployment

### Cloudflare Workers (recommended for public use)

`worker.js` and `wrangler.toml` run the relay on Cloudflare Workers using **Hibernatable Durable Objects** (works on both Free and Paid plans). It mounts at `https://menu.xali.to/relay/*` and `https://crate.xali.to/relay/*` while GitHub Pages keeps serving the static editor files on `https://menu.xali.to/*` and `https://crate.xali.to/*`.

- **Low cost at scale:** The plugin connects over a Hibernatable WebSocket (`wss://menu.xali.to/relay/s/<id>/ws`). Cloudflare holds idle sockets open at the edge for zero Durable Object compute billing, and answers `"ping"` heartbeats automatically with `"pong"` without waking the Worker.
- **Fast pack transfers:** Small encrypted replies travel over the WebSocket. Large resource-pack chunks (over 512 KB, up to 8 MB) travel over HTTP and are cached in the browser's IndexedDB by `packHash`.
- **Zero disk storage:** Session state lives only on the in-memory WebSocket attachment and disappears when the session closes.

1. In Cloudflare DNS for `xali.to`, make sure the `menu` CNAME (`xalitoria.github.io`) is **Proxied** (orange cloud) with SSL/TLS mode set to **Full**.
2. Deploy once from `menu/relay`:

   ```console
   user $ cd menu/relay
   user $ npx wrangler login
   user $ npx wrangler deploy
   ```

3. For an open public relay, add two **Cloudflare WAF Rate Limiting** rules on `xali.to` (included on the Free plan):
   - `POST https://menu.xali.to/relay/s` — limit to **10 requests per minute per IP** (stops session-creation floods).
   - `POST https://menu.xali.to/relay/s/*/call` — limit to **120 requests per minute per IP**.
4. *(Optional)* To make a private relay, require a bearer token to open sessions (set the same value under `editor.relay.token` in `config.yml`):

   ```console
   user $ npx wrangler secret put XM_RELAY_TOKEN
   ```

5. *(Optional)* For automatic deploys from GitHub Actions, add `CLOUDFLARE_API_TOKEN` (permissions: Workers Scripts Edit, Workers Routes Edit) and `CLOUDFLARE_ACCOUNT_ID` to your repository's Actions secrets. `menu/.github/workflows/relay.yml` will test and deploy changes on every push to `main`.

Check that the Worker is up:

```console
user $ curl -i https://menu.xali.to/relay/health
# -> {"ok":true,"ws":true}
```

### Self-hosted Node.js

You need Node.js 20 or newer, with no npm packages and no build step. Copy `relay.js` to your host and run it:

```console
user $ node relay.js
XaliMenu relay on port 8787
```

For production, run it under your server's service manager (such as systemd) behind an HTTPS reverse proxy (such as Caddy or nginx).

## Configuration

The relay reads settings from environment variables:

| Variable | Default | Meaning |
|---|---|---|
| `PORT`, `HOST` | `8787`, `127.0.0.1` | Address and port to listen on. Put an HTTPS reverse proxy in front of it—browsers refuse plain `http://` calls from an `https://` editor page (except on localhost). |
| `XM_RELAY_TOKEN` | none | When set, only requests with this bearer token can open a session (match it in `editor.relay.token`). Leave unset to allow any server to use the relay. |
| `XM_RELAY_ORIGINS` | any | Comma-separated browser origins allowed to call the relay, such as `https://menu.xali.to`. |
| `XM_RELAY_TRUST_PROXY` | `false` | Set to `1` on self-hosted `relay.js` behind a local reverse proxy on loopback (`127.0.0.1` or `::1`) so `X-Forwarded-For` is passed along for `editor.verify-ip`. (`worker.js` always uses Cloudflare's unspoofable `CF-Connecting-IP`.) |
| `XM_RELAY_TRUST_CF` | `false` | Set to `1` alongside `XM_RELAY_TRUST_PROXY=1` on self-hosted `relay.js` **only** when all traffic arrives through Cloudflare, trusting `CF-Connecting-IP` before `X-Forwarded-For`. |
| `XM_RELAY_RECONNECT_GRACE` | `10` | (`worker.js` only) Seconds to wait after an unexpected plugin WebSocket drop before returning `503` offline to browsers. A clean close (`1000`) ends the session right away. |

## Development

The wire protocol is documented in the header comment of `relay.js`. Run the tests from `menu/relay`:

```console
user $ node --test test
```

## See also

- [Web editor](../editor/README.md) — the editor site and plugin setup for `/xmenu edit` and `/xmenu share`
- [XaliMenu](../README.md) — the plugin
- [XaliMenu plan](../PLAN.md) — hosted relay deployment status and roadmap
- [Live tests](../live/README.md) — `bot/relay.js` tests the full relay flow with a bot
