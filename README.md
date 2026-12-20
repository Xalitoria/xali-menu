# XaliMenu

**XaliMenu** is a custom inventory menu plugin for Folia and Paper servers. You define menus in **HOCON** (a clean config format like JSON with comments) modeled after AbstractMenus: triggers open menus, and items have visibility checks (`gates`) and click actions. Text supports the same color syntax as [XaliChat](../chat/README.md) (`&` legacy codes, hex, gradients, and MiniMessage). Other plugins can add custom actions, conditions, and item sources through the [addon API](#addons), or anyone can hook into third-party plugins with a standalone [extension](#extensions) jar—just like PlaceholderAPI expansions.

**AI assistance:** We use AI to help write code, tests, and docs. A human carefully reviews and tests everything before release.

> [!WARNING]
> **0.x.x versions can break things:** This project is still on a `0.x.x` version and in active development. Configs, commands, APIs, and saved data can change or break between updates, so always back up your server and check the release notes or recent commits before updating.

## Contents

- [Installation](#installation): [Requirements](#requirements), [Modules](#modules),
  [Building and installing](#building-and-installing), [Removal](#removal)
- [Your first menu](#your-first-menu)
- [Configuration](#configuration): [Files](#files), [Menu files](#menu-files), [Namespaces](#namespaces),
  [How a menu behaves](#how-a-menu-behaves), [Item properties](#item-properties), [Actions](#actions),
  [Conditions](#conditions), [Paged menus](#paged-menus), [Animations](#animations),
  [Bedrock and multi-device support](#bedrock-and-multi-device-support),
  [Java 1.21.6+ Dialog menus](#java-1216-dialog-menus),
  [Opening a menu by what a player does](#opening-a-menu-by-what-a-player-does), [Variables](#variables)
- [Usage](#usage): [Commands](#commands), [Importing from DeluxeMenus](#importing-from-deluxemenus)
- [Web editor](#web-editor)
- [Extending](#extending): [Addons](#addons), [Extensions](#extensions)
- [Troubleshooting](#troubleshooting)
- [Development](#development)
- [See also](#see-also)
- [External resources](#external-resources)
- [License](#license)

## Installation

### Requirements

| Plugin | Needed | Purpose |
|---|---|---|
| PlaceholderAPI | Yes | Placeholders in menu text and conditions, plus XaliMenu's `%xmenu_...%` placeholders. |
| VaultUnlocked (or Vault) | No | Money actions and conditions (including multiple currencies) and permission actions. |
| LuckPerms | No | The `meta` action for reading, setting, or removing LuckPerms user metadata. |
| ItemsAdder | No | `itemsadder:<ns>:<id>` (and `ia:<ns>:<id>`) items, font glyphs and pixel shifts (`:ns:id:`, `:offset_N:`, `%img_offset_N%`, `%img_ns:id%`, `<glyph:ns:id>`, `<shift:N>`), auto-refresh on `ItemsAdderLoadDataEvent`, and web editor pack/glyph discovery. **Paper only**—see [Troubleshooting](#troubleshooting). |
| Nexo | No | `nexo:<id>` items, `<glyph:id>` and `<shift:n>` tags, and web editor pack/glyph discovery. |
| SkinsRestorer | No | Player skins for `head:<player>` plus the `skin` and `skin-reset` actions. |
| HeadDatabase | No | `hdb:<id>` items and `head:hdb:<id>` / `skull = "hdb:<id>"` textures. |
| FancyNpcs | No | The `npc` activator (Citizens is not supported). |
| WorldGuard | No | `region-enter` and `region-leave` activators and the `region` condition. |
| PacketEvents or ProtocolLib | No | Drawing menu buttons inside the player's own inventory (`inventory-slots`). PacketEvents is preferred if both are installed. |
| ViaVersion | No | Detects each player's Minecraft version so pre-1.21.6 Java clients get an anvil instead of a dialog for `input`, and sends next-tick inventory resyncs for 1.13–1.21.4 clients via ViaBackwards (pair with ViaBackwards PR #1243, merged 2026-04-10, for 1.13–1.16.5 clients). |
| Floodgate or Geyser-Spigot | No | Detects Bedrock Edition players (OS, device type, input mode, Classic/Pocket UI) and opens native Cumulus forms (`SimpleForm`, `ModalForm`, `CustomForm`, action pickers, and text `input` forms). Floodgate is preferred if both are installed. |

### Modules

| Module | Description |
|---|---|
| `menu/api` | `net.xalitoria.menu`: public API for other plugins (`Menu`, `Action`, `Condition`, `MenuContext`, `ItemSource`, `Variables`, `XaliMenuApi`). Shaded into the plugin jar. |
| `menu/paper` | `mc.xalitoria.menu.paper`: the Folia/Paper plugin and its built-in actions, conditions, and catalogs. |
| [`menu/editor`](editor/README.md) | `com.xalitoria.menu.editor`: the static [web editor](#web-editor) (`web/`) and the task that builds `schema.json` from Kotlin classes. Not bundled in the plugin jar. |
| [`menu/relay`](relay/README.md) | Lightweight encrypted mailbox server for `/xmenu edit` and `/xmenu share`. Not a Gradle module. |
| [`menu/live`](live/README.md) | Automated bot tests that run on a real Folia server. Not a Gradle module. |

### Building and installing

```console
user $ ./gradlew :menu:paper:shadowJar
```

Copy `build/libs/menu/xali-menu-<version>-paper.jar` into your server's `plugins/` folder.

For local testing, `./gradlew :menu:paper:runServer` downloads the pinned Folia build, PlaceholderAPI, and VaultUnlocked into the shared dev server (`run/folia`—see the [root README](../README.md#dev-servers)), installs XaliMenu, and starts it on JetBrains Runtime with a debugger on port `5005`. Plugins that require an account to download (ItemsAdder, HeadDatabase, Nexo, SkinsRestorer) must be copied into `run/folia/plugins` manually.

The `paper { }` descriptor lives in `menu/build.gradle.kts`. The API is shaded into the plugin jar (excluded from `minimize`) so addons can access it through `join-classpath`.

### Removal

1. Delete the XaliMenu jar from `plugins/`.
2. `plugins/XaliMenu/` (your menu files and local SQLite variable database `plugins/XaliMenu/xalimenu.db`) stays on disk until you delete it. If you used `database.type: mariadb` or `mysql`, the `<prefix>variable` and `<prefix>revision` tables also remain in your database.
3. Plugins that register their own menu folders through `registerMenuFolder` (such as XaliCrates, XaliFriends, and XaliRedeem) keep their menus in their own plugin folders and unregister them automatically when removed. Only custom `.conf` files you placed directly in `plugins/XaliMenu/menus/` that reference a removed plugin's actions or catalogs will show errors until you edit or remove them.

## Your first menu

New to XaliMenu? Create a working menu in under a minute:

1. Create `plugins/XaliMenu/menus/welcome.conf`:

   ```hocon
   title = "&8Welcome!"
   size = 27
   commands = ["welcome"]
   items {
       spawn {
           material = "compass"
           slot = 13
           name = "&aGo to Spawn"
           lore = ["&7Click to teleport back to spawn."]
           click.any.actions = [
               { type = "player", command = "spawn" }
               { type = "close" }
           ]
       }
   }
   ```

2. Run `/xmenu reload` in-game or in the console. *(Adding a brand-new one-word command like `/welcome` registers on restart; you can always test right away with `/xmenu open welcome`.)*
3. Run `/xmenu edit welcome` whenever you want to tweak it visually in your browser!

## Configuration

### Files

| File | What it stores |
|---|---|
| `plugins/XaliMenu/config.yml` | Global settings: `debug`, `language`, `click-cooldown`, `database`, `variables`, `editor`, and `bedrock`. |
| `plugins/XaliMenu/language/<language>.yml` | All plugin messages, written with defaults on first startup. |
| `plugins/XaliMenu/menus/<name>.conf` | One menu per file (`example.conf` and `example-pages.conf` are written on first startup). Subfolders become [namespaces](#namespaces): `menus/shop/food.conf` is `shop:food`. |
| `plugins/XaliMenu/extensions/<name>.jar` | Standalone [extension](#extensions) jars, loaded at startup and by `/xmenu extensions reload`. |

YAML files that XaliMenu creates (`config.yml` and language files) are written once when missing and **never overwritten**, so your comments and formatting stay safe. New settings added in later updates use their defaults until you add them; to generate a fresh file with every key, rename your old file and run `/xmenu reload`.

`/xmenu reload` reloads config, language, and menus. Messages and menu text support `&` color codes, `&#RRGGBB`, CMI gradients (`{#a0a>}text{#fff<}`), and MiniMessage.

Language messages use named placeholders like `No menu named '{menu}'.` The comment above each entry lists its placeholders, and translations can reorder, repeat, or omit them. `{count|number}` formats numbers for the locale and `{count|plural:menu,menus}` chooses singular/plural forms—see "Filling a message" in the [util README](../util/README.md). Player-typed text is sanitized so it cannot inject colors or click commands.

> [!IMPORTANT]
> Up to 0.11, messages used numbered placeholders (`{0}`, `{1}`). Those now show literally. Update your language file, or rename it and reload to generate a fresh copy.

### Menu files

Menu files follow the schema in `net.xalitoria.menu.model` with kebab-case keys (`max-stack-size`, `shift-left`, `on-open`). This is XaliMenu's own format and is **not** compatible with AbstractMenus files. [`REFERENCE.md`](REFERENCE.md) is generated straight from the schema and lists every key, action, condition, activator, and catalog with its type, default, and limits.

**Clear error messages:** Every menu file is checked against the schema on load, reporting exact paths and line numbers:

```text
Menu 'shop' could not be read: 2 problems:
  - items.sword.click.left.actions[0].type (line 12): 'mesage' is not an action (did you mean 'message'?)
  - items.gem.material (line 20): is required
Menu 'shop': items.apple.slott (line 8): is not a key of an item, so it is ignored (did you mean 'slot'?)
```

- **Unknown keys** (such as typos or underscores like `max_stack_size`) log a warning with a suggestion, and the menu still loads.
- **Errors** (missing required keys, wrong value types, unknown enum/action/condition/catalog/activator names) block the menu from loading and list every problem at once.
- **Out-of-range numbers** (`amount = 0`, `size = 100`, `inventory-slots` past `35`, `chance` over `100`) warn on load, while impossible action/condition values (like `potion` with `amplifier = 300` or `take-item` of `0`) refuse the file. Limits come from `@Within` annotations shared with the web editor.
- **Helpful shortcuts:** You can write a single value where a list is expected (`slots = 5`, `actions = { type = close }`, `lore = "a line"`), quote a number or boolean (`slot = "3"`), or write enums in any letter case (`rarity = epic`). Enum values are written in `UPPER_CASE` by convention, but any case is accepted. HOCON objects do not preserve key order.
- **Addon types:** Settings inside another plugin's action or condition are validated by that plugin.
- `/xmenu validate` and `/xmenu reload` report the exact same messages.

**File** `plugins/XaliMenu/menus/jobs.conf`

```hocon
title = "&8Jobs"
size = 27
commands = ["jobs", "jobs browse"]
items {
    miner {
        material = "diamond_pickaxe"      # or head:<player>, texture:<base64>, hdb:<id>, itemsadder:<id>, nexo:<id>
        slot = 10
        name = "&aMiner"
        view = { require = [{ condition = { type = "permission", node = "jobs.use" } }] }
        click.left = { actions = [{ type = "player", command = "jobs join miner" }, { type = "close" }] }
    }
}
```

**Matrix layouts:** Instead of numbering every slot by hand, draw the whole menu as a visual grid. `matrix.cells` takes rows of up to 9 characters, and `matrix.map` links each character to an item name in `items`. Each item appears wherever its character is placed (in addition to its own `slot`/`slots`). Unmapped characters stay empty, short rows pad with blanks, and special HOCON characters like `"#"` should be quoted.

```hocon
size = 27
matrix {
    cells = ["#########", "#  o   x#", "####c####"]
    map { "#" = border, o = ok, x = extra, c = close }
}
items {
    border { material = "gray_stained_glass_pane", name = " " }
    ok { material = "lime_wool", name = "Ok" }
    extra { material = "stone", name = "Extra" }
    close { material = "barrier", name = "Close", click.any.actions = [{ type = "close" }] }
}
```

**Drawing in the player's own inventory:** Add `inventory-slots` to any item to display it in the player's inventory rows below the menu—using Minecraft's slot numbers (`0`–`8` for the hotbar, `9`–`35` for the three rows above; armor and off-hand are not shown). The same item definition supports `view`, `priority`, `update`, and clicks in both the top menu and player inventory. An item with only `inventory-slots` renders only in the player's rows.

```hocon
size = 9
items {
    close { material = "barrier", slot = 4, click.any.actions = [{ type = "close" }] }
    filler { material = "gray_stained_glass_pane", name = " ", slots = [0, 1, 7, 8], inventory-slots = [0, 1, 2, 3, 4, 5, 6, 7] }
    back { material = "arrow", inventory-slots = [8], name = "Back", click.any.actions = [{ type = "open", menu = "main" }] }
    coins { material = "gold_ingot", inventory-slots = [9], name = "Coins: %xmenu_var_coins:0%", update = true }
}
```

- Requires PacketEvents (preferred) or ProtocolLib. Without either, the menu still opens normally without drawing in the player's rows (logged once).
- Overlay items exist **only in network packets**—the player's real inventory is never modified, so real items can never be lost, stolen, or duplicated, even if the server saves or crashes while the menu is open.
- Every click inside the window is canceled. Animation frames and paged items render only in the top menu.

**Deposit slots (`accept`):** Add an `accept` block to an item so players can hand in items by clicking the slot with an item on their cursor or shift-clicking from their inventory. Use `material = "air"` for a blank drop-in slot. Deposit slots cannot be combined with `inventory-slots` overlays (logged when the menu loads).

```hocon
items {
    deposit {
        material = "air", slot = 13
        accept {
            material = "diamond", amount = 2
            then = [{ type = "take-item", material = "gold_ingot", amount = 5 }, { type = "message", text = "Deposited {amount} {item}" }]
            reject = [{ type = "message", text = "&cOnly diamonds" }]
        }
    }
}
```

How `accept` stays dupe-safe:

- **Matching:** `material`, `name`, and `model` filter which items fit (omitting all accepts anything), and `amount` sets how many items are taken from the stack.
- **Taken first, using server state:** XaliMenu reads the real stack from the server (never the client's claim) and removes it **before** running `then`. `{item}` and `{amount}` are available inside `then`; `reject` runs if the item does not fit.
- **Refusals vs errors:** Put actions that can refuse (`take-item`, `give-item` with `overflow = "ABORT"`, checks) **before** actions that hand out rewards.
  - If an action aborts *before* any reward is given, the deposited item is refunded (back to its slot, inventory, or ground).
  - If an action throws an error—or aborts *after* a reward was already granted—`then` stops and the item stays taken (logged in console) so nothing can be duplicated.
- **Timing and clicks:** `delay` actions are not waited for, and an `open` action in `then` waits until the deposit settles so the cursor is not returned early. While a menu has a deposit slot, players can move items inside their own inventory, while all other clicks remain canceled. Shift-clicking routes the stack to the first matching deposit slot in slot order.

### Namespaces

Menus placed directly in `plugins/XaliMenu/menus/` are named after their file (`shop.conf` → `shop`). Subfolders create **namespaces**: `menus/shop/food.conf` becomes `shop:food`, and `menus/shop/deeper/more.conf` becomes `shop/deeper:more`. Hidden files/folders starting with `.` and non-`.conf` files are ignored.

Plugins that register their own menu folder (see [Addons](#addons)) receive a lowercase namespace matching the plugin name—for example, `plugins/XaliCrates/menus/history.conf` becomes `xalicrates:history`. Use full IDs anywhere a menu is referenced (`open` actions, `/xmenu open`, Bedrock redirects, and the API).

- **Bare names:** A name without a namespace works if only one menu has it (`history` opens `xalicrates:history` if no other menu is named `history`). A menu in the root folder always wins its bare name; if two namespaces share a bare name, you must include the namespace.
- **Namespace collisions:** If two sources claim the same namespace (such as a folder named after a plugin, or two plugins), both switch to paths relative to `plugins/` (`XaliMenu/menus/xalicrates:mine` and `XaliCrates/menus:history`) and log a warning. Addons should call `api.menuId(...)` rather than hardcoding IDs.
- **Duplicate IDs:** If two files produce the same ID, the first wins and the skipped file is logged.
- **Tab completion and commands:** Tab completion suggests full IDs (typing `xalicrates` suggests all menus in that namespace). Menu `commands` work in namespaces too; commands in namespaces registered after startup are handled when typed.
- **Web editor and push:** The editor groups menus by namespace, edits both folder menus and plugin-owned menus in place (saving back to the owning folder), and creates new menus in the root. `/xmenu push` sends menus into the target server's root folder.

### How a menu behaves

1. Opening checks the menu's `open` gate, then renders every slot.
2. When several items claim the same slot, the item with the lowest `priority` (ties broken alphabetically by ID) whose `view` gate passes is shown.
3. `refresh` redraws only items marked `update = true`. Menus that reference a variable placeholder (`%xmenu_var_...%`) also redraw automatically about 0.1 s after that variable changes—no `refresh` timer needed.
4. Clicking an item runs the handler for that click type (or `any`) if its `require` gate passes. Players cannot move items into or out of a menu.

**Every click checks the button again right before running.** XaliMenu re-evaluates the slot's `view` gates when clicked; if the slot would no longer show that item (for instance, a variable changed or a permission was revoked), the menu simply redraws and nothing runs. Gates using `chance` are not re-rolled. If a menu was reloaded with changes—or deleted—while open, the next click closes the window instead of running old actions.

> [!NOTE]
> The menu's `open` gate is **not** rechecked on clicks (many menus set an opening cooldown on purpose). Because modified clients can keep windows open indefinitely, put a `require` gate on any sensitive button.

**Preventing double claims (atomic actions):** Everything runs on the player's **Folia region thread** (the thread owning that player's area of the world), while console commands dispatch to the global thread. For one-time rewards or shared stock across regions, claim first and reward second in one all-or-nothing (atomic) step:

- One-time claim: `[{ type = "variable", name = "claimed", scope = "PLAYER", value = "1", replace = false }, { type = "give-item", ... }]`—or use a `cooldown` action (defaults to `replace = false` and aborts atomically if already active).
- Shared stock/points: pass `min = "0"` (or `max`) on `variable` `DEC`/`INC` so checking and updating happen atomically across Folia regions. *(Cross-server `network` variables are still decided locally first and synced on poll.)*

**Item sources:** Use vanilla material keys, `head:<player>` (online player skin, or SkinsRestorer/Mojang looked up off-thread), `texture:<base64>`, `hdb:<id>`, `itemsadder:<id>`, or `nexo:<id>`. Unresolved IDs show as a barrier (external item sources are not checked during initial load because those plugins may finish loading later). Money uses VaultUnlocked (`currency` selects one when multiple exist); permissions use Vault's `Permission` provider.

### Item properties

Every item (and every `give-item` action) accepts core fields (`material`, `slot`, `slots`, `priority`, `amount`, `name`, `lore`, `enchants`, `hide`, `unbreakable`, `model` [custom model data], `color` [leather/potions], `banner`, `base-color` [shields], `potion`, `nbt`, `update`, `view`, `click`) plus all properties in the table below. Properties that do not apply to the material (like `trim` on a stick) are ignored cleanly. Bad values report on load, and items that fail to build display as a barrier and log once.

**Dynamic numbers and switches:** `amount`, `model`, `damage`, `max-stack-size` (numbers) and `unbreakable`, `glow`, `hide-tooltip` (booleans) accept either a fixed value (`amount = 3`) or text with placeholders evaluated on every draw (`amount = "%player_level%"`, `glow = "%player_is_op%"`). Booleans accept `true`/`false`, `yes`/`no`, `on`/`off`, or `1`/`0`; invalid results fall back to defaults. There is no separate `dynamic-amount` key—just use `amount` (the DeluxeMenus importer converts `dynamic_amount` automatically).

Items built from an external item source (`<prefix>:<id>`) preserve the source's stack size (such as 32 diamonds in an auction) unless you explicitly set an `amount` other than `1`.

| Key | What it does |
|---|---|
| `skull` | Player name, `textures.minecraft.net` URL, or base64 texture for a `player_head` (alternative to `head:` / `texture:` in `material`). Supports placeholders. |
| `item-name` | Base item name (non-italic); `name` overrides it. |
| `damage` | Durability damage already used. |
| `rarity` | `COMMON`, `UNCOMMON`, `RARE`, or `EPIC` (sets item name color). |
| `glow` | `true` adds an enchantment glint; `false` removes glint from enchanted items. |
| `max-stack-size` | Maximum stack size, `1` to `99`. |
| `hide-tooltip` | Hides the entire hover tooltip. |
| `item-model` | Resource-pack item model key (for example, `mypack:crown`). |
| `food` | `nutrition`, `saturation`, and `always-edible`—makes any item edible. |
| `stored-enchants` | Enchantments stored inside an enchanted book. |
| `potion-type` | Base potion type for potions or tipped arrows (for example, `strong_healing`). |
| `trim` | Armor trim `pattern` and `material` (for example, `coast` and `gold`). |
| `book` | `pages`, `title`, and `author` of a written book. |
| `firework` | `power` (rockets) plus `effects` (`type`, `colors`, `fade`, `flicker`, `trail`). Firework stars use the first effect. |
| `tool` | Mining behavior: `mining-speed`, `damage-per-block`, `can-destroy-in-creative`, and `rules` (`blocks` as keys or `#tags`, `speed`, `drops`). |
| `fish` | Tropical fish bucket `pattern`, `body-color`, and `pattern-color`. |
| `attributes` | List of attribute modifiers: `attribute` (`attack_damage`), `amount`, `operation` (`ADD`, `MULTIPLY_BASE`, `MULTIPLY_TOTAL`), and `slot` (`any`, `mainhand`, `offhand`, `hand`, `head`, `chest`, `legs`, `feet`, `armor`, `body`). Replaces the material's defaults. |
| `tooltip-style` | Resource-pack tooltip background key. |
| `equippable` | Makes any item wearable: `slot` (`HEAD`, `CHEST`, …), `model`, `camera-overlay`, `swappable`, `dispensable`, `damage-on-hurt`. |

Shulker box colors are part of the material name (`blue_shulker_box`). The DeluxeMenus importer maps `damage`, `rarity`, `hide_tooltip`, `enchantment_glint_override`, and armor trims automatically.

### Actions

An action looks like `{ type = "...", ... }`. Text fields accept color codes, PlaceholderAPI (`%...%`), built-in `util` player placeholders (`{player_name}`, `{player_level}`, `{player_world}`, `{player_health_rounded}`, and more), and `{name}` for menu arguments, page numbers, and paged catalog values.

Actions run in order. If an action refuses because a requirement isn't met (`take-item`, `money`, `stop`), the rest of the list stops. If an action that takes or records something (`money`, `experience`, `level`, `permission`, `group`, `variable`, `cooldown`, `take-item`, `clear-items`) throws an error, the rest of the list also stops so rewards are never handed out for free. Other unexpected errors are logged and skipped.

| Type | What it does | Settings |
|---|---|---|
| `player`, `console`, `chat` | Run a command as the player or console, or send a chat message | `command`, `text` |
| `message`, `broadcast`, `actionbar`, `json` | Send formatted text or raw JSON | `text`; `json` takes `json`, `broadcast` |
| `title` | Show a title and subtitle | `title`, `subtitle`, `fade-in`, `stay`, `fade-out` (ticks) |
| `boss-bar` | Show a temporary boss bar | `text`, `color`, `style`, `progress` (`0`–`1`), `duration` |
| `book` | Open a written book screen | `pages` (list), `title`, `author` |
| `sound`, `particle` | Play a sound or spawn particles | `sound`, `volume`, `pitch`, `scope`; `particle`, `count`, `spread`, `speed`, `dx`, `dy`, `dz`, `everyone` |
| `open`, `close`, `refresh`, `page` | Navigate menus and pages | `menu`, `args`; `by` or `to` |
| `give-item` | Give an item (uses standard item properties) | `item`, `overflow` (`DROP` at feet, or `ABORT` to give nothing) |
| `take-item` | Remove matching items (storage, armor, off-hand), or abort if short | `material`, `amount`, `name`, `model` |
| `clear-items` | Remove all matching items (storage, armor, off-hand, cursor); empty clears all | `material`, `name`, `model` |
| `potion` | Apply or remove a potion effect (`effect = all` clears all) | `effect`, `duration`, `amplifier`, `particles`, `remove` |
| `skin` | Apply a player or URL skin and persist it (SkinsRestorer) | `skin` (name or URL; supports `{arg}`), `slim` |
| `skin-reset` | Reset a player's skin (SkinsRestorer) | — |
| `teleport` | Teleport the player (`~` and `~5` work for relative coordinates) | `x`, `y`, `z`, `yaw`, `pitch`, `world` |
| `gamemode` | Change game mode | `mode` |
| `health`, `food` | Set, `ADD`, or `TAKE` health or food (clamped in range) | `amount`, `change` (`SET`, `ADD`, `TAKE`); `food` also `saturation` |
| `experience`, `level` | Give or take XP points/levels (`take` aborts if too low) | `amount`, `take` |
| `money`, `permission`, `group` | Pay/charge money or grant/revoke permissions and groups (Vault) | `amount`, `take`, `currency`; `node`, `take`; `name`, `take` |
| `meta` | Set or remove a LuckPerms meta key (requires LuckPerms) | `key`, `value` (omit `value` to remove) |
| `input` | Close the menu, ask the player for text, and run `then` with `{input}` | `prompt`, `then`, `mode` (`AUTO`, `DIALOG`, `ANVIL`, `CHAT`, `FORM`), `title`, `initial`, `submit`, `max-length`, `cancel` (default `Cancel`), `on-cancel`, `timeout`, `match` (regex), `invalid` |
| `all`, `random` | Run a grouped list, or run `count` random actions from it | `actions`, `count` |
| `run-for` | Run actions for every element of a catalog (adds `{index}` and its fields) | `catalog`, `actions`, `limit` (default `100`) |
| `delay`, `chance`, `stop` | Run after a delay, run by percentage chance, or stop the action list | `ticks`, `action`; `percent`, `action` |
| `variable` | Update a variable—see [Variables](#variables) | `name`, `op`, `value`, `scope`, `player`, `expiry`, `replace`, `min`, `max` |
| `cooldown` | Start a cooldown (omit `duration` for permanent; aborts if active unless `replace = true`) | `key`, `duration`, `scope`, `replace` |
| `log` | Write a line to the server log | `text`, `level` (`INFO`, `WARNING`, `ERROR`) |
| `connect` | Transfer the player to another server on your proxy | `server` |

**How `input` chooses a prompt:**

- With `mode = AUTO` (default):
  - **Bedrock players** (with Floodgate/Geyser and `bedrock.input-forms: true`) get a native Bedrock `CustomForm` text box.
  - **Java 1.21.6+ players** get a native Minecraft dialog with `title`, `initial`, `submit`, and `cancel` buttons.
  - **Older Java players** (detected via ViaVersion) get a protected anvil rename screen—nothing inside can be stolen or moved.
- Set `mode` to `FORM`, `DIALOG`, `ANVIL`, or `CHAT` to force one channel (`CHAT` captures the next message privately without broadcasting it).
- Replies that fail `match` show `invalid` (inline in dialogs, in chat for anvils) and let the player retry.
- Closing an anvil, clicking `cancel`, typing the `cancel` word (case-insensitive), or hitting `timeout` runs `on-cancel`. Pressing Escape on a dialog leaves it waiting until `timeout`.

```hocon
click.any.actions = [{
    type = "input"
    prompt = "&eType the new nickname, or cancel"
    match = "[A-Za-z0-9_]{3,16}"
    invalid = "&c3 to 16 letters, digits or underscores"
    then = [{ type = "variable", name = "nick", scope = "PLAYER", value = "{input}" }, { type = "open", menu = "profile" }]
}]
```

### Conditions

Use conditions inside a gate's `require` list: `view.require = [{ condition = { type = "free-slots", min = 3 } }]`. Conditions run on every redraw, so they only inspect state. Numeric fields accept placeholders, and omitted `min`/`max` bounds are unlimited.

| Type | Passes when | Settings |
|---|---|---|
| `permission`, `group` | Viewer has a permission node or belongs to a Vault group | `node`; `name` |
| `money`, `item` | Viewer has enough money or carries matching items | `amount`, `currency`; `material`, `amount`, `name`, `lore` |
| `held-item` | Item in the chosen hand matches | `material`, `name`, `model`, `amount`, `hand` (`HAND`, `OFF_HAND`) |
| `free-slots` | Inventory has at least `min` empty slots (default `1`) | `min` |
| `health`, `food`, `level`, `experience`, `online-count` | Value is between `min` and `max` | `min`, `max` |
| `gamemode`, `world` | Viewer is in one of the listed game modes or worlds | `modes` (`SURVIVAL`, …); `names` |
| `region` | Viewer stands inside a WorldGuard region (any if `names` is empty) | `names` |
| `near` | Viewer is within `distance` blocks of a point | `world`, `x`, `y`, `z`, `distance` |
| `online` | Named player is online | `player` |
| `compare`, `text`, `regex` | Numbers, strings, or a regex match—see [Variables](#variables) | `left`, `op`, `right`; `input`, `op`, `value`; `input`, `pattern` |
| `variable-exists` | Named variable exists | `name`, `scope` (`GLOBAL`, `PLAYER`) |
| `cooldown` | Cooldown `key` is **not** currently active | `key`, `scope` (`PLAYER`, `GLOBAL`) |
| `client` | Viewer's client matches edition, device, OS, input, or UI profile | `edition` (`JAVA`, `BEDROCK`), `devices` (`PC`, `MOBILE`, `CONSOLE`, `VR`), `os` (`ANDROID`, `IOS`, `WINDOWS`, `XBOX`, `PLAYSTATION`, `SWITCH`, …), `inputs` (`KEYBOARD_MOUSE`, `TOUCH`, `CONTROLLER`, `VR`), `ui` (`JAVA`, `CLASSIC`, `POCKET`) |
| `and`, `or`, `one-of`, `at-least`, `not` | Combines other conditions | `conditions`; `count`, `conditions`; `condition` |
| `chance` | Random roll succeeds `percent`% of the time | `percent` |

A `cooldown` condition checks the `cooldown_<key>` variable (stored wherever your variable rules place that name) and counts as active while a network database is still connecting. Because `chance` re-rolls on every redraw, use it inside a click's `require` gate rather than an item's `view` gate.

```hocon
daily {
    material = "chest"
    slot = 13
    view = { require = [{ condition = { type = "cooldown", key = "daily" } }] }
    click.any.actions = [
        { type = "cooldown", key = "daily", duration = "24h" },
        { type = "give-item", item = { material = "diamond", amount = 5 }, overflow = "ABORT" },
        { type = "refresh" },
    ]
}
```

### Paged menus

Add a `pages` block to display items from a **catalog** one page at a time, rendering each entry with the same item template across `slots`. For example, the `players` catalog lists everyone online (`example-pages.conf` is also generated on first start):

**File** `plugins/XaliMenu/menus/players.conf`

```hocon
title = "&8Players &7({page}/{pages})"
size = 54
commands = ["players"]
pages {
    catalog { type = "players", include-self = false }
    slots = [10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25]
    sort = "name"
    item {
        material = "head:{name}"
        name = "&e{name}"
        lore = ["&7#{index} of {total}"]
        click.left.actions = [{ type = "player", command = "msg {name} hi" }]
    }
    empty { material = "barrier", name = "&cNobody is online" }
}
items {
    next { material = "arrow", slot = 53, name = "&aPage {page_next}", click.any.actions = [{ type = "page", by = 1 }] }
}
```

**Dynamic titles and custom fonts:** Titles update live when the page turns or a placeholder changes (Paper re-sends the window only when the text actually changes). Titles without custom `<font:...>` tags update in place; titles with a custom font (such as `<white><font:nexo:default>...</font></white>` for resource-pack UIs) open as an Adventure component on Java and stay fixed, while Bedrock uses `bedrock.title`. With Nexo installed, `<glyph:id>` and `<shift:n>` work in any text (for example, `<white><shift:-18><glyph:friends></white>`).

| Catalog | Elements | Available placeholders |
|---|---|---|
| `players` | Online players by name (`include-self = false` omits the viewer). | `name`, `uuid` |
| `worlds` | Loaded server worlds. | `name`, `environment` |
| `values` | Items from `list`, plus `text` split on literal `separator` (placeholders expand first). | `value` |
| `range` | Whole numbers from `from` to `to` (supports placeholders), stepping by `step`, or backward with `descending = true`. | `value` |
| `inventory` | Items in the viewer's inventory (`armor = true` includes armor/off-hand; `empty = true` includes empty slots as `air`). | `slot`, `material`, `amount`, `name` |
| `menus` | Loaded menus by name (`include-self = true` includes the current menu). | `name`, `title` |
| `entities` | Entities within `radius` blocks (`0.5`–`128`, Folia-safe), closest first; optional `types`, `named-only`, `include-players`. | `type`, `name`, `uuid`, `distance`, `x`, `y`, `z`, `world` |

Every element also provides `{index}` (starting at `1`). Catalogs cap at 10,000 elements. Addons and extensions can register custom catalogs—see [Extending](#extending).

- **Element values:** Use `{name}` inside the template's `material`, `name`, `lore`, commands, conditions, and click gates (cleaned of `%` and control characters just like menu args).
- **Page placeholders:** `{page}` (from `1`), `{pages}`, `{total}`, `{page_next}`, and `{page_prev}` work on every item in the menu and automatically redraw on page turns. Other plugins can read `%xmenu_page%`, `%xmenu_pages%`, `%xmenu_total%`, `%xmenu_page_next%`, and `%xmenu_page_prev%`.
- **Sorting and filtering:** `sort` orders by a field (numerically when possible, otherwise case-insensitive; `descending = true` reverses it). The template's `view` gate filters elements **before** pagination so every page except the last stays full.
- **Slots, layout, and multi-template grids:** Elements fill `slots` in order (the template's own `slot` is ignored). Normal menu items claiming the same slot show as fallbacks when no element fills it.
  - Instead of `slots`, you can draw a 9-column `layout` using `cell` characters (default `x`).
  - Use `matrix { cells = [...], templates { x { ... }, y { ... } } }` when different catalog slots need different templates.
- **Navigating and opening submenus:** Pass element fields into `open` (`args = ["{name}"]`). Turn pages with `{ type = "page", by = 1 }` (forward) or `by = -1` (backward), or jump with `{ type = "page", to = "first" }` (`first`, `last`, or a page number/placeholder). If the list shrinks, the viewer clamps to the nearest valid page.
- **Empty state:** `empty` renders in the first catalog slot when the catalog returns zero elements.

### Animations

An `animation` plays timed frames over an open menu. Each frame waits for its `delay` (`500ms`, `1s`, `1m 30s`; default `1s`, minimum 1 tick), then draws its `items` on top. By default (`clear = true`) each frame replaces the previous frame's items; set `clear = false` to layer frames on top of each other.

**File** `plugins/XaliMenu/menus/loading.conf`

```hocon
title = "&8Loading"
size = 27
items { frame { material = "gray_stained_glass_pane", slots = [0, 1, 2, 3, 4, 5, 6, 7, 8], name = " " } }
animation {
    loop = true
    on-start = [{ type = "sound", sound = "block.note_block.pling" }]
    frames = [
        { delay = 300ms, items = { dot = { material = "lime_stained_glass_pane", slot = 11, name = "&a." } } },
        { delay = 300ms, clear = false, items = { dot = { material = "lime_stained_glass_pane", slot = 13, name = "&a.." } } },
        { delay = 300ms, clear = false, items = { dot = { material = "lime_stained_glass_pane", slot = 15, name = "&a..." } } },
        { delay = 600ms, require = { require = [{ condition = { type = "permission", node = "loading.long" } }] }, items = {} }
    ]
}
```

- `on-start` runs once when the menu opens and `on-end` runs after the final frame (neither repeats on loops). Individual frames also have `on-start` and `on-end`.
- Frames whose `require` gate fails are skipped (waiting their `delay` without running `deny`). Frame items respect their own `view` gates and `click` actions.
- Each frame schedules the next on the player's Folia region thread and stops automatically when the menu closes.

### Bedrock and multi-device support

With Floodgate (preferred—works standalone and behind Velocity) or Geyser-Spigot installed, XaliMenu detects each player's edition (`JAVA` or `BEDROCK`), OS (`ANDROID`, `IOS`, `WINDOWS`, `XBOX`, `PLAYSTATION`, `SWITCH`, …), device type (`PC`, `MOBILE`, `CONSOLE`, `VR`), input mode (`KEYBOARD_MOUSE`, `TOUCH`, `CONTROLLER`, `VR`), and UI profile (`CLASSIC`, `POCKET`). Every Cumulus (Bedrock native form) callback is safely dispatched back onto the player's Folia region thread before running gates or actions.

**Per-menu `bedrock` block:** Add `bedrock { ... }` to render a menu as a native Bedrock form, redirect specific devices to another menu, or clean up how chest inventories appear on Bedrock:

```hocon
title = "<shift:-8><glyph:shop_bg>&8Shop"
size = 27
bedrock {
    mode = "SIMPLE"                     # AUTO | INVENTORY | SIMPLE | MODAL | CUSTOM
    inputs = ["TOUCH", "CONTROLLER"]    # touch/controller players get the form; Bedrock PC keeps the chest
    title = "&8Shop"                    # clean title without Java resource-pack glyphs
    content = "&7Tap an item to trade"
    skip-fillers = true                 # hide border panes with no click handlers
    include-lore = true                 # show first lore line under each button label
    action-picker = true                # open a choice form for items with left + right clicks
}
items {
    diamond {
        material = "diamond", slot = 13, name = "&bDiamond", lore = ["&7100 coins"]
        bedrock { left-label = "&aBuy 1", right-label = "&cSell 1", image = "textures/items/diamond" }
        click.left.actions = [{ type = "player", command = "buy diamond" }]
        click.right.actions = [{ type = "player", command = "sell diamond" }]
    }
}
```

- **Form modes:**
  - `SIMPLE`: Uses your explicit `buttons` if set, or automatically converts visible items and paged entries into buttons (skipping fillers and `bedrock.hidden = true` items, deduplicating multi-slot items, and adding page controls).
  - `MODAL`: Two-button `confirm` / `cancel` dialog.
  - `CUSTOM`: Interactive `fields` (`label`, `input`, `toggle`, `dropdown`, `slider`, `step-slider`) that run `on-submit` with each answer as `{id}` (plus `{id}_index` for dropdowns and step sliders).
- **Device targeting:** Filter with `devices`, `inputs`, and `ui` so, for instance, Bedrock PC players keep the chest GUI while touch/controller players get forms. Set `bedrock.menu` to redirect matching devices to a separate menu file.
- **UI and touch polish:**
  - When `bedrock.title` is omitted, Private Use Area glyphs (hidden font characters used by Java resource packs for custom icons) are stripped automatically (`bedrock.strip-private-use-title`).
  - `inventory-slots` packet overlays are skipped on Pocket UI by default (`bedrock.pocket-inventory-overlay`).
  - Tapping a multi-click item on touch or controller opens an action-picker form (or runs the sole handler if only right-click or shift-left is defined).
- **Conditions and placeholders:** Gate anything with `{ type = "client", ... }` and display client info using `%xmenu_client_edition%`, `%xmenu_client_device%`, `%xmenu_client_os%`, `%xmenu_client_input%`, and `%xmenu_client_ui%`.
- **Server defaults:** `bedrock.default-mode` in `config.yml` (`inventory`, `touch-form`, or `always-form`) sets the default for menus without a `bedrock` block (menus with `accept` deposit slots stay as inventories unless a form mode is explicitly requested). `bedrock.icon-url` sets an optional hosted icon URL template (`https://.../items/{material}.png`). When both Floodgate and Geyser-Spigot are installed, Floodgate is tried first and Geyser-Spigot catches Bedrock players using Java accounts.

### Java 1.21.6+ Dialog menus

Add a `dialog` block (or set `type = "dialog"`) to open a native Minecraft Java 1.21.6+ Dialog screen—with automatic conversion to Bedrock Cumulus forms and automatic fallbacks for older Java clients (< 1.21.6 via ViaVersion):

**File** `plugins/XaliMenu/menus/status.conf`

```hocon
title = "&dChange Status"
type = "dialog"
commands = ["status"]
dialog {
    kind = "CONFIRMATION"               # AUTO | NOTICE | CONFIRMATION | MULTI_ACTION | DIALOG_LIST | SERVER_LINKS
    can-close-with-escape = true
    after-action = "WAIT_FOR_RESPONSE"  # CLOSE | NONE | WAIT_FOR_RESPONSE
    body = [
        { type = "text", text = "&7Update your profile status below." }
        { type = "item", item { material = "name_tag", name = "&eCurrent Status" }, description = "&7%xmenu_var_status:None%" }
    ]
    inputs = [
        { type = "text", id = "status", label = "&fStatus", label-visible = false, initial = "%xmenu_var_status:%", placeholder = "Type a status...", max-length = 120, match = "^[A-Za-z0-9 _-]+$", invalid = "&cLetters, numbers and spaces only." }
        { type = "boolean", id = "visible", label = "&fShow publicly", initial = true, on-true = "yes", on-false = "no" }
        { type = "number-range", id = "priority", label = "&fPriority", start = 1, end = 10, step = 1, initial = 5 }
        { type = "single-option", id = "badge", label = "&fBadge", options = [{ id = "none", display = "&7None", initial = true }, { id = "star", display = "&e★ Star" }] }
    ]
    confirm {
        label = "&aSave"
        tooltip = "&7Apply changes"
        actions = [
            { type = "variable", name = "status", value = "{status}" }
            { type = "message", text = "&aSaved: {status} ({visible}, {priority}, {badge})" }
        ]
    }
    cancel { label = "&cCancel" }
}
```

- **Dialog kinds:** `NOTICE` (one button), `CONFIRMATION` (`confirm` and `cancel`), `MULTI_ACTION` (multi-column button grid, or auto-built from `items` and `pages` if `buttons` is empty, plus optional `exit`), `DIALOG_LIST` (grid opening child `dialogs` menus), and `SERVER_LINKS`. `AUTO` picks the right kind from which keys you set.
- **Body and inputs:** `body` displays `text` paragraphs and `item` previews (with full meta and tooltips). `inputs` supports `text` (single-line or `multiline`, with optional `match` regex validation and flicker-free retries), `boolean` (checkbox), `number-range` (slider), and `single-option` (cycling selector providing `{id}`, `{id}_display`, and `{id}_index`). Buttons run server `actions` or client `click` actions (`OPEN_URL`, `COPY_TO_CLIPBOARD`, `SUGGEST_COMMAND`, `RUN_COMMAND`, `SHOW_DIALOG`).
- **Automatic Bedrock mapping:** When `dialog.bedrock-mapping` is `true` (default) and no `bedrock` block is set, Bedrock players automatically receive the matching Cumulus form (`CustomForm` if inputs exist, `ModalForm` for input-free `CONFIRMATION`, `SimpleForm` for `NOTICE`/`MULTI_ACTION`/`DIALOG_LIST`/`SERVER_LINKS`). Adding a `bedrock { ... }` block overrides this.
- **Automatic legacy Java fallbacks (< 1.21.6):** Controlled by `dialog.fallback` (`AUTO`, `INVENTORY`, `ANVIL`, `CHAT`, `MENU`) and `dialog.fallback-menu`. In `AUTO` mode, older Java clients open `fallback-menu` if set, otherwise the menu's own `items` inventory, otherwise an anvil for single-text inputs, otherwise an auto-generated interactive chest GUI with toggle dyes, sliders, option selectors, anvil editors, and footer buttons.

### Opening a menu by what a player does

Besides `commands`, use `open-with` to trigger a menu from in-game actions:

**File** `plugins/XaliMenu/menus/hub.conf`

```hocon
title = "&8Server Hub"
size = 27
open-with = [
    { type = "item", material = "compass", click = "RIGHT", sneaking = false },
    { type = "join", delay = 40 },
    { type = "chat", text = "!shop", match = "STARTS_WITH", args = ["{message}"] },
    { type = "block", types = ["#minecraft:buttons", "lever"], at { x = 12, y = 64, z = -3, world = "spawn" } },
    { type = "entity", types = ["villager"], name = "&aShop" },
    { type = "npc", npcs = ["banker"], click = "RIGHT", args = ["{npc}"] },
    { type = "swap-hands", sneaking = true }
]
```

| Type | Fires when | Keys | Placeholders for `args` and gates |
|---|---|---|---|
| `item` | Player clicks holding a matching item | `material`, `name`, `model`, `click` (`LEFT`, `RIGHT`, `ANY`), `sneaking` | `{item}` |
| `join` | Player joins the server | `delay` (ticks, default `20`) | — |
| `chat` | Player sends matching chat text | `text`, `match` (`EQUALS`, `EQUALS_IGNORE_CASE`, `CONTAINS`, `STARTS_WITH`, `REGEX`) | `{message}` |
| `swap-hands` | Player presses the off-hand swap key | `sneaking` | — |
| `block` | Player clicks or steps on a block | `types` (keys or `#tags`), `at` (`x`, `y`, `z`, `world`), `click` (`LEFT`, `RIGHT`, `ANY`, `PHYSICAL`), `sneaking` | `{block}`, `{world}`, `{x}`, `{y}`, `{z}` |
| `entity` | Player right-clicks an entity | `types`, `name`, `sneaking` | `{entity}`, `{entity_name}` |
| `region-enter`, `region-leave` | Player enters or leaves a WorldGuard region (joining inside does not count as entering) | `regions` (IDs; empty matches any) | `{region}`, `{world}` |
| `npc` | Player clicks a FancyNpcs NPC | `npcs` (names or IDs; empty matches any), `click` (`LEFT`, `RIGHT`, `ANY`), `sneaking` | `{npc}`, `{npc_id}` |

Buttons, levers, signs, and pressure plates all use `block` (`click = "PHYSICAL"` for stepping on plates). Every entry also supports:

- `require`: Gate that must pass to open the menu (runs `deny` actions when it fails).
- `cancel` (default `true`; `false` for `join`): Cancels the triggering event so levers are not pulled and chat triggers are not broadcast. *(Chat triggers cancel immediately on match before checking the gate because chat runs off the player's region thread.)*
- `args`: Arguments passed into the menu (can use the placeholders in the table).

Activators are tested in alphabetical menu-name order, then in file order; the first matching entry whose gate passes opens its menu and stops checking the rest. If the player already has that menu open, it will not reopen or flicker. `name` comparisons ignore color codes. `/xmenu reload` updates activators immediately.

### Variables

Variables store global and per-player values across clicks and restarts (names are case-insensitive). Updates apply in memory immediately and save in the background.

- **Commands:** `/xvar get|set|rem|inc|dec|mul|div <name> ...` and `/xvarp <player> get|set|...` (aliases `/var` and `/varp`; requires `xalimenu.admin`). `set <name> <value> [time] [replace]` accepts durations like `30m`, `1h`, or `2d`. Math uses exact decimals (addition/subtraction are exact; multiplication/division keep 8 decimal places).
- **`variable` action:** `{ type = "variable", name = "coins", op = "INC", value = "5" }` with `op` (`SET`, `REMOVE`, `INC`, `DEC`, `MUL`, `DIV`), `scope` (`GLOBAL`, `PLAYER`), and optional `player`, `expiry`, `replace`, `min`, and `max` (`min`/`max` abort atomically if a numeric update would go out of bounds).
- **Placeholders:** `%xmenu_var_<name>%` (global), `%xmenu_varp_<name>%` (per-player), and `%xmenu_vart_<name>%` / `%xmenu_varpt_<name>%` (remaining expiry time like `1h 2m 3s`). Add `:<default>` for a fallback when unset (`%xmenu_var_coins:0%`). All `%xmenu_...%` placeholders and active global variable names are exposed via `getPlaceholders()` for `/papi parse` tab completion and `/papi info xmenu`.

Open menus automatically watch the variables they reference: about 0.1 s after a variable changes (or arrives from another server), any open menu naming it redraws its `update` items, `view` gates, and dynamic title—batching bursts into one redraw via a Kotlin `Flow` (`VariableStore.changes`) with zero polling overhead while idle.

#### Where a variable lives

`variables` in `config.yml` routes variable names to storage backends using glob patterns (`*` any text, `?` one character; first match wins):

**File** `config.yml`

```yaml
variables:
  default: local                          # memory | local | network
  rules:
    - { match: 'tmp_*', store: memory }   # cleared on restart
    - { match: 'net_*', store: network }  # shared across servers
  poll-interval: 1000                     # ms between shared-database sync checks
```

- **Storage types:** `memory` clears on restart, `local` saves to `plugins/XaliMenu/xalimenu.db` (SQLite), and `network` shares values across servers using MySQL or MariaDB (`database.type: mysql` or `mariadb`). Without MySQL/MariaDB configured, `network` rules fall back to `local` with a warning. Changing rules requires a restart and does not migrate old data.
- **Fail-closed startup:** SQLite loads before the server finishes starting. MySQL/MariaDB connects in the background (5 s timeout, retrying every 2, 4, …, 30 s) so a slow database never stalls startup. While disconnected, `network` variables are *unavailable*: commands, actions, and API writes refuse changes, and placeholders stay unexpanded (even ignoring `:default`) so checks like `claimed == 0` fail safely instead of passing.
- **Syncing and reliability:**
  - Shared changes apply in order behind a revision counter so simultaneous updates from two servers add up cleanly.
  - Every `poll-interval`, each server fetches changes and removals since its last revision (keep server clocks synced for expiries).
  - Writes that fail during an outage queue and retry; invalid writes drop with a warning and reload. On shutdown, XaliMenu waits up to 5 s per store to flush queued writes.

## Usage

### Commands

All commands below require `xalimenu.admin`. Main command: `/xalimenu` (aliases `/xmenu` and `/menu`; shown as `/xmenu` below).

| Command | Description |
|---|---|
| `/xmenu list` | Lists all loaded menus by [ID](#namespaces). |
| `/xmenu open <menu> [player [args...]]` | Opens a menu for yourself or another player with optional arguments. |
| `/xmenu reload [menu]` | Reloads config, language, and menus—or just one menu file (keeping the old copy if the edited file has errors). |
| `/xmenu info <menu>` | Prints a menu's title, size, commands, args, items, matrix, pages, animation, Bedrock mode, and activators. |
| `/xmenu validate [menu]` | Lists every error and warning across all menus (or one) without opening them. |
| `/xmenu inspect [player]` | Explains why each slot of a player's open menu (or Bedrock form) shows what it shows, plus their detected client profile. |
| `/xmenu client [player]` | Shows a player's edition, OS/device, input mode, UI profile, and dialog/form support. |
| `/xmenu edit [menu] [--auto-reload] \| stop` | Opens a short 12-character encrypted web editor link (`https://menu.xali.to/#<code>`). Saves write to disk and apply on `/xmenu reload` unless `--auto-reload` is passed. `stop` closes active edit links. |
| `/xmenu share [readonly\|stop] [menu]` | Creates a shared web editor link whose saves wait in `/xmenu edits` for admin approval (or read-only). |
| `/xmenu edits [inspect\|apply\|drop <id>]` | Lists, inspects (client IP, reason, privileged actions), applies, or discards held web edits. |
| `/xmenu push <menu> <link-or-code>` | Pushes a local menu straight to another XaliMenu server using its `/xmenu edit` or `/xmenu share` link or code. |
| `/xmenu import deluxemenus [overwrite] [folder]` | Imports DeluxeMenus menus—see [below](#importing-from-deluxemenus). |
| `/xmenu extensions [list]` | Lists installed [extensions](#extensions) with their version, author, state, and any failed jars. |
| `/xmenu extensions info <extension>` | Shows an extension's jar, status, required plugins, and everything it registered. |
| `/xmenu extensions reload` | Unregisters all extensions, reloads extension jars, and reloads menus (`/xmenu reload` does not reload extension jars). |
| `/xvar ...`, `/xvarp ...` | Manages global and per-player variables—see [Variables](#variables). |

**Menu commands and arguments:**

- Every one-word entry in a menu's `commands` registers as a real server command. Words typed afterward fill `args` (`{name}`). Add `...` to the last arg (`args = ["player", "reason..."]`) to capture the rest of the line; otherwise extra words print usage help.
- Add `complete` for tab completion on registered one-word commands: `complete { player = ["@players"], mode = ["fast", "slow"] }`. Built-in lists include `@players` and `@worlds` (addons can register `@plugin:name` completers).
- Player-typed arguments are cleaned before use (`%` and control characters are stripped, color/MiniMessage tags are neutralized in display text, and `json` actions escape them). Still validate arguments before using them in sensitive places like regexes.
- Multi-word commands (`jobs browse`) and menus with `register = false` are intercepted when typed. One-word commands override existing plugin labels; adding or removing a one-word command requires a server restart, while everything else reloads live.

### Importing from DeluxeMenus

`/xmenu import deluxemenus [overwrite] [folder]` reads `config.yml` and `gui_menus/` from `plugins/DeluxeMenus` (or `folder`) and writes one `.conf` file per menu. Existing files are kept unless you pass `overwrite`. Legacy numeric IDs and data values are converted using the server's material mapper (which triggers Paper's one-time legacy material log notice).

Tested side-by-side against DeluxeMenus 1.14.1: names without color codes are non-italic in XaliMenu (italic in DeluxeMenus), outdated material names like `MONSTER_EGG` are converted cleanly, `data` maps to `damage` on modern materials (or variant on legacy IDs), and `minimum_requirements` matches DeluxeMenus' exact rules.

Unsupported features (`[meta]`, `[placeholder]`, `javascript`, `is object`, `has meta`, and a few item flags) are summarized in chat, console, and a comment at the top of each file. Unsupported requirements convert to `type = "never"` so protected buttons fail closed rather than opening to everyone.

## Web editor

Run `/xmenu edit [menu] [--auto-reload]` to get a short 12-character link (`https://menu.xali.to/#<code>`) to the visual web editor at <https://menu.xali.to>. It gives you a schema-driven form with inline docs, a live Minecraft window preview, a **View as** device switcher (`Java (1.21.6+)`, `Java (< 1.21.6)`, `Bedrock (PC)`, `Bedrock (Mobile)`, `Bedrock (Console)`), real-time error checks, and live Nexo/Oraxen/ItemsAdder resource-pack, glyph, and custom-item previews.

- **All menus in one session:** Running `/xmenu edit` without a name lets you switch across all namespaces and create new menus in the root with **+ New**.
- **Relay by default (end-to-end encrypted):** `editor.relay.url` defaults to `https://menu.xali.to/relay` (backed by `menu/relay/worker.js`—deploying the hosted public service is tracked in [`PLAN.md`](PLAN.md#web-editor-and-relay), or you can deploy/self-host via [`relay/README.md`](relay/README.md)). Both ends derive an AES-256-GCM key from the 12-character URL fragment via PBKDF2-HMAC-SHA256, so the relay never sees your code, key, menus, or pack. Saves validate and write atomically (backing up `<name>.conf.bak` and keeping the file's top header comment) and wait for `/xmenu reload` unless `--auto-reload` was passed.
- **Direct HTTP or offline fallback:** Enable `editor.enabled: true` in `config.yml` to connect directly to the plugin's HTTP port instead of a relay. With both disabled, `/xmenu edit <menu>` generates an offline `#data=...` link.
- **IP verification (`editor.verify-ip`, default `admin`):**
  - The browser's IP is checked when the editor opens (showing a warning banner upfront) and again on every save.
  - The link creator must keep `xalimenu.admin` (otherwise saves are refused).
  - In **`admin`** mode, saves write directly only when the verified IP matches the creator or an online `xalimenu.admin` player **and** is not shared with any online non-admin player. Unrecognized or shared IPs are held in `/xmenu edits` with IP details and privileged-action warnings (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, and command/placeholder `chat`; overly deep menus are refused).
  - Set `owner` to require the creator's unique IP, or `off` to disable IP checks.
  - Behind a local reverse proxy on loopback (`127.0.0.1` / `::1`) with direct HTTP, set `editor.trust-proxy: true` to read `X-Forwarded-For`, and add `editor.trust-cloudflare: true` **only** when all traffic arrives through Cloudflare (`CF-Connecting-IP`). Over an `https://` or loopback relay, `editor.relay.trust-ip: true` (default) trusts relay IP metadata; set it to `false` on an untrusted third-party relay.
- **Live pack reloads, presence, and failover:** Nexo and ItemsAdder pack reloads refresh open editor tabs automatically. Collaborators see live colored presence badges and slot/item highlights. If your server restarts or drops, unsaved changes stay safe in memory and local drafts with one-click **Reconnect / Save to another server**. In-game, `/xmenu push <menu> <link-or-code>` transfers a menu to another server (direct targets require `https://`, except `http://` on loopback).
- **Shared review links:** `/xmenu share [readonly|stop] [menu]` holds every save in `/xmenu edits` until an admin runs `/xmenu edits inspect <id>` and `apply <id>` or `drop <id>`. See [`editor/README.md`](editor/README.md) and [`relay/README.md`](relay/README.md) for setup details.

## Extending

XaliMenu offers two ways to add custom types using the same API:

- An **[addon](#addons)** is a Bukkit/Paper plugin that registers types directly through `XaliMenuApi` (or hooks into XaliMenu's managed extension lifecycle via `XaliMenuApi.registerExtension`).
- An **[extension](#extensions)** is a `MenuExtension` class loaded from a jar in `plugins/XaliMenu/extensions/` (ideal for integrating with plugins that don't support XaliMenu) or registered programmatically by a plugin.

### Addons

Register custom actions, conditions, catalogs, activators, item sources, item properties, or tab completers inside `onEnable`. Declare XaliMenu as a dependency with `join-classpath` enabled. Menus load after all plugins enable (and reload if an addon disables), so menus always see your types.

Every type is a plain class plus a factory lambda that reads raw keys from `Settings`. No Kotlin types cross the API boundary, so Java plugins and Kotlin plugins with their own Kotlin runtime work seamlessly. Compile against `compileOnly(project(":menu:api"))` or the API jar.

```kotlin
class Reward(private val points: Int) : Action {
    override fun run(ctx: MenuContext) = MyPlugin.give(ctx.player, points)
}

class MyPlugin : JavaPlugin() {
    override fun onEnable() {
        val api = XaliMenuApi.get()
        api.registerAction(this, "myplugin:reward") { settings -> Reward(settings.int("points", 1)) }
        api.registerCondition(this, "myplugin:lucky") { settings -> Lucky(settings.double("odds", 0.5)) }
        api.registerItemSource(this, MyItems)               // material = "myitems:ruby"
        api.registerItemProperty(this, "myplugin:tag", mapOf("key" to "quest")) { settings -> TagProperty(settings.requireString("key")) }
        api.registerCompleter(this, "myplugin:kits") { sender -> MyPlugin.kits(sender) }   // complete { kit = ["@myplugin:kits"] }
        api.registerCatalog(this, "myplugin:homes") { Homes() }
        emotes = api.registerActivator(this, "myplugin:emote") { settings ->
            val wanted = settings.requireString("name")
            ActivatorFilter { values -> values["emote"] == wanted }
        }
    }
}
```

```java
api.registerAction(this, "myplugin:reward", settings -> new Reward(settings.getInt("points", 1)));
```

**Shipping your own default menus:** Keep default `.conf` files in your plugin's own folder and register them as a [namespace](#namespaces):

```kotlin
val namespace = api.registerMenuFolder(this, File(dataFolder, "menus"))   // xalicrates:history, xalicrates/admin:keys
api.registerMenuFile(this, "shop", File(dataFolder, "gui.conf"))           // shop:gui
```

Menus load once every plugin has enabled (or immediately if registered after startup), reload on `/xmenu reload`, and unregister automatically when your plugin disables. Always resolve active IDs at runtime via `menuId`:

```kotlin
val id = api.menuId(this, "history")   // handles namespace collisions; null while not loaded
if (id != null) api.open(player, id)
```

**Key addon rules:**

- **Naming & `Settings`:** Use lowercase `plugin:name` IDs. `Settings` reads `string`, `int`, `long`, `double`, `boolean`, `strings`, `section`, and `sections` (with default overloads); `requireString` throws a clean load-time error if missing. Values are raw—call `ctx.parse(...)` when running your action, condition, or property so placeholders and `{name}` args expand.
- **Java-clean API:** `net.xalitoria.menu` uses only JDK, Bukkit, Adventure, and API types (`Runnable`, `UnaryOperator`, and method overloads instead of Kotlin default arguments), enforced by `menu/api/test/AddonSurface.kt`. Addon types load from menu files but are not exported by `/xmenu import`.
- **Item properties:** Written directly on an item (`"myplugin:tag" { key = "quest" }` or scalar `"myplugin:flag" = true`, passed as `value`). Provide an example settings map so the web editor shows labeled fields in `/v1/info`. Implement `ValidatedItemProperty` to emit non-fatal warnings in `/xmenu validate`. `apply(item, ctx)` runs on every item build on the player's region thread, so keep it fast.
- **Catalogs:** `elements(ctx)` returns a list of `Map<String, String>` on the player's region thread on every refresh—keep it fast (read from an in-memory cache, never block on a database). Pass example element values and settings maps to `registerCatalog` so the web editor offers placeholder chips, live previews, and typed setting fields.
- **Activators:** Fire your returned activator source from any thread: `if (emotes.fire(player, mapOf("emote" to "wave"))) event.isCancelled = true`. Matching runs on the caller's thread (keep filters cheap and read-only), then gates and menu opening dispatch onto the player's region thread. `fire` returns whether the first matching activator requested `cancel` (default `true`). See `menu/live/addon/XmDemo.java` for a working Java demo.
- **Threading & aborts:** Actions run on the player's Folia region thread—use `ctx.runLater` and `ctx.console` for delayed or global work. Call `ctx.abort()` (rather than throwing) when a cost cannot be paid so later reward actions do not run.

> [!NOTE]
> Under the hood, `format/Externals.kt` rewrites external types to `{type, values="<json>"}` before decoding via `api/External.kt`. Default parameter constructors are avoided in `menu/api` because they generate Kotlin's `DefaultConstructorMarker`.

### Extensions

An extension lets you integrate XaliMenu with any third-party plugin—without editing that plugin—by dropping a jar into `plugins/XaliMenu/extensions/`. It is **not** a Bukkit plugin (no `plugin.yml`).

Extend `MenuExtension` (a public no-arg class or Kotlin `object`). After all plugins enable, XaliMenu loads each jar, calls `register`, and loads menus. Everything you register is automatically prefixed with `<identifier>:`.

```kotlin
object TownyExtension : MenuExtension() {
    override val identifier = "towny"
    override val author = "me"
    override val version = "1.0.0"
    override val requiredPlugins = listOf("Towny")

    override fun register(context: ExtensionContext) {
        context.registerCondition("resident") { s -> Condition { ctx -> Towny.inTown(ctx.player, s.string("town")) } }
        context.registerAction("spawn") { s -> Action { ctx -> Towny.spawn(ctx.player, s.requireString("town")) } }
        val entered = context.registerActivator("enter") { settings -> TownFilter(settings.string("town")) }
        context.registerListener(TownListener(entered))
    }
}
```

```java
public final class TownyExtension extends MenuExtension {
    @Override public String getIdentifier() { return "towny"; }
    @Override public String getAuthor() { return "me"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public List<String> getRequiredPlugins() { return List.of("Towny"); }
    @Override public void register(ExtensionContext context) {
        context.registerCondition("resident", settings -> new InTown(settings.getString("town")));
    }
}
```

Members of [`MenuExtension`](api/kotlin/net/xalitoria/menu/Extension.kt):

| Member | Purpose |
|---|---|
| `identifier` | Lowercase letters, digits, `_`, `-`, `.`. Prefixes every type name and names the extension's data folder. |
| `author`, `version` | Displayed in `/xmenu extensions`. |
| `description` | Optional short summary shown in `/xmenu extensions info`. |
| `requiredPlugins` | Target plugins that must be enabled. The extension waits until all are enabled, unregisters if any disables, and re-registers if enabled again. |
| `canRegister()` | Optional final check (config/version). Returning `false` skips the extension until `/xmenu extensions reload`. |
| `register(context)` | Registers your types on the global thread (or right away on `XaliMenuApi.registerExtension`). If it throws, partial registrations roll back and the error shows in `/xmenu extensions`. |
| `onMenusReload()` | Optional hook called after XaliMenu reloads menus while registered. |
| `unregister()` | Clean up your own tasks or connections on unload or failed `register`. Context registrations clean up automatically. |

**What `ExtensionContext` provides:**

- `api` (the running `XaliMenuApi`), plus `registerAction`, `registerCondition`, `registerCatalog`, `registerActivator`, `registerItemSource` (keeps its own unique `prefix`), `registerItemProperty`, and `registerCompleter` (`@<identifier>:<name>`), all automatically prefixed with your `identifier`.
- `registerMenuFolder`, `registerMenuFile`, and `menuId(name)` for shipping default menus with the extension.
- `registerListener` for Bukkit listeners that automatically unregister when the extension unloads.
- `logger` (named after the extension), `plugin` (XaliMenu for jar extensions, or the owning plugin for programmatic extensions), and `dataFolder` (`plugins/XaliMenu/extensions/<identifier>` for jar extensions, or the plugin's own folder).
- Plugins can also register extensions directly via `XaliMenuApi.registerExtension(this, MyExtension())` (and tear down with `unregisterExtension`, `unregisterAll`, or refresh via `reloadMenus()`), gaining the same `/xmenu extensions` status, `requiredPlugins` waiting, reload support, and auto-cleanup on disable.

**Packaging and class-loading rules:**

- XaliMenu scans every `.jar` in `plugins/XaliMenu/extensions/` for `MenuExtension` subclasses. If your jar shades libraries, list your extension classes in `META-INF/services/net.xalitoria.menu.MenuExtension` (one per line) so nothing else is scanned.
- Compile against `menu/api`, Folia/Paper, Kotlin, and the target plugin as `compileOnly`—**never shade** XaliMenu's API, Kotlin, or the target plugin.
- Keep target-plugin classes **out** of your `MenuExtension` class's fields, signatures, and constructor so it can load before the target plugin is installed; put target-plugin code in separate classes loaded inside `register(...)`.
- Both Java and Kotlin extensions work (`Action`, `Condition`, `Catalog`, `ItemProperty`, and `Completer` are `fun interface`s). Keep conditions and catalogs fast; actions run on the player's region thread.

Check states (`registered`, `waiting for <plugins>`, `skipped`, or `failed: <why>`) with `/xmenu extensions` and reload jars with `/xmenu extensions reload` (old class loaders close 5 minutes later so currently open menus keep working).

> [!WARNING]
> Extensions run with the same permissions as full server plugins. XaliMenu never downloads extensions—only place jars in `plugins/XaliMenu/extensions/` that you trust.

Examples: `live/extension/DemoExtension.java` (`XM_EXTENSION=1`) and [`menu-ext`](../menu-ext/README.md) (EssentialsX warps, homes, kits, preview, and editor).

[XaliFriends](../friends/README.md) and [XaliRedeem](../redeem/README.md) also use the addon API: they register their own actions and catalogs (`xalifriends:accept`, `xaliredeem:redeem`, and more) and call `registerMenuFolder` to keep their shipped menus in their own plugin folders (`xalifriends:...` and `xaliredeem:...`).

## Troubleshooting

### `itemsadder:<id>` items do not appear

ItemsAdder 4.0.18 does not support Folia and requires ProtocolLib, so the `itemsadder:` item source works on **Paper only**. Do not run Nexo and ItemsAdder together.

### A variable shows its raw placeholder text

The variable uses the `network` store and the shared MySQL/MariaDB database is disconnected. XaliMenu leaves unavailable placeholders unexpanded on purpose so conditions fail closed. Check `database` in `config.yml` and your server log; XaliMenu retries every 2–30 seconds.

### The plugin does not enable with MariaDB

Set `database.type: mariadb`. Exposed with MariaDB 11 requires the MariaDB driver (`jdbc:mariadb`); the MySQL driver fails on its keyword query.

### A command does nothing or overrides another plugin

One-word entries in a menu's `commands` take over matching labels from other plugins at startup. XaliMenu scans your menu files once at startup to register one-word commands, so adding or removing a one-word command needs a server restart.

### Not supported

- Citizens is not supported (use FancyNpcs, or match entity NPCs with the `entity` activator).
- Remaining roadmap items are tracked in [`PLAN.md`](PLAN.md).
- Item-count conditions, economy/permission/skin hooks, and `group`/`meta` actions have not yet been tested live against third-party plugins.
- Personal variables for all players load into memory at startup.

## Development

Sources live under `menu/<submodule>/kotlin` and tests under `menu/<submodule>/test` (see the [root README](../README.md#source-layout)). Read [`CONTRIBUTING.md`](CONTRIBUTING.md) before adding actions, conditions, catalogs, item properties, or activators, and check [`PLAN.md`](PLAN.md) for remaining work.

| Area | Location |
|---|---|
| Built-in actions and conditions | `menu/paper/.../action` (`Actions.kt`, `Flow.kt`, `Inventory.kt`, `Effects.kt`, `Social.kt`), `condition` (`Conditions.kt`, `Logic.kt`, `PlayerConditions.kt`) |
| Menu schema and HOCON parsing | `menu/api/.../model`, `menu/paper/.../format` |
| Runtime: gates, items, clicks, paging, activators, animation, dialogs | `menu/paper/.../runtime` (`DialogMenus.kt`, `DialogPlanner.kt`, `DialogFallbacks.kt`) |
| Web editor endpoint, relay, and `EditorGuard` | `menu/paper/.../editor` |
| Bedrock planning, forms, and hooks | `menu/paper/.../bedrock`, `menu/paper/.../hook/BedrockHook.kt` |
| Catalogs | `menu/paper/.../catalog` |
| Variable stores and sync | `menu/paper/.../variable` |
| Addon API implementation | `menu/paper/.../api` |
| Extension loader and lifecycle | `menu/paper/.../extension`; public API in `menu/api/.../Extension.kt` |
| DeluxeMenus importer | `menu/paper/.../deluxemenus` (server-free; `Materials` is an interface) |

Unit tests run without a server; [`live/`](live/README.md) runs bot tests against a real Folia server.

```console
user $ ./gradlew :menu:api:test :menu:paper:test
user $ docker run -d --rm --name xali-mariadb-test -p 3307:3306 -e MARIADB_ROOT_PASSWORD=pw mariadb:11
user $ XALIMENU_TEST_MYSQL='jdbc:mariadb://127.0.0.1:3307/xali?user=root&password=pw' ./gradlew :menu:paper:test --rerun-tasks
```

**Code review:** [`.coderabbit.yaml`](.coderabbit.yaml) configures CodeRabbit. With the CLI signed in (`coderabbit auth login`), run `coderabbit review --agent -t committed` inside `menu/`.

**Implementation notes:**

- Only construct optional plugin hooks after confirming the plugin is enabled. VaultUnlocked 2.20 renamed its v2 `Permission` class—keep using `net.milkbowl.vault.permission.Permission`.
- Actions and conditions are separate hierarchies, so names like `permission` can exist in both.
- Exposed's `MigrationUtils` recreates SQLite indexes on every connect, so indexes are created manually.
- Never put a `private companion object` inside a `@Serializable` class (causes `ExceptionInInitializerError`).
- Bot shift-clicks arrive as plain clicks rather than `SHIFT_LEFT`/`SHIFT_RIGHT`, so menus should not depend exclusively on `shift-left`.

## See also

- [Public API Wiki](wiki/Public-API.md) and [Extensions Wiki](wiki/Extensions.md) — addon and extension guides
- [XaliFriends](../friends/README.md) and [XaliRedeem](../redeem/README.md) — plugins using XaliMenu
- [XaliChat](../chat/README.md) — shared text and color formatting
- [Web editor](editor/README.md), [relay](relay/README.md), [live tests](live/README.md), and [duplication audit](DUPLICATION.md)
- [Gradle plugin](../xali-gradle/README.md) — descriptors and library loading
- [Root README](../README.md) — workspace overview

## External resources

- [AbstractMenus](https://github.com/AbstractMenus/minecraft-plugin) — the plugin XaliMenu is modeled on
- [HOCON](https://github.com/lightbend/config/blob/main/HOCON.md) — menu file syntax specification
- [PlaceholderAPI](https://wiki.placeholderapi.com/) — placeholder reference

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](LICENSE). The `api` module is licensed under the **Mozilla Public License Version 2.0** (`MPL-2.0`), see [`api/LICENSE`](api/LICENSE).
