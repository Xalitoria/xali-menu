# Menu Format

XaliMenu menus are saved as `.conf` files using [HOCON](https://github.com/lightbend/config/blob/main/HOCON.md) — a friendly config format similar to JSON, with comments and less punctuation — inside `plugins/XaliMenu/menus/` or plugin menu folders. Keys use **kebab-case** (lowercase words joined by hyphens, like `max-stack-size`, `on-open`, `shift-left`). Fixed choices are shown in **UPPER_CASE** by convention (`PLAYER`, `SURVIVAL`, `CONFIRMATION`), though any letter case works.

> [!TIP]
> Moving from DeluxeMenus? Run `/xmenu import deluxemenus` to convert your menus automatically. For an auto-generated list of every key, type, default, and allowed range, see [REFERENCE.md](https://github.com/Xalitoria/xali-menu/blob/main/REFERENCE.md).

## Validation and Shorthand

XaliMenu checks every menu file on startup, `/xmenu reload`, and `/xmenu validate`:

- **Unknown keys** (like `max_stack_size`) log a warning with a `"did you mean ...?"` hint and still load the menu.
- **Out-of-range numbers** (like `amount = 200` or `slot = 99`) log a warning, and only refuse the menu if a layout or action cannot be built from them.
- **Invalid values** (missing required keys, wrong types, or unknown action, condition, catalog, or trigger names) refuse the file and print every error with its exact path and line number.
- **Helpful shorthand**: You can write a single value where a list is expected (`slots = 5`, `lore = "One line"`, `actions = { type = close }`), use any letter case for fixed choices (`rarity = epic`), and quote numbers or booleans (`slot = "3"`).

## Namespaces

A `.conf` file directly inside `plugins/XaliMenu/menus/` uses its filename without `.conf` (`menus/shop.conf` -> `shop`). Subfolders add a namespace prefix:

- `plugins/XaliMenu/menus/shop/food.conf` -> `shop:food`
- `plugins/XaliMenu/menus/shop/deeper/more.conf` -> `shop/deeper:more`
- `plugins/XaliCrates/menus/history.conf` (shipped by a plugin) -> `xalicrates:history`

Hidden files starting with `.` and non-`.conf` files are ignored. You can omit the namespace when only one menu has that name, and a file in the root `menus/` folder always wins its own name. If two sources claim the same namespace, XaliMenu labels both by their folder path under `plugins/` (for example `XaliCrates/menus:history`).

## Menu Setup and Basic Structure

Top-level keys control the window, commands, open checks, and open/close actions. `items` holds the buttons inside the window.

**File:** `plugins/XaliMenu/menus/jobs.conf`
```hocon
title = "&8Jobs"                        # Window title
size = 27                               # Number of slots (multiple of 9, up to 54)
type = "CHEST"                          # CHEST | DIALOG | HOPPER | DISPENSER | DROPPER | ...
commands = ["jobmenu", "jobmenu browse"] # Commands that open this menu (won't hijack /jobs!)
register = true                         # Set false to listen for commands without registering them
args = ["category", "note..."]          # Both args required; trailing '...' grabs all remaining words
args-usage = "<category> <note...>"
complete {
    category = ["mining", "farming"]    # Also accepts "@players", "@worlds", "@plugin:name"
}
refresh = "5s"                          # Rebuilds `update = true` items every 5 seconds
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

> [!NOTE]
> **Ticks vs. durations**: Minecraft runs at **20 ticks per second**. Some keys (like `join` `delay`, `delay` actions, and `title` timings) take a plain number of **ticks** (`40` = 2 seconds). Other keys (like `refresh`, `cooldown`, and animation `delay`) accept **duration text** like `"300ms"`, `"5s"`, `"2m"`, or `"24h"`.

### Dynamic Titles and Resource-Pack Fonts

Titles support `&` codes, `&#RRGGBB`, CMI gradients, MiniMessage, PlaceholderAPI, `{arg}` values, and page placeholders. Titles update automatically on page turns and refreshes. Titles with custom resource-pack textures (like `<white><shift:-18><glyph:shop_bg></white>` in Nexo or ItemsAdder) display on Java, while Bedrock uses `bedrock.title` or strips custom glyphs automatically.

## Layouts, Slots, and Matrices

### `slot`, `slots`, and `priority`

Slots start at **0** in the top-left corner (so a 27-slot chest uses `0` through `26`). Place an item in one `slot` or a list of `slots`. When two items share a slot, XaliMenu checks them from lowest `priority` upward (default `0`, ties broken alphabetically) and shows the first item whose `view` check passes.

### Global `matrix`

A `matrix` draws your menu as a text grid (up to 9 characters per row) and maps each symbol to an item name in `items`. Quote `#` so HOCON does not read it as a comment:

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
    ok {
        material = "lime_wool"
        name = "&aConfirm"
        click.any.actions = [
            { type = "message", text = "&aConfirmed!" }
            { type = "close" }
        ]
    }
    extra { material = "stone", name = "&7Extra" }
    close { material = "barrier", name = "&cClose", click.any.actions = [{ type = "close" }] }
}
```

**What players see:**

```text
+-----------------------------------+
| Confirm                           |
| # # # # # # # # #                 |
| # . . o . . . x #                 |
| # # # # c # # # #                 |
+-----------------------------------+
```

Unmapped symbols stay empty, and shorter rows are padded with empty slots.

### Player Inventory Overlays (`inventory-slots`)

With **PacketEvents** (preferred) or **ProtocolLib** installed, `inventory-slots` displays menu buttons inside the player's own inventory (`0–8` hotbar, `9–35` storage rows):

**File:** `plugins/XaliMenu/menus/overlay.conf`
```hocon
title = "&8Overlay Example"
size = 27
items {
    filler { material = "gray_stained_glass_pane", name = " ", slots = [0, 8], inventory-slots = [0, 1, 2, 3, 4, 5, 6, 7] }
    back { material = "arrow", inventory-slots = [8], name = "&eBack", click.any.actions = [{ type = "open", menu = "main" }] }
}
```

Overlays are visual only — the player's real items are never changed or lost.

### Item Deposit Slots (`accept`)

An `accept` slot lets players hand in items by clicking with an item on their cursor or shift-clicking from their inventory. Use `material = "air"` for an empty drop slot. You cannot mix `accept` slots and `inventory-slots` in the same menu.

**File:** `plugins/XaliMenu/menus/sell.conf`
```hocon
title = "&8Sell Diamonds"
size = 27
items {
    deposit {
        material = "air"
        slot = 13
        accept {
            material = "diamond"
            amount = 2
            then = [
                { type = "money", amount = "500" }
                { type = "message", text = "&aSold {amount}x {item}!" }
            ]
            reject = [{ type = "message", text = "&cPlace at least 2 diamonds here." }]
        }
    }
}
```

XaliMenu verifies the item and **takes it before running `then`**. If an early check or action aborts **before** anything changes the player's account or world (for example, an early `take-item` fails), the deposited item goes back to the player. Once a real reward or state change runs — called a **committing action** (such as paying `money`, `give-item`, `console`, `variable`, or an addon action) — the item stays taken so a later failure cannot duplicate items. `{item}` and `{amount}` are available inside `then`.

## Item Sources and Properties

### Item Sources

`material` accepts any vanilla item key (`diamond_sword`) or prefixed custom item source (placeholders work too):

| Prefix | Source |
|---|---|
| `head:<player>` | Player head using the online player's skin, SkinsRestorer, or Mojang (fetched in the background). |
| `texture:<base64>` | Player head with a base64 texture string. |
| `hdb:<id>` | HeadDatabase item (`head:hdb:<id>` and `skull = "hdb:<id>"` also work). |
| `nexo:<id>` | Nexo custom item. |
| `itemsadder:<ns>:<id>` / `ia:<ns>:<id>` | ItemsAdder custom item (Paper only). |
| `<prefix>:<id>` | Custom item source added by an addon or extension. |

Missing custom IDs display as a barrier and log one warning. Custom items keep their default stack size unless you set `amount` to something other than `1`.

**File:** `plugins/XaliMenu/menus/profile.conf`
```hocon
title = "&8Profile: {target}"
size = 27
args = ["target"]                       # Passed from players.conf or /xmenu open profile Steve Alex
items {
    avatar {
        material = "head:{target}"      # Shows the target player's head
        slot = 11
        name = "&d{target}"
        lore = ["&7Your level: &f%player_level%"]
        glow = "%player_is_op%"
    }
    badge {
        material = "nexo:vip_crown"
        slot = 15
        name = "&6VIP Crown"
        hide-tooltip = false
    }
}
```

> [!NOTE]
> `{target}` holds the player name passed into `args`, while PlaceholderAPI placeholders like `%player_level%` and `%player_is_op%` always belong to the **viewer** (the player looking at the menu).

### Dynamic Numbers and Toggles

`amount`, `model`, `damage`, `max-stack-size`, `unbreakable`, `glow`, and `hide-tooltip` accept fixed values (`amount = 3`, `glow = true`) or placeholders (`amount = "%player_level%"`, `glow = "%player_is_op%"`, supporting `true`/`false`/`yes`/`no`/`on`/`off`/`1`/`0`).

### Display and Stack Properties

| Key | Purpose |
|---|---|
| `name`, `item-name`, `lore` | Display name (`name` overrides `item-name`, which stays non-italic) and lore lines. |
| `amount`, `max-stack-size` | Stack size (`1..99`) and max stack size (`1..99`). |
| `damage`, `unbreakable` | Durability damage taken and unbreakable flag. |
| `rarity` | Name rarity color (`COMMON`, `UNCOMMON`, `RARE`, `EPIC`). |
| `hide`, `hide-tooltip`, `tooltip-style` | Hide specific tooltip lines, hide the whole tooltip, or apply a custom resource-pack tooltip frame. |

### Appearance and Effects Properties

| Key | Purpose |
|---|---|
| `skull` | Player name, `textures.minecraft.net` URL, or base64 texture on a `player_head`. |
| `enchants`, `stored-enchants`, `glow` | Enchantments, enchanted-book enchantments, and enchantment glint override (`true` forces glint, `false` hides it). |
| `model`, `item-model` | Numeric `custom_model_data` or namespaced 1.21+ `item_model` key (`mypack:crown`). |
| `color`, `banner`, `base-color` | Leather hex color (`#rrggbb`), banner/shield pattern layers (`color`, `pattern`), and shield `base-color`. |
| `potion`, `potion-type` | Custom potion effects (`type`, `duration` in ticks, `amplifier`) and base potion type (`strong_healing`). |

### Equipment and Special Item Properties

| Key | Purpose |
|---|---|
| `trim`, `equippable` | Armor trim (`pattern`, `material`) and custom wearable slot, model, and overlay. |
| `food`, `tool`, `attributes` | Edible food stats (`nutrition`, `saturation`, `always-edible`), mining `tool` rules, and attribute modifiers. |
| `book`, `firework`, `fish` | Written book pages/title/author, firework bursts, and tropical fish bucket variants. |
| `nbt` | Raw custom data (`{menu:"jobs"}`) or bracketed item components (`[minecraft:profile={name:"Steve"}]`). |

### Behavior Properties

| Key | Purpose |
|---|---|
| `update` | Set `true` so this item rebuilds when the menu's `refresh` timer ticks. |
| `view` | Gate controlling whether this item is shown. |
| `click` | Click handlers (`left`, `right`, `shift-left`, `shift-right`, `middle`, `any`). |
| `bedrock` | Per-item Bedrock overrides (such as `hidden = true` or button labels). |

### Modern 1.21+ Item Properties Recipe

Combine `item-model`, `tooltip-style`, `rarity`, `trim`, `food`, and `hide-tooltip` directly in your menu items:

**File:** `plugins/XaliMenu/menus/showcase.conf`
```hocon
title = "&8Special Rewards"
size = 27
items {
    spacer {
        material = "gray_stained_glass_pane"
        slots = [0, 8, 18, 26]
        hide-tooltip = true                   # Hides the hover box completely
    }
    royal-chestplate {
        material = "netherite_chestplate"
        slot = 11
        name = "&dRoyal Guard Chestplate"
        rarity = "EPIC"
        tooltip-style = "mypack:royal"        # Custom resource-pack tooltip frame
        trim { pattern = "silence", material = "amethyst" }
        unbreakable = true
    }
    magic-apple {
        material = "apple"
        slot = 15
        name = "&6Crystal Apple"
        item-model = "mypack:crystal_apple"   # 1.21+ namespaced item model
        food { nutrition = 8, saturation = 12, always-edible = true }
    }
}
```

## Dynamic Catalogs and Pagination

A `pages` block fills a section of slots from a live list (a catalog), one page at a time:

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

### Multi-Template Grids (`pages.matrix`)

Use `pages.matrix` when different symbols in a paged layout need different item styles (such as highlighting the first entry differently from the rest):

**File:** `plugins/XaliMenu/menus/featured-worlds.conf`
```hocon
title = "&8Worlds &7({page}/{pages})"
size = 27
pages {
    catalog { type = "worlds" }
    matrix {
        cells = [
            "........."
            "..f.w.w.."
            "........."
        ]
        templates {
            f {
                material = "nether_star"
                name = "&6★ Featured: {name}"
                lore = ["&7Environment: &f{environment}"]
            }
            w {
                material = "grass_block"
                name = "&a{name}"
                lore = ["&7Environment: &f{environment}"]
            }
        }
    }
}
```

### Built-In Catalogs

| Type | What It Lists | Placeholders (plus `{index}`) |
|---|---|---|
| `players` | Online players (`include-self` defaults to `true`) | `{name}`, `{uuid}` |
| `worlds` | Loaded server worlds | `{name}`, `{environment}` |
| `values` | Fixed `list` entries plus `text` split on `separator` (default `,`) | `{value}` |
| `range` | Numbers from `from` to `to` by `step` (optional `descending`) | `{value}` |
| `inventory` | Viewer's inventory slots (optional `armor`, `empty`) | `{slot}`, `{material}`, `{amount}`, `{name}` |
| `menus` | Loaded menus (`include-self` defaults to `false`) | `{name}`, `{title}` |
| `entities` | Entities within `radius` (`0.5..128`, Folia-safe; optional `types`, `named-only`, `include-players`) | `{type}`, `{name}`, `{uuid}`, `{distance}`, `{x}`, `{y}`, `{z}`, `{world}` |

> [!WARNING]
> **Catalog values strip colors automatically:** Color codes and MiniMessage tags inside catalog values (like `{name}` or `{value}`) are removed so player-controlled names cannot inject fake colors or click commands. Put colors in your `item` template around the placeholder instead (like `name = "&e{name}"`).

- **Placement modes**: Use one of `slots = [...]`, `layout = [...]` (with `cell`, default `"x"`), or `matrix { cells = [...], templates { ... } }`.
- **Sorting and filtering**: With `slots` or `layout`, `sort` runs before `item.view` filters entries and splits pages, so every page except the last stays full.
- **Page placeholders**: `{page}`, `{pages}`, `{total}`, `{page_next}`, and `{page_prev}` work in titles and items (and in PlaceholderAPI as `%xmenu_page%`, `%xmenu_pages%`, `%xmenu_total%`, `%xmenu_page_next%`, `%xmenu_page_prev%`).

## Animations

An `animation` block swaps timed overlay frames while the menu is open:

**File:** `plugins/XaliMenu/menus/loading.conf`
```hocon
title = "&8Loading..."
size = 27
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

- `clear = true` (default) clears the previous frame before drawing the next; `clear = false` keeps previous frame items on screen.
- Each frame also supports `require` (skips the frame if false), `on-start`, and `on-end`.

## Variables and State

Store saved or temporary values with the `variable` action or `/xvar` / `/xvarp`, then show them using PlaceholderAPI:

- `%xmenu_var_<name>%` / `%xmenu_var_<name>:<default>%` — global variable
- `%xmenu_varp_<name>%` / `%xmenu_varp_<name>:<default>%` — viewer's personal variable
- `%xmenu_vart_<name>%` / `%xmenu_vart_<name>:<default>%` — remaining global timer (for example `1h 2m 3s`, or `0s` / `<default>` when expired)
- `%xmenu_varpt_<name>%` / `%xmenu_varpt_<name>:<default>%` — remaining personal timer for the viewer

Open menus displaying a variable placeholder redraw automatically when that variable changes.

## Activators (`open-with`)

In addition to `commands`, menus can open from player triggers in `open-with`:

**File:** `plugins/XaliMenu/menus/triggers.conf`
```hocon
title = "&8Shop"
size = 27
open-with = [
    { type = "item", material = "compass", click = "RIGHT", sneaking = false }
    { type = "join", delay = 40 }
    { type = "chat", text = "!shop", match = "STARTS_WITH", args = ["{message}"] }
    { type = "block", types = ["#minecraft:buttons", "lever"], at { x = 12, y = 64, z = -3, world = "spawn" } }
    { type = "entity", types = ["villager"], name = "&aShop" }
    { type = "npc", npcs = ["banker"], click = "RIGHT", args = ["{npc}"] }
    { type = "swap-hands", sneaking = true }
]
items {
    sample {
        material = "emerald"
        slot = 13
        name = "&aShop Item"
        lore = ["&7Replace this with your shop buttons!"]
        click.any.actions = [{ type = "message", text = "&aYou opened the shop!" }]
    }
}
```

| Type | Trigger | Placeholders |
|---|---|---|
| `item` | Left or right click with an item (`material`, `name`, `model`, `click`, `sneaking`) | `{item}` |
| `join` | Player joins the server (`delay` in ticks, default `20` = 1 second) | — |
| `chat` | Chat message matching `text` (`EQUALS`, `EQUALS_IGNORE_CASE`, `CONTAINS`, `STARTS_WITH`, `REGEX`) | `{message}` |
| `swap-hands` | Hand-swap key (`sneaking`) | — |
| `block` | Click or step (`click = "PHYSICAL"`) on `types`/`#tags` or `at` coordinates | `{block}`, `{world}`, `{x}`, `{y}`, `{z}` |
| `entity` | Right-click an entity (`types`, `name`, `sneaking`) | `{entity}`, `{entity_name}` |
| `region-enter`, `region-leave` | Enter or leave a WorldGuard region (`regions`) | `{region}`, `{world}` |
| `npc` | Click a FancyNpcs NPC (`npcs`, `click`, `sneaking`) | `{npc}`, `{npc_id}` |

Every trigger supports `require` (check), `cancel` (default `true`; `false` for `join` and regions), and `args`.

## Bedrock Forms (`bedrock`)

With Floodgate or Geyser-Spigot installed, a `bedrock { ... }` block shows a native Bedrock form (`SIMPLE`, `MODAL`, or `CUSTOM`). It can also redirect matching devices to another menu (`menu`), or keep a chest menu (`INVENTORY`) with clean titles:

**File:** `plugins/XaliMenu/menus/shop-bedrock.conf`
```hocon
title = "<shift:-8><glyph:shop_bg>&8Shop"
size = 27
bedrock {
    mode = "SIMPLE"                     # AUTO | INVENTORY | SIMPLE | MODAL | CUSTOM
    inputs = ["TOUCH", "CONTROLLER"]    # Bedrock PC keyboard/mouse keeps the chest menu
    title = "&8Shop"
    content = "&7Tap an item to trade"
    skip-fillers = true
    include-lore = true
    action-picker = true
}
items {
    apple {
        material = "apple"
        slot = 13
        name = "&aFresh Apple"
        lore = ["&7Click to grab a snack."]
        click.any.actions = [{ type = "message", text = "&aYou picked Fresh Apple!" }]
    }
}
```

- `SIMPLE` uses your `buttons` list if set, or converts visible items and paged catalog entries automatically (skipping fillers and `bedrock.hidden = true` items).
- `MODAL` shows `confirm` and `cancel` buttons.
- `CUSTOM` shows interactive form `fields` (`label`, `input`, `toggle`, `dropdown`, `slider`, `step-slider`). Answers go into `on-submit` using each field's `id` (for example `{rating}`, `{topic}`, and `{topic_index}` for the 0-based position chosen in the `topic` dropdown).

### Bedrock `CUSTOM` Form Recipe

**File:** `plugins/XaliMenu/menus/feedback.conf`
```hocon
title = "&8Server Feedback"
commands = ["feedback"]
bedrock {
    mode = "CUSTOM"
    title = "&8Server Feedback"
    fields = [
        { type = "label", text = "&7Tell us how we are doing!" }
        { type = "slider", id = "rating", text = "Rating (1-5)", min = 1, max = 5, step = 1, default = 5 }
        { type = "dropdown", id = "topic", text = "Category", options = ["Gameplay", "Lag", "Shop", "Other"] }
        { type = "input", id = "note", text = "Comments", placeholder = "Write a short note..." }
        { type = "toggle", id = "reply", text = "Request a staff reply", default = false }
    ]
    on-submit = [
        { type = "log", text = "Feedback from {player_name}: {rating}/5 [{topic}] reply={reply} - {note}" }
        { type = "message", text = "&aThanks for your {rating}/5 feedback on {topic}!" }
    ]
}
```

> [!NOTE]
> The `bedrock { ... }` block above only applies to **Bedrock** players. Java Edition players who run `/feedback` see an empty chest unless you also add `items { ... }` — or build the form with `type = "DIALOG"` below so Java and Bedrock players both get a native form from one file.

## Minecraft Java Edition 1.21.6+ Dialog Menus

Setting `type = "DIALOG"` opens a native Minecraft Java Edition `1.21.6+` pop-up screen. One file works natively on Java `1.21.6+`, maps automatically to Bedrock forms, and falls back smoothly on older Java clients (`< 1.21.6` via ViaVersion).

**File:** `plugins/XaliMenu/menus/status.conf`
```hocon
title = "&dChange Status"
type = "DIALOG"
commands = ["status"]

dialog {
    kind = "CONFIRMATION"               # AUTO | NOTICE | CONFIRMATION | MULTI_ACTION | DIALOG_LIST | SERVER_LINKS
    can-close-with-escape = true
    after-action = "WAIT_FOR_RESPONSE"  # CLOSE | NONE | WAIT_FOR_RESPONSE
    bedrock-mapping = true              # Maps to a Bedrock form automatically when `bedrock {}` is omitted
    fallback = "AUTO"                   # AUTO | INVENTORY | ANVIL | CHAT | MENU (for Java < 1.21.6)
    body = [
        { type = "text", text = "&7Update your profile status below." }
        { type = "item", item { material = "name_tag", name = "&eCurrent Status" }, description = "&7%xmenu_varp_status:None%" }
    ]
    inputs = [
        { type = "text", id = "status", label = "&fStatus", initial = "%xmenu_varp_status:%", placeholder = "Type a status...", max-length = 120, match = "^[A-Za-z0-9 _-]+$", invalid = "&cLetters, numbers, spaces, underscores, and hyphens only." }
        { type = "boolean", id = "visible", label = "&fShow publicly", initial = true, on-true = "yes", on-false = "no" }
        { type = "number-range", id = "priority", label = "&fPriority", start = 1, end = 10, step = 1, initial = 5 }
        { type = "single-option", id = "badge", label = "&fBadge", options = [{ id = "none", display = "&7None", initial = true }, { id = "star", display = "&e★ Star" }] }
    ]
    confirm {
        label = "&aSave"
        tooltip = "&7Apply changes"
        actions = [
            # Saves `status`; add more `variable` actions if you also want to save visible, priority, or badge
            { type = "variable", name = "status", scope = "PLAYER", value = "{status}" }
            { type = "message", text = "&aSaved status: {status} &7(selected: visible={visible}, priority={priority}, badge={badge_display})" }
        ]
    }
    cancel { label = "&cCancel" }
}
```

### Dialog Kinds, Body, Inputs, and Buttons

| Part | Options | What It Does |
|---|---|---|
| **Kinds (`dialog.kind`)** | `NOTICE`, `CONFIRMATION`, `MULTI_ACTION`, `DIALOG_LIST`, `SERVER_LINKS`, `AUTO` | `NOTICE` shows one `action` button; `CONFIRMATION` shows `confirm` and `cancel`; `MULTI_ACTION` builds a button grid (from `buttons`, `items`, or `pages`, plus optional `exit`); `DIALOG_LIST` links to child `dialogs`; `SERVER_LINKS` shows server links; `AUTO` picks based on the keys you wrote. |
| **Body (`dialog.body`)** | `text`, `item` | `text` displays formatted paragraphs (optional pixel `width`); `item` shows an item icon with optional `description`, tooltip, and decorations. |
| **Inputs (`dialog.inputs`)** | `text`, `boolean`, `number-range`, `single-option` | `text` asks for one line or `multiline` (regex `match` + `invalid` retries without erasing typed text); `boolean` is a checkbox (`on-true`/`on-false`); `number-range` is a slider; `single-option` is a selector that fills placeholders like `{badge}`, `{badge_display}`, and `{badge_index}`. |
| **Buttons** | `actions`, `click`, `view`, `require`, `validate` | `actions` run server-side with input answers filled in; `click` runs client-side actions (`OPEN_URL`, `COPY_TO_CLIPBOARD`, `SUGGEST_COMMAND`, `RUN_COMMAND`, `SHOW_DIALOG`). |

### Automatic Bedrock Mapping and Legacy Java Fallbacks

- **Bedrock (`dialog.bedrock-mapping`, default `true`)**: When you omit `bedrock { ... }`, Bedrock players automatically receive a native form. Dialogs with `inputs` become a custom form (with an Action dropdown for multi-button dialogs), and `CONFIRMATION` without inputs becomes a confirm/cancel modal. `NOTICE`, `MULTI_ACTION`, `DIALOG_LIST`, and `SERVER_LINKS` become a simple button form. Adding your own `bedrock { ... }` block overrides automatic mapping.
- **Older Java clients (< 1.21.6 via ViaVersion)**: Controlled by `dialog.fallback` (`AUTO`, `INVENTORY`, `ANVIL`, `CHAT`, `MENU`) and `dialog.fallback-menu`. In `AUTO` mode, XaliMenu picks the first available option:
  1. `fallback-menu`, if configured;
  2. the menu's own `items` chest layout, if defined;
  3. an anvil prompt for single-text-input dialogs; or
  4. an auto-generated chest menu with toggle dyes, stepping sliders, cycling option compasses, anvil text editors, and footer buttons.
