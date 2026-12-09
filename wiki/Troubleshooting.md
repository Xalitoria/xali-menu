# Troubleshooting

This page lists common issues with HOCON menus, catalogs, custom item sources, Bedrock and dialog fallbacks, shared variables, the web editor/relay, and extension jars.

## HOCON syntax and schema errors

### A menu fails to load or logs unknown-key warnings

Run `/xmenu validate` (or `/xmenu validate <menu>`) to list every error and warning with its path and line number:

- **Snake case vs kebab case**: XaliMenu keys use kebab-case (`max-stack-size`, `shift-left`, `on-open`), not snake_case (`max_stack_size`). Unknown keys log a warning with a "did you mean ...?" suggestion and are ignored.
- **Unquoted `#` in `matrix`**: In HOCON, `#` starts a comment. Always quote `"#"` in both `cells` strings and `matrix.map` keys (`map { "#" = border }`).
- **Out-of-range numbers**: Values outside `@Within` schema bounds (e.g. `size = 100`, `amount = 0`, `inventory-slots` past `35`, `potion` `amplifier` above `255`) either warn or refuse the file. Check [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md) for valid ranges.
- **Invalid reload leaves old menu active**: `/xmenu reload <menu>` keeps the previously working menu loaded if the edited file fails to parse.

## Catalog values show plain text with colors stripped

XaliMenu passes all catalog values (`{name}`, `{value}`, etc.) through `verbatim()` before inserting them into text. Any `&` codes or MiniMessage tags inside a catalog value are stripped on purpose so player-controlled strings cannot inject formatting or click events.

**Fix:** Apply color codes or MiniMessage tags inside the menu's `item` template around the placeholder:

```hocon
# Correct: formatting lives in the template, not inside {name}
item {
    material = "paper"
    name = "&e{name}"
    lore = ["&7Rank: &f{rank}"]
}
```

## Item sources (`nexo:`, `itemsadder:`, `hdb:`, `head:`)

### Items show up as barriers

An item source that cannot be resolved renders as a barrier and logs a single warning:

- Confirm the plugin is listed in XaliMenu's startup log line (`Item sources: ...`).
- Remember that `/xmenu validate` does not query external item sources because some plugins load their custom items asynchronously after enable.
- Verify the exact ID (for example `nexo:ruby`, `itemsadder:myitems:ruby`, `ia:myitems:ruby`, `hdb:12345`).

### `itemsadder:<id>` items do not appear on Folia

ItemsAdder refuses to load on Folia and requires ProtocolLib. The `itemsadder:` / `ia:` item source therefore works on **Paper only**. Do not install Nexo and ItemsAdder on the same server.

### Player heads do not show the expected skin

- `head:<player>` uses an online player's own skin first, then SkinsRestorer (if installed), then Mojang's API off-thread.
- For static custom textures that never depend on Mojang lookups, use `texture:<base64>` or `skull = "https://textures.minecraft.net/texture/..."`.

## Bedrock and dialog fallbacks

### Bedrock players see a chest inventory instead of a form (or vice versa)

1. Run `/xmenu client <player>` to verify that Floodgate or Geyser-Spigot detected the player as `bedrock`, and check their detected `os`, `device`, `input`, and `ui` profile.
2. Run `/xmenu inspect <player>` while the menu is open to see which presentation XaliMenu selected (`java dialog`, `legacy dialog fallback chest`, `bedrock form`, or inventory).
3. Check `bedrock.default-mode` in `config.yml` (`inventory`, `touch-form`, `always-form`) and any `bedrock { devices/inputs/ui ... }` filters on the menu. Menus with `accept` deposit slots remain inventories unless a form mode is explicitly set.

### Java resource-pack glyphs show as broken boxes in Bedrock titles

Set a plain `bedrock.title` on the menu, or keep `bedrock.strip-private-use-title: true` in `config.yml` so Private Use Area characters are automatically removed for Bedrock viewers.

### `inventory-slots` overlays do not appear

- Ensure **PacketEvents** (preferred) or **ProtocolLib** is installed; check `player inventory:` in the startup log.
- On Bedrock Pocket UI, overlays are disabled by default (`bedrock.pocket-inventory-overlay: false`) because Pocket UI handles packet overlays poorly.
- Menus that use `accept` deposit slots cannot also use `inventory-slots`.

