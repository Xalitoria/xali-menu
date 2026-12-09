# Menu Format

XaliMenu menus are written in [HOCON](https://github.com/lightbend/config/blob/main/HOCON.md) (`.conf`) files under `plugins/XaliMenu/menus/` or plugin-registered menu folders. Keys use **kebab-case** (`max-stack-size`, `on-open`, `shift-left`) and enum values are **UPPER_CASE** (`PLAYER`, `SURVIVAL`, `CONFIRMATION`).

> [!NOTE]
> XaliMenu uses its own schema (`net.xalitoria.menu.model`) and is **not** syntax-compatible with AbstractMenus' HOCON. For an exhaustive, auto-generated list of every key, type, default, and numeric range, see [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md).

## Schema validation and shorthand

Every menu file is checked against the schema at startup, on `/xmenu reload`, and on `/xmenu validate`:

- **Unknown keys** (such as a typo or `max_stack_size`) produce a warning with a "did you mean ...?" suggestion; the menu still loads.
- **Missing required keys, wrong types, unknown action/condition/catalog/activator types, or invalid action values** refuse the file and list every problem at once with its exact path and line number.
- **Shorthand forms** are accepted automatically: a single value where a list is expected (`slots = 5`, `lore = "One line"`, `actions = { type = close }`), enums in any case (`rarity = epic`), and numbers or booleans as quoted text (`slot = "3"`).

## Namespaces

A file directly inside `plugins/XaliMenu/menus/` is addressed by its filename without `.conf` (for example `menus/shop.conf` is `shop`). Subfolders create namespaces:

- `plugins/XaliMenu/menus/shop/food.conf` → `shop:food`
- `plugins/XaliMenu/menus/shop/deeper/more.conf` → `shop/deeper:more`
- `plugins/XaliCrates/menus/history.conf` (plugin-registered) → `xalicrates:history`

Folders and files starting with `.` and non-`.conf` files are ignored. A bare name without a namespace resolves unambiguously when only one namespace defines it, and a root menu always wins its own name. If two sources claim the same namespace, XaliMenu disambiguates both by their path relative to `plugins/` (for example `XaliCrates/menus:history`).

## Menu metadata and basic structure

```hocon
title = "&8Jobs"
size = 27
type = "chest"                          # chest | dialog | hopper | dispenser | dropper | ...
commands = ["jobs", "jobs browse"]
register = true                         # false intercepts commands without registering them with Brigadier
args = ["category", "note..."]          # trailing '...' captures the rest of the line
args-usage = "<category> [note...]"
complete {
    category = ["mining", "farming"]    # also supports "@players", "@worlds", "@plugin:name"
}
refresh = "5s"                          # redraws `update = true` items on an interval
open {
    require = [{ condition = { type = "permission", node = "jobs.open" } }]
    deny = [{ type = "message", text = "&cYou cannot open this menu." }]
}
on-open = [{ type = "sound", sound = "block.chest.open" }]
on-close = [{ type = "sound", sound = "block.chest.close" }]

items {
    miner {
        material = "diamond_pickaxe"
        slot = 10
        name = "&aMiner"
        lore = ["&7Click to join the Miner job."]
        click.left.actions = [
            { type = "player", command = "jobs join miner" }
            { type = "close" }
        ]
    }
}
```

### Dynamic titles and resource-pack fonts

Titles support legacy `&` codes, `&#RRGGBB`, CMI gradients, MiniMessage, PlaceholderAPI placeholders, `{arg}` values, and page variables. When a plain/legacy title changes on page turn or refresh, XaliMenu updates the open window title automatically. Titles that include a custom font (such as `<white><shift:-18><glyph:shop_bg></white>` with Nexo or ItemsAdder) open as an Adventure component on Java, while Bedrock uses `bedrock.title` (or strips Private Use Area glyphs automatically).

## Layouts, slots, and matrices

### `slot`, `slots`, and `priority`

Items declare `slot` (single integer, 0-based from top-left) and/or `slots` (list of integers). When multiple items claim the same slot, XaliMenu checks them in ascending `priority` order (default `0`, ties broken by item name) and renders the first whose `view` gate passes.

### Global `matrix`

Instead of repeating slot numbers across border and filler items, draw the entire menu as a character grid (up to 9 characters per row) and map characters to item names in `items`. Quote characters that have special meaning in HOCON (such as `"#"`):

```hocon
size = 27
matrix {
    cells = [
        "#########"
        "#  o   x#"
        "####c####"
    ]
    map { "#" = border, o = ok, x = extra, c = close }
}
items {
    border { material = "gray_stained_glass_pane", name = " " }
    ok { material = "lime_wool", name = "&aConfirm" }
    extra { material = "stone", name = "&7Extra" }
    close { material = "barrier", name = "&cClose", click.any.actions = [{ type = "close" }] }
}
```

Unmapped characters are left blank, and short rows are padded with blanks.

### Player inventory overlays (`inventory-slots`)

When **PacketEvents** (preferred) or **ProtocolLib** is installed, an item can also draw into the viewer's own inventory rows using `inventory-slots` (`0–8` for the hotbar, `9–35` for the three storage rows above it):

```hocon
items {
    filler { material = "gray_stained_glass_pane", name = " ", slots = [0, 8], inventory-slots = [0, 1, 2, 3, 4, 5, 6, 7] }
    back { material = "arrow", inventory-slots = [8], name = "&eBack", click.any.actions = [{ type = "open", menu = "main" }] }
}
```

Overlay items exist strictly in window packets—the player's real inventory is never modified and cannot be lost or duplicated.

### Item deposit slots (`accept`)

An item with `accept` lets players deposit matching items by clicking the slot with an item on their cursor or shift-clicking an item from their inventory. Use `material = "air"` for an empty deposit slot. Deposit slots cannot be combined with `inventory-slots` overlays in the same menu.

```hocon
items {
    deposit {
        material = "air", slot = 13
        accept {
            material = "diamond", amount = 2
            then = [
                { type = "money", amount = "500" }
                { type = "message", text = "&aSold {amount}x {item}!" }
            ]
            reject = [{ type = "message", text = "&cPlace at least 2 diamonds here." }]
        }
    }
}
```

The server validates the offered item server-side and **removes it before `then` runs**. If an action in `then` aborts (e.g. `take-item` or `give-item` with `overflow = "ABORT"`), the offered item is returned automatically, so always place checks/charges before rewards. `{item}` and `{amount}` are available inside `then`.

## Item properties and item sources

### Item sources

`material` accepts any vanilla item key (`diamond_sword`) or prefixed source (and may contain placeholders):

| Prefix | Source |
|---|---|
| `head:<player>` | Player head using the online player's skin, SkinsRestorer, or Mojang (fetched off-thread). |
| `texture:<base64>` | Player head with a base64 texture payload. |
| `hdb:<id>` | HeadDatabase item (`head:hdb:<id>` and `skull = "hdb:<id>"` also work). |
| `nexo:<id>` | Nexo custom item. |
| `itemsadder:<ns>:<id>` or `ia:<ns>:<id>` | ItemsAdder custom item (Paper only). |
| `<prefix>:<id>` | Any custom `ItemSource` registered by an addon or extension. |

Unresolvable item IDs render as a barrier and log a single warning. An item returned by a custom item source preserves its stack size unless `amount` is set to something other than `1`.

### Dynamic numbers and switches

The properties `amount`, `model`, `damage`, `max-stack-size`, `unbreakable`, `glow`, and `hide-tooltip` accept either a literal value (`amount = 3`, `glow = true`) or text containing placeholders (`amount = "%player_level%"`, `glow = "%player_is_op%"`, recognizing `true`/`false`/`yes`/`no`/`on`/`off`/`1`/`0`).

### Common and 1.21+ item component properties

| Key | Purpose |
|---|---|
| `skull` | Player name, `textures.minecraft.net` URL, or base64 texture for a `player_head` (supports placeholders). |
| `name`, `item-name`, `lore` | Display name (`name` overrides `item-name`, which stays non-italic) and lore lines. |
| `amount`, `max-stack-size`, `damage`, `unbreakable` | Stack size (`1..99`), max stack (`1..99`), durability damage, and unbreakable flag. |
| `enchants`, `stored-enchants`, `glow` | Enchantments, enchanted-book stored enchantments, and glint override (`true` forces glint, `false` removes it). |
| `rarity`, `hide`, `hide-tooltip`, `tooltip-style` | Rarity (`COMMON`, `UNCOMMON`, `RARE`, `EPIC`), hidden data components, full tooltip suppression, and custom resource-pack tooltip style. |
| `model`, `item-model` | Numeric `custom_model_data` or namespaced resource-pack `item_model` key (`mypack:crown`). |
| `color`, `banner`, `base-color` | Leather hex color (`#rrggbb`), banner/shield layers (`color`, `pattern`), and shield `base-color`. |
| `potion`, `potion-type` | Custom potion effects (`type`, `duration` in ticks, `amplifier`) and base potion type (`strong_healing`). |
| `trim`, `equippable` | Armor trim (`pattern`, `material`) and custom equippable slot/model/overlay behavior. |
| `food`, `tool`, `attributes` | Edible stats (`nutrition`, `saturation`, `always-edible`), mining `tool` rules, and attribute modifiers. |
| `book`, `firework`, `fish` | Written book pages/title/author, firework rocket/star bursts, and tropical fish bucket variants. |
| `nbt` | Raw custom data SNBT (`{menu:"jobs"}`) or bracketed item components (`[minecraft:profile={name:"Steve"}]`). |
| `update`, `view`, `click`, `bedrock` | Refresh opt-in, display gate, click handlers, and Bedrock per-item overrides. |

## Dynamic catalogs and pagination

Add a `pages` block to populate slots dynamically from a catalog one page at a time:

```hocon
title = "&8Online Players &7({page}/{pages})"
size = 54
commands = ["players"]
pages {
    catalog { type = "players", include-self = false }
    layout = [
        "#########"
        "#xxxxxxx#"
        "#xxxxxxx#"
        "#xxxxxxx#"
        "#########"
    ]
    cell = "x"
    sort = "name"
    descending = false
    item {
        material = "head:{name}"
        name = "&e{name}"
        lore = ["&7Player #{index} of {total}"]
        click.left.actions = [{ type = "open", menu = "profile", args = ["{name}"] }]
    }
    empty { material = "barrier", name = "&cNo players online" }
}
items {
    prev { material = "arrow", slot = 45, name = "&ePrevious ({page_prev})", click.any.actions = [{ type = "page", by = -1 }] }
    next { material = "arrow", slot = 53, name = "&aNext ({page_next})", click.any.actions = [{ type = "page", by = 1 }] }
}
```

### Built-in catalogs

| Type | Elements | Provided `{values}` (plus `{index}`) |
|---|---|---|
| `players` | Online players (`include-self` defaults to `true`) | `name`, `uuid` |
| `worlds` | Loaded server worlds | `name`, `environment` |
| `values` | Fixed `list` entries plus `text` split on `separator` (default `,`) | `value` |
| `range` | Integers from `from` to `to` by `step` (`descending` optional) | `value` |
| `inventory` | Viewer's inventory slots (`armor`, `empty` optional) | `slot`, `material`, `amount`, `name` |
| `menus` | Loaded menus (`include-self` defaults to `false`) | `name`, `title` |
| `entities` | Entities within `radius` (`0.5..128`, Folia-safe; optional `types`, `named-only`, `include-players`) | `type`, `name`, `uuid`, `distance`, `x`, `y`, `z`, `world` |

> [!WARNING]
> **Catalog values strip colors (`verbatim()`):** Every catalog value (`{name}`, `{value}`, etc.) is sanitized and rendered via `verbatim()`, so color codes and MiniMessage tags inside catalog values are **stripped** and never parsed as formatting. Always apply colors and styling in the item template's `name` and `lore` around the placeholder (for example `name = "&e{name}"`).

- **Placement modes**: Use exactly one of `slots = [...]`, `layout = [...]` (with `cell`, default `"x"`), or `matrix { cells = [...], templates { ... } }` (when different catalog cells need different item templates).
- **Filtering and sorting**: With `slots` or `layout`, `sort` orders elements before `item.view` filters them and slices them into pages, keeping every page except the last full.
- **Page placeholders**: `{page}`, `{pages}`, `{total}`, `{page_next}`, and `{page_prev}` work in every item and title of a paged menu (and via PlaceholderAPI as `%xmenu_page%`, `%xmenu_pages%`, `%xmenu_total%`, `%xmenu_page_next%`, `%xmenu_page_prev%`).

## Animations

An `animation` block overlays timed frames while the menu is open, running on the player's region thread:

```hocon
animation {
    loop = true
    on-start = [{ type = "sound", sound = "block.note_block.pling" }]
    frames = [
        { delay = "300ms", items.dot { material = "lime_stained_glass_pane", slot = 11, name = "&a." } }
        { delay = "300ms", clear = false, items.dot { material = "lime_stained_glass_pane", slot = 13, name = "&a.." } }
        { delay = "300ms", clear = false, items.dot { material = "lime_stained_glass_pane", slot = 15, name = "&a..." } }
    ]
}
```

- `clear = true` (default) clears previous frame overlays before drawing the frame; `clear = false` keeps them.
- Each frame supports `require` (skips the frame if false), `on-start`, and `on-end`.

## Variables and state

Store persistent or temporary state using the `variable` action or `/xvar` / `/xvarp`, and read it with PlaceholderAPI:

- `%xmenu_var_<name>%` / `%xmenu_var_<name>:<default>%` — global variable
- `%xmenu_varp_<name>%` / `%xmenu_varp_<name>:<default>%` — viewer's personal variable
- `%xmenu_vart_<name>%` / `%xmenu_varpt_<name>%` — remaining expiry duration (e.g. `1h 2m 3s`, or `0s`)

Any open menu referencing a variable placeholder redraws automatically when that variable changes.

## Activators (`open-with`)

Besides `commands`, menus can open from player actions listed in `open-with`:

```hocon
open-with = [
    { type = "item", material = "compass", click = "RIGHT", sneaking = false }
    { type = "join", delay = 40 }
    { type = "chat", text = "!shop", match = "STARTS_WITH", args = ["{message}"] }
    { type = "block", types = ["#minecraft:buttons", "lever"], at { x = 12, y = 64, z = -3, world = "spawn" } }
    { type = "entity", types = ["villager"], name = "&aShop" }
    { type = "npc", npcs = ["banker"], click = "RIGHT", args = ["{npc}"] }
    { type = "swap-hands", sneaking = true }
]
```

| Type | Trigger | Provided values |
|---|---|---|
| `item` | Left/right click with item (`material`, `name`, `model`, `click`, `sneaking`) | `{item}` |
| `join` | Player joins server (`delay` in ticks, default `20`) | — |
| `chat` | Chat message matching `text` (`EQUALS`, `EQUALS_IGNORE_CASE`, `CONTAINS`, `STARTS_WITH`, `REGEX`) | `{message}` |
| `swap-hands` | Hand-swap key (`sneaking`) | — |
| `block` | Click or step (`click = "PHYSICAL"`) on `types`/`#tags` or `at` coordinates | `{block}`, `{world}`, `{x}`, `{y}`, `{z}` |
| `entity` | Right-click entity (`types`, `name`, `sneaking`) | `{entity}`, `{entity_name}` |
| `region-enter`, `region-leave` | WorldGuard region transition (`regions`) | `{region}`, `{world}` |
| `npc` | FancyNpcs click (`npcs`, `click`, `sneaking`) | `{npc}`, `{npc_id}` |

Every activator also supports `require` (gate), `cancel` (default `true`; `false` for `join` and regions), and `args`.

## Bedrock forms (`bedrock`)

When Floodgate or Geyser-Spigot is installed, add a `bedrock { ... }` block to render a menu as a native Bedrock form (`SIMPLE`, `MODAL`, or `CUSTOM`), redirect matching devices to another menu (`menu`), or keep a chest inventory (`INVENTORY`) with clean titles and click adaptation:

```hocon
title = "<shift:-8><glyph:shop_bg>&8Shop"
size = 27
bedrock {
    mode = "SIMPLE"                     # AUTO | INVENTORY | SIMPLE | MODAL | CUSTOM
    inputs = ["TOUCH", "CONTROLLER"]    # Bedrock PC keyboard/mouse keeps the chest inventory
    title = "&8Shop"
    content = "&7Tap an item to trade"
    skip-fillers = true
    include-lore = true
    action-picker = true
}
```

- `SIMPLE` uses explicit `buttons` if defined, otherwise auto-converts visible items and paged catalog elements (skipping fillers and `bedrock.hidden = true` items).
- `MODAL` shows `confirm` and `cancel` buttons.
- `CUSTOM` displays `fields` (`label`, `input`, `toggle`, `dropdown`, `slider`, `step-slider`) and runs `on-submit` with each answer as `{id}` (and `{id}_index` for dropdowns/step sliders).

## Java 1.21.6+ dialog menus

Set `type = "dialog"` (or add a `dialog { ... }` block) to open a native Minecraft Java Edition 1.21.6+ Dialog screen with **automatic Bedrock Cumulus form mapping** and **automatic legacy Java (< 1.21.6) fallback**:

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
        { type = "text", id = "status", label = "&fStatus", initial = "%xmenu_var_status:%", placeholder = "Type a status...", max-length = 120, match = "^[A-Za-z0-9 _-]+$", invalid = "&cLetters, numbers, and spaces only." }
        { type = "boolean", id = "visible", label = "&fShow publicly", initial = true, on-true = "yes", on-false = "no" }
        { type = "number-range", id = "priority", label = "&fPriority", start = 1, end = 10, step = 1, initial = 5 }
        { type = "single-option", id = "badge", label = "&fBadge", options = [{ id = "none", display = "&7None", initial = true }, { id = "star", display = "&e★ Star" }] }
    ]
    confirm {
        label = "&aSave"
        tooltip = "&7Apply changes"
        actions = [
            { type = "variable", name = "status", scope = "PLAYER", value = "{status}" }
            { type = "message", text = "&aSaved: {status} ({visible}, {priority}, {badge})" }
        ]
    }
    cancel { label = "&cCancel" }
}
```

### Dialog kinds, body, inputs, and buttons

- **Kinds**: `NOTICE` (single `action` footer button), `CONFIRMATION` (`confirm` + `cancel`), `MULTI_ACTION` (multi-column `buttons` grid, or auto-converted from `items`/`pages` when `buttons` is empty, plus optional `exit`), `DIALOG_LIST` (child `dialogs` menu IDs in a grid), `SERVER_LINKS` (displays server links), and `AUTO` (infers kind from configured keys).
- **Body elements**: `text` (formatted paragraphs with pixel `width`) and `item` (full item stack preview with optional `description`, tooltips, and decorations).
- **Inputs**: `text` (single-line or `multiline`, optional regex `match` + `invalid` with flicker-free retry keeping values), `boolean` (checkbox with custom `on-true`/`on-false`), `number-range` (slider), and `single-option` (cycling selector binding `{id}`, `{id}_display`, and `{id}_index`).
- **Buttons**: Support server-side `actions` (with `{id}` values in scope), `view`/`require` gates, `validate` toggle, and client-side static `click` actions (`OPEN_URL`, `COPY_TO_CLIPBOARD`, `SUGGEST_COMMAND`, `RUN_COMMAND`, `SHOW_DIALOG`).

### Automatic Bedrock mapping and legacy Java fallbacks

- **Bedrock (`dialog.bedrock-mapping`, default `true`)**: When no explicit `bedrock` section is set on the menu, Bedrock players automatically receive a native Cumulus form—`CustomForm` if `inputs` exist (adding an Action dropdown for multi-button `MULTI_ACTION` dialogs), `ModalForm` for `CONFIRMATION` without inputs, and `SimpleForm` for `NOTICE`, `MULTI_ACTION`, `DIALOG_LIST`, and `SERVER_LINKS`. Defining `bedrock { ... }` on the menu overrides automatic mapping.
- **Legacy Java (< 1.21.6 via ViaVersion)**: Controlled by `dialog.fallback` (`AUTO`, `INVENTORY`, `ANVIL`, `CHAT`, `MENU`) and `dialog.fallback-menu`. In `AUTO` mode, XaliMenu opens:
  1. `fallback-menu`, if configured;
  2. the menu's own `items` inventory, if defined;
  3. an anvil prompt for single-text-input dialogs; or
  4. an auto-generated interactive chest GUI with toggle dyes, stepping sliders, cycling option compasses, anvil text editors, and clickable footer buttons.
