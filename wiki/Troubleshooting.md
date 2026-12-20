# Troubleshooting

Common problems and clear fixes for `.conf` menus, catalogs, custom items, Bedrock and dialog fallbacks, variables, commands, the web editor, and extensions.

## Menu Syntax, Schema, and Catalogs

### Menu Fails to Load or Logs Unknown-Key Warnings

**Why this happens:**
A `.conf` file has a typo, an unquoted `#` character, or an out-of-range value, so XaliMenu logs warnings or keeps the previous working copy active.

**How to fix it:**
Run `/xmenu validate` (or `/xmenu validate <menu>`) to see every error with its exact path and line number, then check:

- **Use kebab-case keys** (lowercase words joined by hyphens): Write `max-stack-size`, `shift-left`, and `on-open`, not `max_stack_size`. Unknown keys print a `"did you mean ...?"` hint.
- **Quote `#` inside `matrix`**: HOCON treats an unquoted `#` as a comment. Put quotes around `#` in both `cells` and `map`, and define the mapped item inside `items`:

  **File:** `plugins/XaliMenu/menus/example.conf`
  ```hocon
  title = "&8Example"
  size = 27
  matrix {
      cells = ["#########"]
      map { "#" = border }
  }
  items {
      border { material = "gray_stained_glass_pane", name = " " }
  }
  ```

- **Check number limits**: Out-of-range numbers (such as `amount = 0`, `inventory-slots` above `35`, or `potion` `amplifier` above `255`) log a warning — and refuse the menu if a layout or action cannot be built from them (such as an invalid chest `size`). See [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md) for valid ranges.

### Catalog Values Show Plain Text With Colors Stripped

**Why this happens:**
XaliMenu strips color codes and MiniMessage tags from catalog values (`{name}`, `{value}`, and so on) so player-controlled names cannot inject fake colors or click commands.

**How to fix it:**
Put your color formatting inside `pages.item` around the placeholder:

**File:** `plugins/XaliMenu/menus/example-pages.conf`
```hocon
title = "&8Ranks"
size = 27
pages {
    catalog { type = "values", list = ["VIP", "MVP"] }
    slots = [10, 11]
    item {
        material = "paper"
        name = "&e{value}"
        lore = ["&7Rank: &f{value}"]
    }
}
```

## Custom Item Sources (`nexo:`, `itemsadder:`, `hdb:`, `head:`)

### Custom Items Render as Barriers

**Why this happens:**
The custom item plugin was not detected, the item ID format is wrong, or the item plugin has not finished loading its items yet.

**How to fix it:**
1. Check XaliMenu's startup log line (`Item sources: ...`) to confirm the plugin was detected.
2. Double-check the ID format: `nexo:ruby`, `itemsadder:myitems:ruby`, `ia:myitems:ruby`, or `hdb:12345`.
3. Keep in mind that `/xmenu validate` skips external item lookups because some item plugins load asynchronously after startup.

### ItemsAdder Items Do Not Appear on Folia

**Why this happens:**
ItemsAdder does not support Folia and requires ProtocolLib.

**How to fix it:**
Use `itemsadder:` / `ia:` items on **Paper only**. Also avoid running Nexo and ItemsAdder on the same server — both manage custom server resource packs and item models, which causes pack and texture conflicts.

### Player Heads Show the Wrong Skin

**Why this happens:**
`head:<player>` looks up an online player's skin first, then SkinsRestorer (if installed), then Mojang in the background. Offline or rate-limited lookups can show a default skin.

**How to fix it:**
For fixed textures that never depend on Mojang lookups, use `texture:` or `skull` inside an item:

**File:** `plugins/XaliMenu/menus/profile.conf`
```hocon
title = "&8Profile"
size = 27
items {
    avatar {
        slot = 13
        material = "player_head"
        skull = "https://textures.minecraft.net/texture/<hash>"
    }
}
```

## Bedrock and Dialog Fallbacks

### Bedrock Players See a Chest Instead of a Form (or Vice Versa)

**Why this happens:**
Either `bedrock.default-mode` in `config.yml`, a `bedrock` device/input filter on the menu, or an `accept` deposit slot is choosing a different display mode.