### Older Java clients (< 1.21.6) do not fall back from dialogs or `input`

Install **ViaVersion** so XaliMenu can detect each player's client protocol version. Without ViaVersion, XaliMenu assumes clients match the server version and sends native dialogs. For 1.13–1.16.5 clients experiencing inventory desyncs, pair ViaVersion with a ViaBackwards build containing PR #1243 (merged 2026-04-10).

## Variables and database

### A variable placeholder renders literally as `%xmenu_var_net_x:0%`

The variable is routed to the `network` store and the shared MariaDB/MySQL database is not connected yet (or is temporarily unreachable). XaliMenu intentionally leaves unavailable network placeholders unexpanded—ignoring `:<default>`—so conditions fail closed instead of granting duplicate rewards. Check `database` settings in `config.yml` and server logs; reconnection retries every 2, 4, ... up to 30 seconds.

### Plugin fails to enable with MariaDB

Set `database.type: mariadb` in `config.yml`. Using `mysql` against MariaDB 11+ breaks Exposed's metadata queries.

### Variable rule changes had no effect

Changes to `variables.rules` and `database` settings require a full server restart and do not migrate existing values between stores.

## Commands and clicks

### Newly added menu command does nothing

One-word commands in a menu's `commands` list are registered with Brigadier at server startup. Adding or removing one-word registered commands requires a server restart (XaliMenu warns about changed commands on `/xmenu reload`). Multi-word commands and menus with `register = false` apply immediately on reload.

### `shift-left` clicks do not trigger

Automated clients and Bedrock touch/controller players do not emit `SHIFT_LEFT` / `SHIFT_RIGHT` click events. Avoid locking essential actions behind `shift-left` alone, or define `bedrock.shift-left-label` with `bedrock.click-fallback: true` so Bedrock players can choose it from the action picker.

## Web editor and relay

### Browser refuses to connect to direct HTTP endpoint (`editor.enabled: true`)

<https://menu.xali.to> is served over HTTPS, so browsers block plain `http://` requests to remote servers (only `http://127.0.0.1` and `http://localhost` are exempt). Either leave `editor.enabled: false` to use the default HTTPS encrypted relay (`https://menu.xali.to/relay`), or put an HTTPS reverse proxy (Caddy/nginx) in front of `editor.port` and set `editor.public-url`.

### Saves from `/xmenu edit` are held in `/xmenu edits` instead of writing directly

`editor.verify-ip: admin` (the default) holds saves whenever the browser IP does not match an online `xalimenu.admin` player (or is shared with an online non-admin player):

- If you ran `/xmenu edit` from console while offline in game, inspect and apply with `/xmenu edits inspect <id>` and `/xmenu edits apply <id>`.
- If running a direct HTTP endpoint behind nginx/Caddy, enable `editor.trust-proxy: true` (and `editor.trust-cloudflare: true` only when behind Cloudflare).
- If using a self-hosted `relay.js` behind a reverse proxy, set `XM_RELAY_TRUST_PROXY=1` on the relay and keep `editor.relay.trust-ip: true`.

### Resource pack fails to load in the web editor

- When using `editor.pack-url` (or Nexo's S3/CDN URL), add a CORS rule on the bucket allowing `GET` from `https://menu.xali.to` over HTTPS.
- Through a relay without HTTP Range support, full pack downloads larger than 5 MB are refused; XaliMenu's editor automatically uses range requests (`GET /v1/pack`), or configure `editor.pack-url` for direct CDN download.

## Extension classloading

### Extension shows `failed: it uses ..., which is not there`

Your `MenuExtension` subclass references a class from a missing third-party plugin in a field, constructor, or method signature. Move all imports of the target plugin into separate bridge/helper classes loaded only inside `register(context)` (see [Extensions](Extensions#third-party-class-isolation-critical)).

### `LinkageError` or `ClassCastException` in an addon or extension

You shaded `net.xalitoria.menu:api`, the Kotlin stdlib, or the target plugin into your jar. Declare all of them as `compileOnly` (Maven `provided`) and rebuild a thin jar.

### Updated extension jar did not load after `/xmenu reload`

`/xmenu reload` reloads configuration, language, and `.conf` menus only. Run `/xmenu extensions reload` to unload old extension jars, scan `plugins/XaliMenu/extensions/` again, and reload menus.
