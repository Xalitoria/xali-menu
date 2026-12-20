# XaliMenu editor

**The XaliMenu editor** is a web editor for XaliMenu's `.conf` menu files, hosted at <https://menu.xali.to>. It edits the same HOCON files the plugin loads, showing every menu in three ways: a guided form (with inline help straight from the plugin's docs), a live Minecraft inventory preview, and raw HOCON text. It checks for mistakes as you type, displays custom items and font glyphs from your server's resource pack, and lets you drag title glyphs into place.

## Contents

- [How it works](#how-it-works)
- [How items and windows are drawn](#how-items-and-windows-are-drawn)
- [Using it](#using-it): [Paged menus](#paged-menus), [Other tabs and shortcuts](#other-tabs-and-shortcuts),
  [Checking for mistakes](#checking-for-mistakes), [Game registries and placeholders](#game-registries-and-placeholders),
  [Visual editors for special values](#visual-editors-for-special-values)
- [Setting it up](#setting-it-up): [Host the site](#1-host-the-site-once-for-the-organization),
  [Turn on the endpoint](#2-turn-on-the-endpoint-on-a-server-optional),
  [Share through a relay](#3-share-through-a-relay-optional),
  [Show the resource pack](#4-show-the-resource-pack-optional)
- [Development](#development)
- [See also](#see-also)
- [External resources](#external-resources)

## How it works

The editor is plain HTML, CSS, and JavaScript—no build step, no external package installs, and no database. GitHub Pages serves the static files directly. An optional encrypted relay lets servers that cannot open inbound ports still connect.

- **Forms match the plugin automatically.** `./gradlew :menu:editor:schema` generates `web/schema.json` directly from the plugin's Kotlin model classes and KDoc comments. `./gradlew :menu:editor:test` fails if `schema.json` falls behind the code, so the editor never drifts out of sync.
- **Three ways to connect:**
  1. **Encrypted relay (default):** `/xmenu edit [menu] [--auto-reload]` connects through `editor.relay.url` (default `https://menu.xali.to/relay`) and prints a short 12-character link (`https://menu.xali.to/#<code>`). Everything after `#` stays in your browser. Both ends derive a 22-character session ID and a 256-bit AES-GCM key using PBKDF2-HMAC-SHA256, so neither the web host nor the relay can read the code, key, menus, or resource pack. *(Deploying the hosted public relay is tracked in [`PLAN.md`](../PLAN.md#web-editor-and-relay); you can self-host or deploy your own via [`relay/README.md`](../relay/README.md).)*
  2. **Direct HTTP:** Turn on `editor.enabled: true` in `config.yml` to have the plugin listen on a port directly instead of using a relay.
  3. **Offline link:** With both the relay and direct HTTP off, `/xmenu edit <menu>` puts one compressed menu into `#data=...` and lets you download a `.conf` file.
- **Double-checked saves:** The editor checks your menu as you edit, and the plugin validates it again before touching disk—refusing any menu that would fail to load. The previous file is always backed up as `<name>.conf.bak`. By default, saved files wait on disk until you run `/xmenu reload [menu]`; pass `--auto-reload` to `/xmenu edit` to reload changed menus immediately on save.
- **Resource packs stay local:** The browser reads fonts and textures from your server's pack (or a local zip you pick) in memory. Nothing is uploaded or stored on a third-party server.

Unlike LuckPerms' web editor (which runs separate paste and socket servers), this editor needs no backend on the static host. Even when you use the optional relay, it only forwards encrypted bytes and never stores a menu.

## How items and windows are drawn

The editor renders menus directly from Minecraft's own resource files and your server's resource pack, with no hand-drawn icon set for standard items:

- **Items:** Built from each item's definition (`assets/<namespace>/items/<name>.json`) and model JSON—checking your resource pack first, then vanilla assets. The renderer follows `gui` display transforms, parent models, element and texture rotations, tints (dyed leather, grass, potions), `custom_model_data`, and `item-model` overrides. It draws items in software with Minecraft's two item lights and nearest-neighbor textures (rendered at 4× and downscaled for crisp edges). Compared against vanilla icons, blocks like stone, furnaces, stairs, and swords differ by at most a few pixels out of ~600, and creeper heads and shulker boxes match pixel for pixel.
- **Special built-in models:** Items the game renders in code—banners (base color plus every dye pattern), chests, shulker boxes, and player/mob heads—are built from matching textured boxes. Multi-model items like beds (`transformation`) render from their models. Shields, signs, armor trims on item icons (partially), and live compass/clock animations still show a flat tile.
- **GUI scale:** Choose scale 1 through 6 or **Fit** in the toolbar so each game pixel maps to a whole number of screen pixels. When you zoom the browser or use a high-DPI display, the preview snaps to the nearest whole pixel ratio so icons stay razor-sharp while the rest of the UI scales normally (`src/shared/scale.js`).
- **Player's inventory rows:** Shown right below the menu window so you can visually place overlay items. Clicking a slot there writes `inventory-slots` using Minecraft's numbering (0–8 for the hotbar, 9–35 for the three rows above). One item definition can target both `slot`/`slots` (top menu) and `inventory-slots` (player inventory). Any menu `slot` past the menu's size is flagged in red and reported as a problem.
- **Placing an item in multiple slots:**
  - Drag an item between slots to move it, or hold **Alt** / **Ctrl** while dragging to copy it into both slots.
  - Drag an item from the left item list onto any top or player-inventory slot.
  - Select an item and click **Place in more slots** to toggle it on or off in any slot you click.
  - The right panel shows each slot as a removable chip (slots placed by `matrix` are shown read-only so you change them in the matrix editor). Clicking an empty slot offers **+ New item here** or any existing item. (`src/placement.js` and `test/placement.test.js`.)
- **The window and text:** The preview uses Minecraft's real container texture (chest, hopper, dispenser, dropper) with empty space around it for large overlay glyphs. Titles, item counts, durability bars, tooltips, inline text previews, written book pages (wrapped to Minecraft's 114 px page width), and Bedrock form previews all render in Minecraft's bitmap font (`src/shared/textpreview.js`) with loaded pack glyphs and pixel shifts.
- **Vanilla assets and Unifont fallback:** Vanilla files are fetched on demand from a public mirror of Mojang's assets (`src/shared/assets.js`), so the first render takes a moment. Missing characters fall back to Minecraft's Unifont (`src/shared/unihex.js`), fetched from the mirror or—when connected to a server—from `GET /v1/game-file?name=font/unifont.zip`, which downloads and hash-verifies Mojang's font zip into `plugins/XaliMenu/cache/game` (only `font` zips are allowed).
- **Player heads:** `skull`, `material = "head:<player>"`, `texture:<base64>`, and bracketed `[minecraft:profile={name:"..."}]` in `nbt` render the real skin—through `/v1/skin?player=<name>` (including online players and SkinsRestorer) when connected to a server, or through `mc-heads.net` when offline.
- **One visual difference:** Enchantment glint is shown as a single static frame rather than moving.

## Using it

Run `/xmenu edit` in-game or in the console, then open the 12-character link (`https://menu.xali.to/#<code>`). Every menu in `plugins/XaliMenu/menus/` (plus plugin-registered namespaces) appears in the top switcher. Passing a menu name (`/xmenu edit <menu>`) opens that menu first while still letting you switch to any other.

Saved edits write to disk and apply after `/xmenu reload`—or pass `/xmenu edit --auto-reload` to reload each changed menu automatically on save. Run `/xmenu edit stop` to close active edit links early. Without a relay or direct HTTP endpoint, pass a menu name (`/xmenu edit <menu>`) because an offline `#data=...` link holds one menu.

The **Editor** tab keeps the menu window visible the whole time:

| Area | What it does |
|---|---|
| Top toolbar | Edit the title, inventory type, and size. Click section buttons (**Opening**, **Events**, **Matrix**, **Pages**, **Animation**, **Bedrock**, **Dialog**, **More**) to open property panels—buttons with settings show a count badge. Also holds the **View as** device switcher and GUI scale (collapses behind **Settings ▾** on small screens). |
| Left item list | Lists every item with its ID, icon, menu/inventory slots, and material. Click to edit, drag onto a slot to place, or click **+ Add** to put a new item in the first free slot. Slides out as a drawer on medium screens (`821px–1180px`) and switches via the top bar on phones (`<= 820px`). |
| Center window | Click a slot to select or add an item; drag to move (**Alt** to copy). Pan the canvas by dragging empty space (or middle-click, Space + drag, or scroll wheel), and double-click empty space or press **Center** to reset. |
| Right item panel | Shows the item icon, ID (renaming updates `matrix.map`), **Copy**, **Delete**, a **Safe / Unsafe mode** toggle, quick-add chips, and item properties. In **Safe mode** (default), **+ Add property** only suggests fields valid for this material (or the base vanilla item of a server-resolved `itemsadder:` / `nexo:` item), while keeping any existing non-applicable keys untouched under a *Preserved* notice. **Unsafe mode** exposes every schema field without ever wiping existing keys when toggled back. |
| Bottom glyph bar | Appears when a resource pack, server glyphs, or custom items (`nexo:ruby`) are loaded. Search glyphs by name or code, preview them large, and insert them into the title at any pixel offset. |

### Paged menus

Click **Pages** in the toolbar to turn on paging and pick a catalog (built-in or from another plugin), element slots, sorting, and template items:

- **Element template:** Appears in the left item list as **Element** and edits like any other item. Catalog placeholders show up above its fields as clickable `{name}` copy chips.
- **Live vs sample preview:** Offline, the window previews 1.5 pages of sample entries (`Steve`, `Steve2`, …) so you can see both full pages and fallback items underneath. Connected to a server, the window displays the live catalog items for you instead. Selecting the empty-state item previews the empty page.
- **Visual slot picking:** Click **Pick the slots in the window** to click slots on or off (updates `slots`, or `layout` cells if used).
- **Addon catalogs:** Any settings a plugin described via `registerCatalog` get dedicated form fields; extra keys stay editable as JSON.

### Other tabs and shortcuts

- **Raw tab:** Edits the menu as HOCON text with Prism.js syntax highlighting (bold keys/keywords and inline color/placeholder tags) and a floating `#RRGGBB`/`#RGB` color picker on hover or cursor focus (`Alt+Shift+C` also opens it in form text fields). Edits stay as a draft until you click **Apply to the editor** or press `Ctrl+S` (`Ctrl+S` also saves). Syntax errors report live and are never applied.
- **Pack tab:** Loads a local resource-pack `.zip` or a CORS-enabled pack URL.
- **Preferences (`⚙`):** Sets theme (`system`, `dark`, `light`), contrast (`standard`, `colorblind`, `high`), font (`mono`, `sans`), and an opt-in cookie to remember your choices.
- **Problems button:** Lists every error and warning at the top right; click any problem to jump straight to that field.
- **Reordering lists:** Drag the grip handle (`⠿`) on lore lines, actions, or conditions—or focus the grip and press `Alt+Up` / `Alt+Down`.
- **Material search box:** Type part of an item name (`iron sword`, `ruby`) to pick from vanilla, Nexo, and ItemsAdder items with icons. Custom values like `head:Steve` or placeholders are kept as typed.
- **Undo, redo, and save:** `Ctrl+Z` / `Ctrl+Y` undo and redo menu edits (inside text inputs or the Raw tab they undo text as usual). `Ctrl+S` saves to the server or downloads `.conf` when offline.

### Checking for mistakes

The problems drawer uses the exact same checks and wording as the plugin (`src/check.js` and `src/shared/suggest.js` mirror `ConfigChecker` and `Suggest`):

- Unknown keys show as warnings with a **Rename to …** quick-fix button when a close match exists.
- Invalid enums, action types, durations, and out-of-range numbers (using the same `@Within` bounds from `schema.json`) are highlighted right away.
- Shorthand forms—single values for lists, lowercase enums, or quoted numbers—are normalized automatically on load (`src/normalize.js`).
- Unknown materials (vanilla, Nexo, or ItemsAdder) show the same typo hint the plugin logs when falling back to a barrier. Heads, placeholders, and unlisted item sources are left alone.

### Game registries and placeholders

- **Searchable game lists:** Fields for enchantments, potion effects, attributes, banner dyes/patterns, potion types, armor trims, equippable slots, tropical fish, and item flags open searchable comboboxes (`src/shared/combobox.js`) while still allowing custom datapack or plugin values. When connected to a server, `GET /v1/registries` replaces offline defaults with your server's live registries (`src/registry.js`).
- **Placeholder-aware numbers and switches:** Fields like `amount`, `model`, `damage`, `max-stack-size`, `unbreakable`, `glow`, and `hide-tooltip` accept either a fixed value or a `%placeholder%` (highlighted in blue). Switches include a **%** button to toggle placeholder mode.
- **Live potion colors:** Potions, splash potions, and tipped arrows recolor live from `potion-type` and custom `potion` effects (`src/shared/potions.js`), or use the server's exact color when connected.

### Visual editors for special values

The form replaces generic inputs with dedicated visual editors (`src/editors.js`) for complex fields:

- **`banner` (and shields):** Live layered preview with clickable 16-dye palettes, a visual pattern gallery, and reorder/remove buttons.
- **`firework`:** Flight power plus burst cards with shapes, color/fade-color chips, twinkle, and trail toggles (firework stars tint to their first burst's average color).
- **`potion`:** One row per custom effect with a searchable effect picker, duration in **seconds** (converted to ticks in the file), and human-readable **level** (`III for 1:30`, stored zero-based in the file).
- **`book` pages:** Side-by-side text box and live rendered Minecraft book page with colors, character count, and page reorder controls.
- **`food`:** Visual drumstick hunger bar with nutrition, saturation, and always-edible controls.
- **`tool`:** Mining speed, durability wear, and rule cards with one-click block-tag chips (pickaxe, axe, shovel, hoe, sword).
- **`trim` (armor):** Shows the armor **as worn** on a front-facing figure (`src/shared/armor.js`), with visual galleries for every trim pattern and material. Reads equipment assets, leather dyes, trim palettes, and models from your resource pack first and vanilla assets second.
- **`fish`:** Tropical fish bucket preview with pattern picker and clickable dye buttons.
- **`matrix`:** Paint `matrix.cells` and `matrix.map` directly on a 9-column visual grid (`src/layout.js`). Pick a character from the palette and click or drag to paint (right-click erases); cells also claimed by an item's explicit `slot`/`slots` are highlighted. Changes commit when you release the mouse so the window redraws once.
- **`attributes`:** Modifier rows with human-readable effect math (`+50% of the base`, `×1.5`) and slot selector.
- **`color`:** Browser color picker paired with `#rrggbb` hex text.
- **Inline sentence editors (`src/inline.js` & `src/sentences.js`):** About 50 common actions and conditions display as editable plain-English sentences (like `Tells the player [text]` or `After [40] ticks, runs:`), with extra fields underneath so nothing is hidden. Folded list rows also show a one-line English summary of each action or condition.

## Setting it up

### 1. Host the site (once, for the organization)

1. In your GitHub repository, open **Settings → Pages** and set the source to **GitHub Actions**. `menu/.github/workflows/editor.yml` publishes `editor/web` automatically on every push to `main` that changes it.
2. Under **Custom domain**, enter `menu.xali.to` and save. `editor/web/CNAME` already contains it so deploys preserve the domain.
3. At your DNS provider for `xali.to`, add `CNAME menu <organization>.github.io.` (for Xalitoria: `xalitoria.github.io.`). Wait for GitHub's DNS check to pass, then enable **Enforce HTTPS**.

Any other static web host works the same way—just serve the contents of `editor/web`.

### 2. Turn on the endpoint on a server (optional)

In `plugins/XaliMenu/config.yml`:

```yaml
editor:
  enabled: true
  host: 127.0.0.1
  port: 8123
  public-url: "https://menu-api.example.com"
  trust-proxy: false       # set true behind a local reverse proxy (127.0.0.1 / ::1)
  trust-cloudflare: false  # set true with trust-proxy ONLY when all traffic arrives via Cloudflare
```

`host` is the address the plugin binds to (`127.0.0.1` accepts only your own machine). `public-url` is the URL the admin's browser connects to. Run `/xmenu reload` after changing it.

Because the editor page uses HTTPS, browsers require an HTTPS endpoint—except for `http://127.0.0.1` and `http://localhost`:

- **Local machine:** Leave the defaults and the link works immediately.
- **Remote server:** Put an HTTPS reverse proxy in front of port `8123` and set `public-url` to that domain. Do not open port `8123` publicly in your firewall.

  With Caddy:

  ```caddyfile
  menu-api.example.com {
      reverse_proxy 127.0.0.1:8123
  }
  ```

  With nginx (inside an HTTPS `server` block):

  ```nginx
  location / {
      proxy_pass http://127.0.0.1:8123;
      proxy_set_header Host $host;
  }
  ```

  When using a local reverse proxy on loopback (`127.0.0.1` / `::1`), enable `editor.trust-proxy: true` so the plugin reads the browser's real IP from `X-Forwarded-For` for IP verification. Enable `editor.trust-cloudflare: true` alongside `trust-proxy: true` **only** if all traffic comes exclusively through Cloudflare (so `CF-Connecting-IP` is checked first).

Only requests from `editor.site`, `localhost`, or `127.0.0.1` are accepted. Every request requires a valid token from `/xmenu edit` (run by someone with `xalimenu.admin`), and tokens expire after `editor.session-minutes` (default 60). Treat edit links like passwords—never paste them into public channels.

- **Sharing and transferring menus:**
  - **Share link** copies a `#data=...&name=...` URL carrying the current menu in the URL fragment (never sent to the static host). Another admin can open that link and connect their own server via **File ▾ → Save to another server…**, or paste the `#data=...` link into **Load link** while already connected to inspect it with their server's pack before saving.
  - **+ New** (when connected) creates a new menu saved directly into `plugins/XaliMenu/menus/`.
  - `/xmenu share [readonly] [menu]` works through `editor.relay.url` or the direct HTTP endpoint; all saves wait in `/xmenu edits` for admin approval.

### 3. Share through a relay (optional)

`/xmenu edit` and `/xmenu share` use `editor.relay.url` (default `https://menu.xali.to/relay`) so your Minecraft server never needs an open inbound port. *(Deploying the public Cloudflare Worker is tracked in [`PLAN.md`](../PLAN.md#web-editor-and-relay); see [`relay/README.md`](../relay/README.md) to deploy `worker.js` or self-host `relay.js` with Node.js.)* `relay.js` accepts both `/s/...` and `/relay/s/...` paths plus `GET /relay/health`:

```yaml
editor:
  relay:
    url: https://menu.xali.to/relay
    token: ""   # only needed if your relay sets XM_RELAY_TOKEN
```

How sessions stay safe:

- **End-to-end encryption:** Short links use `https://menu.xali.to/#<code>` (12 URL-safe base64 characters = 72 bits; custom relays append `&relay=...`). The fragment never leaves the browser. Both ends derive a 22-character opaque session ID and 256-bit AES-GCM key via PBKDF2-HMAC-SHA256 (100,000 iterations). The relay sees only encrypted bytes, writes nothing to disk, and drops sessions when the plugin stops polling or `editor.session-minutes` expires.
- **Request hardening:** The plugin rejects unencrypted requests, requests older than 2 minutes, oversized bodies, or replayed request IDs. The editor page enforces a strict Content-Security-Policy and strips secret session codes/tokens from the browser URL bar after connecting.
- **Upfront and on-save IP verification (`editor.verify-ip`, default `admin`):**
  - The server resolves the browser's IP from relay metadata (`CF-Connecting-IP` on an `https://` or loopback relay when `editor.relay.trust-ip: true`) or from the socket / `editor.trust-proxy` (+ optional `editor.trust-cloudflare`) on direct HTTP.
  - It checks the IP both when the editor loads (showing an immediate warning banner if saves will be held) and again on save.
  - If the player who created the link loses `xalimenu.admin`, saves are refused (`403`).
  - In **`admin`** mode, saves write directly only when the browser IP matches the link creator or any currently online `xalimenu.admin` player **and** is not shared with any online non-admin player. Unrecognized IPs, shared IPs (where a non-admin shares the same IP), or relays with `editor.relay.trust-ip: false` are automatically held in `/xmenu edits`.
  - In **`owner`** mode, the browser IP must uniquely match the creator (console sessions and IPs shared with any other online player are held).
  - Set `off` to disable IP checks.
- **Live presence and pack reloads:** Open tabs share Google Docs-style collaborator badges and colored slot/item highlights (distinguishing in-game players matched by IP from anonymous browsers). When Nexo or ItemsAdder reloads its pack, open editor tabs refresh glyphs and custom items automatically without losing unsaved edits.
- **Server-down safety and cross-server push:** If your Minecraft server crashes or restarts while you are editing, unsaved changes stay safe in memory and `localStorage` drafts. The disconnect banner offers **Reconnect / Save to another server**, `.conf` download, or `#data=` link copy. In-game, `/xmenu push <menu> <link-or-code>` sends a menu directly to another server.
- **Admin links (`/xmenu edit [menu] [--auto-reload]`):** Read all menus, Nexo/Oraxen/ItemsAdder packs, glyphs, custom items, live registries, and `config.yml`. Saves validate and write atomically to `plugins/XaliMenu/menus/` (or the owning plugin's folder) without applying until `/xmenu reload` unless `--auto-reload` was passed. `/xmenu edit stop` closes active edit links.
- **Shared links (`/xmenu share [readonly|stop] [menu]`):** Let collaborators read menus and packs (live admin catalog previews `/v1/elements` are disabled). Every save waits in `/xmenu edits` with client IP and privileged-action warnings—flagging `console`, `permission`, `group`, `meta`, `gamemode`, `player`, and command/placeholder `chat` (plus `json` click commands, dialog `RUN_COMMAND`, and addon actions)—until an admin runs `/xmenu edits inspect <id>` and `apply <id>` or `drop <id>`. `/xmenu share readonly [menu]` refuses saves (`403`) and hides the save button.

### 4. Show the resource pack (optional)

Set `editor.pack` to a local `.zip` path, or leave it empty to auto-detect in this order:

1. Nexo: `plugins/Nexo/pack/pack.zip`
2. Oraxen: `plugins/Oraxen/pack/pack.zip`
3. ItemsAdder: `plugins/ItemsAdder/output/generated.zip`, `plugins/ItemsAdder/output/pack.zip`, or `plugins/ItemsAdder/data/resource_pack/generated.zip`

You can also load any pack zip (or CORS-enabled URL) manually in the **Pack** tab.

When Nexo, Oraxen, or ItemsAdder is installed, the editor lists their glyphs (`<glyph:name>`, `:name:`, `:namespace:id:`, `:offset_N:`, `%img_offset_N%`) and custom items (`nexo:<id>`, `itemsadder:<ns>:<id>`, `ia:<ns>:<id>`), pulling their icons directly from the pack. Shifted glyphs write out using the pack's own space characters and `<font:...>` tags where needed.

**How large packs are downloaded (first option that works):**

1. **Direct from your pack host:** Set `editor.pack-url`, or leave it empty so the plugin asks Nexo or ItemsAdder for the URL sent to players (such as S3, Lobfile, Polymath, or self-hosted). The browser downloads directly from that host so the pack never passes through your game server or relay. The host must use HTTPS and allow CORS `GET` requests from `https://menu.xali.to`, and its file size must match the local pack; otherwise the editor falls back to option 2.
2. **Range requests from your server:** `GET /v1/pack` with an HTTP `Range` header streams at most 4 MB per chunk. Over a relay, the editor always uses range requests—reading the zip directory at the end of the file first, then fetching 1 MB chunks only for the fonts and textures you view, so a 100 MB pack only transfers a few megabytes. (Non-range requests send the whole file and are refused by relays if over 5 MB.)

## Development

### Requirements

Node.js 20 or newer for web tests, and the workspace Gradle build for schema generation. The web page has no build step and no external npm dependencies (`web/src/shared/vendor` holds bundled libraries).

### Building and testing

```console
user $ python3 -m http.server -d menu/editor/web 8765          # serve locally at http://127.0.0.1:8765
user $ node --test menu/editor/web/test/                       # run web editor tests
user $ ./gradlew :menu:editor:schema :menu:editor:test         # update schema.json and check it is current
```

> [!TIP]
> Browsers cache ES modules and CSS aggressively. If a change does not show up, serve with `Cache-Control: no-store` or switch to a new port.

Run `:menu:editor:schema` whenever you change the menu model, built-in types, or KDoc comments. To test the endpoint against a live server, see [`menu/live/README.md`](../live/README.md) (`XM_EDITOR=1`).

### Source layout

| Path | What it holds |
|---|---|
| `menu/editor/kotlin/com/xalitoria/menu/editor` | `DumpSchema.kt` (entry point for the `schema` task), `SchemaBuilder.kt` (walks model serializers), `SchemaModel.kt` (`schema.json` model), and `SourceDocs.kt` (extracts KDoc help text). |
| `menu/editor/test/SchemaTest.kt` | Fails if `web/schema.json` is older than the Kotlin code. |
| `web/schema.json` | Generated by the `schema` task (includes plugin version). Do not edit by hand. |
| `tools/reference.mjs`, `web/src/reference.js` | Generate [`../REFERENCE.md`](../REFERENCE.md) from `schema.json` (`node tools/reference.mjs`). `reference.test.js` fails if it is stale. |
| `web/src` | The web editor source files (each file starts with a summary comment). |
| `web/src/shared` | Shared engine synced from `editor-core` via `scripts/xali sync --editor-core` (never edit directly here). |
| `web/test` | Node.js test suite (`node --test`). |
| `tools/named-colors.py` | Updates `editor-core/web/src/colors.js` (run `scripts/xali sync --editor-core` afterward). |

Inside `web/src/`:

| File(s) | Responsibility |
|---|---|
| `app.js`, `header.js`, `connection.js`, `documents.js`, `drafts.js`, `saveQueue.js`, `presence.js`, `relay.js` | Page coordinator, app shell/banners, server staging, open/create/share/transfer flows, `localStorage` draft recovery, ordered save queue, collaborator presence, and encrypted relay client. |
| `store.js`, `form.js`, `editors.js`, `inline.js`, `sentences.js`, `layout.js`, `check.js`, `normalize.js` | Menu state and undo/redo, schema-driven forms, custom visual editors, plain-English action/condition rows, visual matrix painter, validation, and shorthand normalization. |
| `hocon.js`, `hoconWriter.js`, `reference.js`, `catalogSync.js`, `registry.js` | HOCON parser/writer, reference generator, live server registries, and live paged catalog previews. |
| `editorTab.js`, `rawTab.js`, `pagesPanel.js`, `glyphbar.js`, `bedrock.js`, `bedrockPreview.js`, `dialog.js`, `dialogPreview.js` | Main editor tabs, paged-menu panel, glyph bar, Bedrock form editor/preview, and Java 1.21.6+ Dialog editor/preview. |
| `shared/` | Shared rendering, resource-pack, placeholder, syntax-highlighting, and relay engine synced from [`editor-core`](../../editor-core/README.md) (do not edit directly here). |

**Adding a field to the form:**

1. Add the property to the model in `menu/api` (or an action/condition in `menu/paper`) with a KDoc comment for help text.
2. Run `./gradlew :menu:editor:schema` and commit the updated `web/schema.json`.
3. If the field needs a custom widget, add it in `form.js` / `editors.js` with tests in `web/test`.

**Changing the plugin's endpoint:**

The server side lives in `menu/paper/.../editor`. Test it live with `menu/live/bot/editor.js` (`XM_EDITOR=1`)—see [Live tests](../live/README.md).

## See also

- [XaliMenu](../README.md#web-editor) — plugin commands (`/xmenu edit`, `/xmenu share`) and `editor.*` settings
- [Relay](../relay/README.md) — encrypted mailbox server for servers without open inbound ports
- [XaliMenu plan](../PLAN.md) — hosted relay deployment status and roadmap
- [Live tests](../live/README.md) — testing the endpoint with a bot

## External resources

- [GitHub Pages](https://docs.github.com/pages) — static hosting for the editor site

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`../LICENSE`](../LICENSE). Bundled third-party files in `web/src/shared/vendor/` keep their own licenses—see [`web/src/shared/vendor/README.md`](web/src/shared/vendor/README.md).
