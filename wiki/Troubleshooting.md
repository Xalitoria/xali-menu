# Troubleshooting

Common problems and fixes for HOCON menus, catalogs, item sources, Bedrock and dialog fallbacks, variables, commands, the web editor, and extensions.

## HOCON syntax and schema errors

### Menu fails to load or logs unknown-key warnings

**Problem:** A `.conf` menu does not load, or `/xmenu reload` prints schema warnings and keeps the previous version active.

**Fix:** Run `/xmenu validate` (or `/xmenu validate <menu>`) to print every error with its exact path and line number, then check:

- **Use kebab-case keys**: Write `max-stack-size`, `shift-left`, and `on-open`, not `max_stack_size`. Unknown keys warn with a `"did you mean ...?"` hint.
- **Quote `#` in `matrix`**: HOCON treats unquoted `#` as a comment. Quote it in both `cells` and `map`:

```hocon
matrix {
    cells = ["#########"]
    map { "#" = border }
}
```

- **Check numeric bounds**: Out-of-range values (e.g. `size = 100`, `amount = 0`, `inventory-slots` above `35`, `potion` `amplifier` above `255`) warn or refuse the file. See [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md) for valid ranges.

## Catalog values show plain text with colors stripped

**Problem:** Formatting codes (`&a`, MiniMessage tags) inside `{name}` or `{value}` from a catalog disappear.

**Fix:** XaliMenu sanitizes every catalog value through `verbatim()` to prevent player text from injecting formatting or click events. Put color codes in the `item` template around the placeholder:

```hocon
item {
    material = "paper"
    name = "&e{name}"
    lore = ["&7Rank: &f{rank}"]
}
```

## Item sources (`nexo:`, `itemsadder:`, `hdb:`, `head:`)

### Items render as barriers

**Problem:** A custom item displays as a barrier and logs a warning.

**Fix:**
1. Verify the source plugin appears in XaliMenu's startup log line (`Item sources: ...`).
2. Check the exact ID format: `nexo:ruby`, `itemsadder:myitems:ruby`, `ia:myitems:ruby`, `hdb:12345`.
3. Note that `/xmenu validate` does not query external item sources because some plugins load items asynchronously after enable.

### ItemsAdder items do not appear on Folia

**Problem:** `itemsadder:` / `ia:` items fail to load on a Folia server.

**Fix:** ItemsAdder does not support Folia and requires ProtocolLib. The `itemsadder:` / `ia:` source works on **Paper only**. Do not run Nexo and ItemsAdder on the same server.

### Player heads show the wrong skin

**Problem:** `head:<player>` does not display the expected texture.

**Fix:** `head:<player>` checks an online player's skin, then SkinsRestorer (if installed), then Mojang off-thread. For static textures independent of Mojang lookups, use `texture:` or `skull`:

```hocon
material = "player_head"
skull = "https://textures.minecraft.net/texture/<hash>"
```

## Bedrock and dialog fallbacks

### Bedrock players see a chest instead of a form (or vice versa)

**Problem:** Bedrock clients receive the wrong presentation mode.

**Fix:**
1. Inspect the player's detected profile and active presentation:

```text
/xmenu client <player>
/xmenu inspect <player>
```

2. Verify `bedrock.default-mode` (`inventory`, `touch-form`, `always-form`) in `plugins/XaliMenu/config.yml` and any `bedrock { devices/inputs/ui ... }` filters on the menu. Menus with `accept` deposit slots stay inventories unless a form mode is set explicitly.

### Java resource-pack glyphs show as boxes in Bedrock titles

**Problem:** Private Use Area font shifts or glyphs appear as missing-character boxes on Bedrock.

**Fix:** Set a plain `bedrock.title` on the menu or keep `bedrock.strip-private-use-title: true` in `plugins/XaliMenu/config.yml`:

```hocon
title = "<shift:-8><glyph:shop_bg>&8Shop"
bedrock.title = "&8Shop"
```

### `inventory-slots` overlays do not appear

**Problem:** Items assigned to `inventory-slots` are not visible.

**Fix:**
- Install **PacketEvents** (preferred) or **ProtocolLib** and confirm `player inventory:` in the startup log.
- On Bedrock Pocket UI, overlays are off by default (`bedrock.pocket-inventory-overlay: false`) due to Pocket UI limitations.
- Remove `accept` deposit slots if present; `accept` and `inventory-slots` cannot be used in the same menu.

### Older Java clients (< 1.21.6) do not fall back from dialogs or `input`

**Problem:** Java clients older than 1.21.6 do not get an anvil, inventory, or chat fallback.

**Fix:** Install **ViaVersion** so XaliMenu can detect each player's protocol version (without ViaVersion, XaliMenu assumes clients match the server version). For 1.13–1.16.5 clients with inventory desyncs, pair ViaVersion with a ViaBackwards build containing PR #1243 (merged 2026-04-10).

