# Menu Format

XaliMenu menus are [HOCON](https://github.com/lightbend/config/blob/main/HOCON.md) (`.conf`) files under `plugins/XaliMenu/menus/` or plugin-registered menu folders. Keys use **kebab-case** (`max-stack-size`, `on-open`, `shift-left`) and enums use **UPPER_CASE** (`PLAYER`, `SURVIVAL`, `CONFIRMATION`).

> [!NOTE]
> XaliMenu uses its own schema (`net.xalitoria.menu.model`) and is not syntax-compatible with AbstractMenus' HOCON. For an auto-generated reference of every key, type, default, and numeric range, see [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md).

## Schema validation and shorthand

Every menu file is validated at startup, on `/xmenu reload`, and on `/xmenu validate`:

- **Unknown keys** (such as `max_stack_size`) log a warning with a `"did you mean ...?"` suggestion; the menu still loads.
- **Invalid definitions** (missing required keys, wrong types, unknown action/condition/catalog/activator types, invalid values) refuse the file and report every issue with its path and line number.
- **Shorthand forms**: Single values are accepted where lists are expected (`slots = 5`, `lore = "One line"`, `actions = { type = close }`), enums accept any case (`rarity = epic`), and numbers or booleans accept quoted text (`slot = "3"`).

## Namespaces

A `.conf` file directly inside `plugins/XaliMenu/menus/` is addressed by its filename without `.conf` (`menus/shop.conf` → `shop`). Subfolders create namespaces:

- `plugins/XaliMenu/menus/shop/food.conf` → `shop:food`
- `plugins/XaliMenu/menus/shop/deeper/more.conf` → `shop/deeper:more`
- `plugins/XaliCrates/menus/history.conf` (plugin-registered) → `xalicrates:history`

Files and folders starting with `.` and non-`.conf` files are ignored. A bare name resolves unambiguously when only one namespace defines it, and a root menu always wins its own name. If two sources claim the same namespace, XaliMenu disambiguates both by their path relative to `plugins/` (e.g. `XaliCrates/menus:history`).

## Menu metadata and basic structure

Top-level keys configure the window, command bindings, open gate, and lifecycle hooks; `items` defines the contents.

**File:** `plugins/XaliMenu/menus/jobs.conf`
```hocon
title = "&8Jobs"
size = 27
type = "chest"                          # chest | dialog | hopper | dispenser | dropper | ...
commands = ["jobs", "jobs browse"]
register = true                         # false intercepts commands without Brigadier registration
args = ["category", "note..."]          # trailing '...' captures the rest of the command line
args-usage = "<category> [note...]"
complete {
    category = ["mining", "farming"]    # also accepts "@players", "@worlds", "@plugin:name"
}
refresh = "5s"                          # redraws `update = true` items every 5 seconds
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

Titles support `&` codes, `&#RRGGBB`, CMI gradients, MiniMessage, PlaceholderAPI, `{arg}` values, and page placeholders. Plain or legacy titles update live on page turn or refresh. Titles using custom resource-pack fonts (such as `<white><shift:-18><glyph:shop_bg></white>` with Nexo or ItemsAdder) render as an Adventure component on Java, while Bedrock uses `bedrock.title` or automatically strips Private Use Area glyphs.

## Layouts, slots, and matrices

### `slot`, `slots`, and `priority`

Items declare `slot` (0-based integer from top-left) and/or `slots` (list of integers). When multiple items claim the same slot, XaliMenu evaluates them in ascending `priority` order (default `0`, ties broken by item name) and renders the first whose `view` gate passes.

### Global `matrix`

A `matrix` lays out the menu as a character grid (up to 9 characters per row) mapped to item names in `items`. Quote characters with special meaning in HOCON (such as `"#"`):

**File:** `plugins/XaliMenu/menus/confirm.conf`
```hocon
title = "&8Confirm"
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

Unmapped characters stay blank; short rows are padded with blanks.

### Player inventory overlays (`inventory-slots`)

With **PacketEvents** (preferred) or **ProtocolLib** installed, `inventory-slots` draws items into the viewer's own inventory (`0–8` hotbar, `9–35` storage rows):

**File:** `plugins/XaliMenu/menus/overlay.conf` (snippet)
```hocon
items {
    filler { material = "gray_stained_glass_pane", name = " ", slots = [0, 8], inventory-slots = [0, 1, 2, 3, 4, 5, 6, 7] }
    back { material = "arrow", inventory-slots = [8], name = "&eBack", click.any.actions = [{ type = "open", menu = "main" }] }
}
```

Overlays exist only in client packets; the player's real inventory is never modified.

### Item deposit slots (`accept`)

An `accept` slot lets players deposit matching items by clicking with an item on the cursor or shift-clicking from their inventory. Use `material = "air"` for an empty slot. Deposit slots cannot be combined with `inventory-slots` in the same menu.

**File:** `plugins/XaliMenu/menus/sell.conf` (snippet)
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

XaliMenu validates the item server-side and **removes it before `then` runs**. If an action in `then` aborts (such as `take-item` or `give-item` with `overflow = "ABORT"`), the deposited item is returned automatically. Place checks and charges before rewards. `{item}` and `{amount}` are available in `then`.

## Item properties and item sources

### Item sources

`material` accepts vanilla item keys (`diamond_sword`) or prefixed sources (placeholders supported):

| Prefix | Source |
|---|---|
| `head:<player>` | Player head via online player skin, SkinsRestorer, or Mojang (off-thread). |
| `texture:<base64>` | Player head with a base64 texture payload. |
| `hdb:<id>` | HeadDatabase item (`head:hdb:<id>` and `skull = "hdb:<id>"` also work). |
| `nexo:<id>` | Nexo custom item. |
| `itemsadder:<ns>:<id>` / `ia:<ns>:<id>` | ItemsAdder custom item (Paper only). |
| `<prefix>:<id>` | Custom `ItemSource` registered by an addon or extension. |

Unresolvable IDs render as a barrier and log one warning. Custom item sources preserve their stack size unless `amount` is set to something other than `1`.

**File:** `plugins/XaliMenu/menus/profile.conf` (snippet)
```hocon
items {
    avatar {
        material = "head:{player_name}", slot = 11
        name = "&d{player_name}"
        lore = ["&7Level: &f%player_level%"]
        glow = "%player_is_op%"
    }
    badge {
        material = "nexo:vip_crown", slot = 15
        name = "&6VIP Crown"
        hide-tooltip = false
    }
}
```

### Dynamic numbers and switches

`amount`, `model`, `damage`, `max-stack-size`, `unbreakable`, `glow`, and `hide-tooltip` accept either literal values (`amount = 3`, `glow = true`) or placeholder text (`amount = "%player_level%"`, `glow = "%player_is_op%"`, accepting `true`/`false`/`yes`/`no`/`on`/`off`/`1`/`0`).

### Common and 1.21+ item properties

| Key | Purpose |
|---|---|
| `skull` | Player name, `textures.minecraft.net` URL, or base64 texture on `player_head` (placeholders supported). |
| `name`, `item-name`, `lore` | Display name (`name` overrides `item-name`, which stays non-italic) and lore lines. |
| `amount`, `max-stack-size`, `damage`, `unbreakable` | Stack size (`1..99`), max stack (`1..99`), durability damage, and unbreakable flag. |
| `enchants`, `stored-enchants`, `glow` | Enchantments, enchanted-book stored enchantments, and glint override (`true` forces, `false` hides). |
| `rarity`, `hide`, `hide-tooltip`, `tooltip-style` | Rarity (`COMMON`, `UNCOMMON`, `RARE`, `EPIC`), hidden data components, tooltip suppression, and custom resource-pack tooltip style. |
| `model`, `item-model` | Numeric `custom_model_data` or namespaced `item_model` key (`mypack:crown`). |
| `color`, `banner`, `base-color` | Leather hex color (`#rrggbb`), banner/shield layers (`color`, `pattern`), and shield `base-color`. |
| `potion`, `potion-type` | Custom potion effects (`type`, `duration` in ticks, `amplifier`) and base potion type (`strong_healing`). |
| `trim`, `equippable` | Armor trim (`pattern`, `material`) and custom equippable slot/model/overlay. |
| `food`, `tool`, `attributes` | Food stats (`nutrition`, `saturation`, `always-edible`), mining `tool` rules, and attribute modifiers. |
| `book`, `firework`, `fish` | Written book pages/title/author, firework bursts, and tropical fish bucket variants. |
| `nbt` | Raw custom data SNBT (`{menu:"jobs"}`) or bracketed item components (`[minecraft:profile={name:"Steve"}]`). |
| `update`, `view`, `click`, `bedrock` | Refresh opt-in, display gate, click handlers, and Bedrock per-item overrides. |

## Dynamic catalogs and pagination

A `pages` block fills designated slots from a catalog, one page at a time. In the example below, `catalog` lists online players, `layout` + `cell = "x"` defines the fill area, `sort` orders entries before slicing pages, `item` provides the slot template, and static `prev`/`next` items turn pages:

**File:** `plugins/XaliMenu/menus/players.conf`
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
> **Catalog values strip colors (`verbatim()`):** Color codes and MiniMessage tags inside catalog values (`{name}`, `{value}`, etc.) are stripped so player-controlled text cannot inject formatting. Apply styling in the `item` template around the placeholder (for example `name = "&e{name}"`).

- **Placement modes**: Use one of `slots = [...]`, `layout = [...]` (with `cell`, default `"x"`), or `matrix { cells = [...], templates { ... } }` (for per-cell item templates).
- **Filtering and sorting**: With `slots` or `layout`, `sort` runs before `item.view` filters entries and slices pages, keeping every page except the last full.
- **Page placeholders**: `{page}`, `{pages}`, `{total}`, `{page_next}`, and `{page_prev}` work in titles and items (and via PlaceholderAPI as `%xmenu_page%`, `%xmenu_pages%`, `%xmenu_total%`, `%xmenu_page_next%`, `%xmenu_page_prev%`).

## Animations

An `animation` block overlays timed frames on the viewer's region thread while the menu is open:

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

- `clear = true` (default) clears previous frame overlays before drawing the next frame; `clear = false` keeps them.
- Each frame accepts `require` (skips the frame when false), `on-start`, and `on-end`.

## Variables and state

Store persistent or temporary values using the `variable` action or `/xvar` / `/xvarp`, and read them via PlaceholderAPI:

- `%xmenu_var_<name>%` / `%xmenu_var_<name>:<default>%` — global variable
- `%xmenu_varp_<name>%` / `%xmenu_varp_<name>:<default>%` — viewer's personal variable
- `%xmenu_vart_<name>%` / `%xmenu_varpt_<name>%` — remaining expiry duration (e.g. `1h 2m 3s`, or `0s`)

Open menus displaying a variable placeholder redraw automatically when that variable changes.

## Activators (`open-with`)

Menus can open from player triggers in `open-with` in addition to `commands`:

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

Every activator supports `require` (gate), `cancel` (default `true`; `false` for `join` and regions), and `args`.

## Bedrock forms (`bedrock`)

With Floodgate or Geyser-Spigot installed, a `bedrock { ... }` block renders a native Bedrock form (`SIMPLE`, `MODAL`, or `CUSTOM`), redirects matching devices to another menu (`menu`), or keeps a chest inventory (`INVENTORY`) with clean titles:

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

- `SIMPLE` uses explicit `buttons` when defined, or auto-converts visible items and paged catalog entries (skipping fillers and `bedrock.hidden = true` items).
- `MODAL` displays `confirm` and `cancel` buttons.
- `CUSTOM` displays `fields` (`label`, `input`, `toggle`, `dropdown`, `slider`, `step-slider`) and passes each value to `on-submit` as `{id}` (plus `{id}_index` for dropdowns and step sliders).

## Java 1.21.6+ dialog menus

Setting `type = "dialog"` opens a native Java 1.21.6+ dialog screen. One file serves Java 1.21.6+ natively, maps automatically to Bedrock Cumulus forms, and falls back on older Java clients (< 1.21.6 via ViaVersion).

In the example below, `body` displays instructions and an item preview, `inputs` defines four form controls whose answers bind to `{status}`, `{visible}`, `{priority}`, and `{badge}`, and `confirm` saves the result to a player variable:

**File:** `plugins/XaliMenu/menus/status.conf`
```hocon
title = "&dChange Status"
type = "dialog"
commands = ["status"]

dialog {
    kind = "CONFIRMATION"               # AUTO | NOTICE | CONFIRMATION | MULTI_ACTION | DIALOG_LIST | SERVER_LINKS
    can-close-with-escape = true
    after-action = "WAIT_FOR_RESPONSE"  # CLOSE | NONE | WAIT_FOR_RESPONSE
    bedrock-mapping = true              # Auto-maps to a Bedrock CustomForm when `bedrock {}` is omitted
    fallback = "AUTO"                   # AUTO | INVENTORY | ANVIL | CHAT | MENU (for Java < 1.21.6)
    body = [
        { type = "text", text = "&7Update your profile status below." }
        { type = "item", item { material = "name_tag", name = "&eCurrent Status" }, description = "&7%xmenu_varp_status:None%" }
    ]
    inputs = [
        { type = "text", id = "status", label = "&fStatus", initial = "%xmenu_varp_status:%", placeholder = "Type a status...", max-length = 120, match = "^[A-Za-z0-9 _-]+$", invalid = "&cLetters, numbers, and spaces only." }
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

- **Kinds**: `NOTICE` (single `action` footer button), `CONFIRMATION` (`confirm` + `cancel`), `MULTI_ACTION` (multi-column `buttons` grid, or auto-converted from `items`/`pages` when `buttons` is empty, plus optional `exit`), `DIALOG_LIST` (grid of child `dialogs` menu IDs), `SERVER_LINKS` (server links screen), and `AUTO` (infers kind from configured keys).
- **Body elements**: `text` (formatted paragraphs with pixel `width`) and `item` (item preview with optional `description`, tooltips, and decorations).
- **Inputs**: `text` (single-line or `multiline`; regex `match` + `invalid` retries without losing values), `boolean` (checkbox with custom `on-true`/`on-false`), `number-range` (slider), and `single-option` (cycling selector binding `{id}`, `{id}_display`, and `{id}_index`).
- **Buttons**: Run server-side `actions` (with `{id}` values in scope), support `view`/`require` gates and `validate`, and support client-side static `click` actions (`OPEN_URL`, `COPY_TO_CLIPBOARD`, `SUGGEST_COMMAND`, `RUN_COMMAND`, `SHOW_DIALOG`).

### Automatic Bedrock mapping and legacy Java fallbacks

- **Bedrock (`dialog.bedrock-mapping`, default `true`)**: When no `bedrock { ... }` block is set, Bedrock players receive a native Cumulus form—`CustomForm` if `inputs` exist (adding an Action dropdown for multi-button `MULTI_ACTION` dialogs), `ModalForm` for `CONFIRMATION` without inputs, and `SimpleForm` for `NOTICE`, `MULTI_ACTION`, `DIALOG_LIST`, and `SERVER_LINKS`. Defining `bedrock { ... }` overrides automatic mapping.
- **Legacy Java (< 1.21.6 via ViaVersion)**: Controlled by `dialog.fallback` (`AUTO`, `INVENTORY`, `ANVIL`, `CHAT`, `MENU`) and `dialog.fallback-menu`. In `AUTO` mode, XaliMenu selects the first available option:
  1. `fallback-menu`, if configured;
  2. the menu's own `items` inventory, if defined;
  3. an anvil prompt for single-text-input dialogs; or
  4. an auto-generated chest GUI with toggle dyes, stepping sliders, cycling option compasses, anvil text editors, and footer buttons.