**How to fix it:**
1. Check the player's detected client profile and active menu layout:

   ```text
   /xmenu client <player>
   /xmenu inspect <player>
   ```

2. Check `bedrock.default-mode` (`inventory`, `touch-form`, `always-form`) in `plugins/XaliMenu/config.yml` and any `bedrock { devices/inputs/ui ... }` filters in the menu file. Menus with `accept` deposit slots stay chests unless you set a form mode directly.

### Java Resource-Pack Icons Show as Missing-Character Boxes on Bedrock

**Why this happens:**
Java resource-pack font glyphs use special Private Use Area characters (reserved Unicode slots used for custom icons) that Bedrock clients cannot render in chest titles.

**How to fix it:**
Add a plain `bedrock.title` to the menu, or keep `bedrock.strip-private-use-title: true` in `plugins/XaliMenu/config.yml`:

**File:** `plugins/XaliMenu/menus/shop.conf`
```hocon
title = "<shift:-8><glyph:shop_bg>&8Shop"
bedrock.title = "&8Shop"
```

### `inventory-slots` Overlays Do Not Appear

**Why this happens:**
No packet plugin is installed, the player is on Bedrock Pocket UI (where overlays are off by default), or the menu also defines `accept` deposit slots.

**How to fix it:**
- Install **PacketEvents** (preferred) or **ProtocolLib** and confirm `player inventory:` appears in the startup log.
- On Bedrock Pocket UI, overlays stay off by default (`bedrock.pocket-inventory-overlay: false`) because Pocket UI does not render them reliably.
- Remove `accept` slots from the menu if present; `accept` and `inventory-slots` cannot be combined in the same menu.

### Older Java Clients (< 1.21.6) Do Not Get Dialog or `input` Fallbacks

**Why this happens:**
Without ViaVersion installed, XaliMenu cannot detect that a player is using an older Minecraft version and assumes they match the server version.

**How to fix it:**
Install **ViaVersion** so XaliMenu detects each player's Minecraft version. If 1.13–1.16.5 players see inventory desyncs, pair ViaVersion with a recent **ViaBackwards** build.

## Variables and Database

### Variable Placeholder Shows Literally as `%xmenu_var_net_x:0%`

**Why this happens:**
The shared MariaDB/MySQL database has not finished its initial connection on startup yet (or failed to connect at boot). Until the first load succeeds, XaliMenu leaves unavailable `network` placeholders unexpanded (ignoring `:<default>`) so checks fail safely instead of giving rewards early. (Once loaded, cached values stay readable during temporary mid-run disconnects while writes retry in the background.)

**How to fix it:**
Check your `database` settings in `plugins/XaliMenu/config.yml` and look for connection errors in the console. XaliMenu automatically tries to reconnect in the background (up to every 30 seconds).

### Plugin Fails to Start With MariaDB

**Why this happens:**
`database.type` is set to `mysql` instead of `mariadb`. The MySQL driver cannot read MariaDB 11+ table metadata and fails during startup.

**How to fix it:**
Set `database.type: mariadb` and restart the server:

**File:** `plugins/XaliMenu/config.yml`
```yaml
database:
  type: mariadb
```

### Changes to `variables.rules` or `database` Had No Effect

**Why this happens:**
Database connections and variable store rules are loaded only at startup and are not changed by `/xmenu reload`.

**How to fix it:**
Restart the server fully. Remember that changing `variables.rules` does not move old values between `memory`, `local`, and `network` stores.

## Commands and Clicks

### Newly Added Menu Command Does Not Tab-Complete (or Removed Command Still Appears)

**Why this happens:**
One-word commands in `commands` only register with Minecraft's command list on server startup. After `/xmenu reload`, XaliMenu intercepts **newly added** one-word commands so they already work when a player runs them. Only tab completion, client command highlighting, and removing old commands wait for a restart.

**How to fix it:**
Restart the server when you want tab completion for a new one-word command (or to fully remove an old one). If you do not need tab completion, set `register = false` at the top of that menu file:

**File:** `plugins/XaliMenu/menus/myshop.conf`
```hocon
title = "&8My Shop"
size = 27
commands = ["myshop"]
register = false
```

Multi-word commands (such as `"jobmenu browse"`) also take effect right away on `/xmenu reload`.

### `shift-left` Clicks Do Not Trigger