## Variables and database

### Variable placeholder renders literally as `%xmenu_var_net_x:0%`

**Problem:** A `network` variable placeholder does not expand and ignores `:<default>`.

**Fix:** The shared MariaDB/MySQL database is not connected yet or is unreachable. XaliMenu leaves unavailable `network` placeholders unexpanded so conditions fail closed instead of duplicating rewards. Check `database` settings in `plugins/XaliMenu/config.yml` and server logs; reconnection retries every 2, 4, ... up to 30 seconds.

### Plugin fails to enable with MariaDB

**Problem:** Startup throws a metadata query error against MariaDB (especially MariaDB 11+).

**Fix:** Set `database.type: mariadb` instead of `mysql`:

**File:** `plugins/XaliMenu/config.yml`
```yaml
database:
  type: mariadb
```

### Variable rule changes had no effect

**Problem:** Edits to `variables.rules` or `database` settings did not apply after `/xmenu reload`.

**Fix:** Restart the server. Changes to `variables.rules` and `database` require a full restart and do not migrate existing values between stores.

## Commands and clicks

### Newly added menu command does nothing

**Problem:** A new one-word command in `commands` is not recognized after `/xmenu reload`.

**Fix:** Restart the server for new or removed one-word Brigadier commands, or disable Brigadier registration on that menu so it reloads live:

```hocon
commands = ["myshop"]
register = false
```

Multi-word commands (such as `"jobs browse"`) also apply immediately on reload.

### `shift-left` clicks do not trigger

**Problem:** Bedrock touch/controller players or automated clients cannot trigger `shift-left` handlers.

**Fix:** Avoid locking required actions behind `shift-left` alone, or add action-picker labels with `bedrock.click-fallback: true` so Bedrock players can select secondary clicks:

```hocon
bedrock {
    left-label = "Buy 1"
    shift-left-label = "Buy 64"
}
```

## Web editor and relay

### Browser refuses to connect to direct HTTP (`editor.enabled: true`)

**Problem:** <https://menu.xali.to> blocks plain `http://` requests to a remote server.

**Fix:** Browsers block mixed content over HTTPS except for `127.0.0.1` and `localhost`. Either set `editor.enabled: false` to use the default HTTPS relay (`https://menu.xali.to/relay`), or place an HTTPS reverse proxy (Caddy/nginx) in front of `editor.port` and set `editor.public-url` (see [Web Editor and Relay](Web-Editor-and-Relay)).

### Saves from `/xmenu edit` are held in `/xmenu edits`

**Problem:** Saving in the web editor queues a pending edit instead of writing directly.

**Fix:** `editor.verify-ip: admin` holds saves whenever the browser IP does not match an online `xalimenu.admin` player (or is shared with an online non-admin player):

- If created from console while offline in game, review and apply the edit manually:

```text
/xmenu edits inspect <id>
/xmenu edits apply <id>
```

- Behind nginx or Caddy with direct HTTP, set `editor.trust-proxy: true` (and `editor.trust-cloudflare: true` only when traffic comes exclusively via Cloudflare).
- Behind a reverse proxy with self-hosted `relay.js`, set `XM_RELAY_TRUST_PROXY=1` on the relay and keep `editor.relay.trust-ip: true`.

### Resource pack fails to load in the web editor

**Problem:** Custom glyphs or models do not appear in <https://menu.xali.to>.

**Fix:**
- When using `editor.pack-url` (or Nexo's S3/CDN URL), add a CORS rule allowing `GET` from `https://menu.xali.to` over HTTPS.
- Relays without HTTP Range support reject full pack downloads over 5 MB; ensure Range requests (`GET /v1/pack`) are not stripped by a proxy, or set `editor.pack-url` to a CORS-enabled CDN.

## Extension classloading

### Extension shows `failed: it uses ..., which is not there`

**Problem:** An extension fails to load when its target plugin is not installed.

**Fix:** Remove all imports and type references to the target plugin from the `MenuExtension` subclass's fields, constructor, and method signatures. Move them into separate bridge classes loaded only inside `register(context)` (see [Extensions](Extensions#third-party-class-isolation)).

### `LinkageError` or `ClassCastException` in an addon or extension

**Problem:** Runtime class mismatch when calling `XaliMenuApi` or a target plugin.

**Fix:** Do not shade `net.xalitoria.menu:api`, `kotlin-stdlib`, or target plugins into your jar. Declare them `compileOnly` (Maven `provided`):

**File:** `build.gradle.kts`
```kotlin
dependencies {
    compileOnly("net.xalitoria.menu:api:0.14.0")
}
```

### Updated extension jar did not load after `/xmenu reload`

**Problem:** Replacing a jar in `plugins/XaliMenu/extensions/` and running `/xmenu reload` keeps the old extension active.

**Fix:** Run the extension reload command:

```text
/xmenu extensions reload
```