**Why this happens:**
Bedrock touch and controller players (and automated clients) cannot send shift-clicks directly.

**How to fix it:**
Do not hide required actions behind `shift-left` alone. Add action-picker labels inside the item's `bedrock` block with `bedrock.click-fallback: true` so Bedrock players can pick secondary clicks from a list:

**File:** `plugins/XaliMenu/menus/shop.conf`
```hocon
title = "&8Shop"
size = 27
items {
    buy {
        slot = 13
        material = "diamond"
        name = "&bDiamond"
        click {
            left.actions = [{ type = "message", text = "&aBought 1!" }]
            shift-left.actions = [{ type = "message", text = "&aBought 64!" }]
        }
        bedrock {
            left-label = "Buy 1"
            shift-left-label = "Buy 64"
        }
    }
}
```

## Web Editor and Relay

### Browser Refuses to Connect to Direct HTTP (`editor.enabled: true`)

**Why this happens:**
Web browsers block plain `http://` connections from the HTTPS site [menu.xali.to](https://menu.xali.to) to any address except `127.0.0.1` and `localhost`.

**How to fix it:**
Set `editor.enabled: false` to use the built-in HTTPS relay (`https://menu.xali.to/relay`), or put an HTTPS reverse proxy (Caddy or Nginx) in front of `editor.port` and set `editor.public-url` (see [Web Editor and Relay](Web-Editor-and-Relay)).

### Saves From `/xmenu edit` Wait in `/xmenu edits`

**Why this happens:**
`editor.verify-ip: admin` holds saves for manual review if the browser IP does not match the session owner or an online `xalimenu.admin` player. It also holds saves when an online non-admin shares that IP. Player-created edit sessions are revoked if the owner goes offline or loses `xalimenu.admin`.

**How to fix it:**
- If you created the link from console while offline in game, inspect and apply the edit manually:

  ```text
  /xmenu edits inspect <id>
  /xmenu edits apply <id>
  ```

- Behind Nginx or Caddy with direct HTTP, set `editor.trust-proxy: true` (and `editor.trust-cloudflare: true` only if all traffic comes through Cloudflare).
- Behind a reverse proxy with self-hosted `relay.js`, set `XALI_RELAY_TRUST_PROXY=1` on the relay and keep `editor.relay.trust-ip: true`.

### Resource Pack Fails to Load in the Web Editor

**Why this happens:**
Your external pack URL may be missing CORS headers (browser cross-site download permissions) for `https://menu.xali.to`. A reverse proxy may also be stripping HTTP `Range` headers (requests for small file pieces instead of the whole zip), which are needed for packs over 5 MB.

**How to fix it:**
- When using `editor.pack-url` (or Nexo's hosted CDN/S3 URL), add a CORS rule allowing `GET` from `https://menu.xali.to` over HTTPS.
- Make sure your proxy does not strip HTTP `Range` headers, or host your pack on a CORS-enabled HTTPS CDN (content delivery network) and set `editor.pack-url`.

## Extensions and Addons

### Extension Shows `failed: it uses ..., which is not there`

**Why this happens:**
The extension directly references classes from a missing third-party plugin inside its main extension class instead of isolating them inside a helper class.

**How to fix it:**
If you are a server admin, install or update the required target plugin. If you are an extension developer, move all target-plugin imports into a separate helper or bridge class loaded only inside `register(context)` (see [Extensions](Extensions#third-party-class-isolation)).

### `LinkageError` or `ClassCastException` in an Addon or Extension

**Why this happens:**
The plugin or extension shaded `net.xalitoria.menu:api`, `kotlin-stdlib`, or the target plugin into its jar, causing a class mismatch at runtime.

**How to fix it:**
Mark those dependencies `compileOnly` in Gradle (or `provided` in Maven) and rebuild a thin jar:

**File:** `build.gradle.kts`
```kotlin
dependencies {
    compileOnly("net.xalitoria.menu:api:0.15.1")
}
```

### Updated Extension Jar Did Not Load After `/xmenu reload`

**Why this happens:**
`/xmenu reload` only reloads `config.yml`, language files, and `.conf` menus — it does not rescan extension jars.

**How to fix it:**
Run the extension reload command:

```text
/xmenu extensions reload
```
