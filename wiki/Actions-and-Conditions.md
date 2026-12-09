# Actions and Conditions

This page documents XaliMenu's execution semantics, click handlers, gates (`require`), built-in actions, built-in conditions, placeholders, and safe reward/cooldown patterns.

## Execution model and safety

- **Thread safety**: Actions and conditions execute on the viewer's Folia region thread. `console` actions dispatch to the global region thread.
- **Action ordering and aborts**: Action lists run in order. If an action encounters an ordinary error, XaliMenu logs it and continues. If an action **aborts** (`take-item` without enough items, `money` without enough funds, `experience`/`level` without enough XP, `give-item` with `overflow = "ABORT"` and no room, `variable` failing `replace = false` or `min`/`max` bounds, `cooldown` already active with `replace = false`, or `stop`), the rest of the list is skipped.
- **Failure-safe charging**: If an action that takes or records state (`money`, `experience`, `level`, `permission`, `group`, `variable`, `cooldown`, `take-item`, `clear-items`) throws an exception (for example an economy plugin error), XaliMenu also aborts the remaining list so rewards after it are never granted for free.
- **Click re-validation**: When a player clicks an item, XaliMenu re-checks the slot's `view` gates before running actions (skipping `chance` conditions). If the item would no longer be shown, the menu redraws and nothing runs. If the menu was modified or removed by a reload, the window closes instead of running stale actions.

> [!WARNING]
> A menu's `open` gate is **not** re-checked on clicks (many menus intentionally close their own `open` gate with a cooldown on open), and a modified client can keep an inventory window open indefinitely. Always put a `require` gate on every button that performs a privileged or restricted action.

## Click handlers

Each item's `click` block maps click kinds to a `Handler` (`require` gate + `actions` list):

```hocon
click {
    left {
        require {
            require = [{ condition = { type = "money", amount = "100" } }]
            deny = [{ type = "message", text = "&cYou need $100." }]
        }
        actions = [
            { type = "money", amount = "100", take = true }
            { type = "give-item", item = { material = "diamond", amount = 1 }, overflow = "ABORT" }
        ]
    }
    right.actions = [{ type = "message", text = "&7Price: $100" }]
    any.actions = [{ type = "sound", sound = "ui.button.click" }]
}
```

Supported click keys: `left`, `right`, `shift-left`, `shift-right`, `middle`, and `any` (fallback for any click kind without a dedicated handler).

> [!WARNING]
> **Avoid relying solely on `shift-left`:** Automated clients and Bedrock touch/controller players cannot send `SHIFT_LEFT` or `SHIFT_RIGHT` clicks directly. Bedrock players rely on `bedrock.click-fallback` and the action picker (configurable with `bedrock.left-label`, `right-label`, `shift-left-label`, etc.) to reach secondary click handlers.

## Gates and requirements

Gates are used on menus (`open`), items (`view`), clicks (`require`), activators (`require`), animation frames (`require`), and dialog/Bedrock buttons (`view`, `require`).

```hocon
require {
    minimum = 2
    stop-at-success = true
    require = [
        { condition = { type = "permission", node = "shop.access" } }                          # mandatory
        { condition = { type = "level", min = "10" }, optional = true }                        # optional
        { condition = { type = "money", amount = "500" }, optional = true, deny = [{ type = "message", text = "&cNeed $500 or level 10" }] }
    ]
    pass = [{ type = "sound", sound = "entity.experience_orb.pickup" }]
    deny = [{ type = "sound", sound = "entity.villager.no" }]
}
```

- Every non-`optional` check must pass.
- If `minimum` is set, at least `minimum` total checks (mandatory + optional) must pass.
- With `stop-at-success = true`, remaining optional checks are skipped once `minimum` is satisfied (mandatory checks are still evaluated).
- Each `Check` has its own `pass` and `deny` action lists; the `Gate` also has top-level `pass` and `deny` lists that run after the checks' own actions.

## Built-in actions

### Commands and chat

| Type | Behavior | Keys |
|---|---|---|
| `player` | Viewer executes a command | `command` |
| `console` | Console executes a command (global thread on Folia) | `command` |
| `chat` | Viewer sends a chat message | `text` |

### Messaging and visual feedback

| Type | Behavior | Keys |
|---|---|---|
| `message` | Sends formatted text to the viewer | `text` |
| `broadcast` | Sends formatted text to all players | `text` |
| `actionbar` | Displays text above the hotbar | `text` |
| `json` | Sends a JSON text component | `json`, `broadcast` |
| `title` | Displays title and subtitle | `title`, `subtitle`, `fade-in`, `stay`, `fade-out` (ticks) |
| `boss-bar` | Displays a timed boss bar | `text`, `color`, `style`, `progress` (`0..1`), `duration` |
| `book` | Opens a written book | `pages`, `title`, `author` |
| `sound` | Plays a sound key (e.g. `ui.button.click`) | `sound`, `volume`, `pitch` (`0.5..2`), `scope` (`PLAYER`, `WORLD`, `SERVER`) |
| `particle` | Spawns particles around the viewer | `particle`, `count` (`1..1000`), `spread`, `speed`, `dx`, `dy`, `dz`, `everyone` |
| `log` | Writes to the server console log | `text`, `level` (`INFO`, `WARNING`, `ERROR`) |

### Menu navigation and proxy

| Type | Behavior | Keys |
|---|---|---|
| `open` | Opens another menu (by id or unique name) | `menu`, `args` |
| `close` | Closes the viewer's open menu | — |
| `refresh` | Redraws the open menu | — |
| `page` | Turns pages on a paged menu | `by` (delta) or `to` (`first`, `last`, or 1-based page number) |
| `connect` | Transfers the viewer to another proxy server (closes menu first) | `server` |

### Inventory and items

| Type | Behavior | Keys |
|---|---|---|
| `give-item` | Grants an item using full `Item` properties | `item`, `overflow` (`DROP` or `ABORT`) |
| `take-item` | Removes matching items (storage, armor, offhand); aborts if fewer | `material`, `amount`, `name`, `model` |
| `clear-items` | Removes all matching items (or entire inventory if no filters) | `material`, `name`, `model` |

### Economy, permissions, and metadata

| Type | Behavior | Keys |
|---|---|---|
| `money` | Pays or charges money via Vault/VaultUnlocked; aborts on insufficient funds | `amount`, `take`, `currency` |
| `permission` | Grants or revokes a permission node via Vault | `node`, `take` |
| `group` | Adds or removes a Vault permission group | `name`, `take` |
| `meta` | Sets or removes a LuckPerms metadata key (requires LuckPerms) | `key`, `value` (omit to remove) |

### Player state and world

| Type | Behavior | Keys |
|---|---|---|
| `teleport` | Teleports viewer (supports relative `~` and `~5`) | `x`, `y`, `z`, `yaw`, `pitch`, `world` |
| `gamemode` | Changes game mode | `mode` (`survival`, `creative`, `adventure`, `spectator`) |
| `health` | Modifies health clamped to `0..max` | `amount`, `change` (`SET`, `ADD`, `TAKE`) |
| `food` | Modifies food level (`0..20`) and optional saturation | `amount`, `change`, `saturation` |
| `experience` | Adds or takes experience points; aborts if too few | `amount`, `take` |
| `level` | Adds or takes experience levels (clamped at 0) | `amount`, `take` |
| `potion` | Applies or removes potion effects (`effect = "all"` clears all) | `effect`, `duration`, `amplifier` (`0..255`), `particles`, `remove` |
| `skin` | Applies player or URL skin via SkinsRestorer | `skin`, `slim` |
| `skin-reset` | Clears SkinsRestorer skin override | — |

### Interactive input (`input`)

Closes the menu and prompts the viewer for text, passing the reply as `{input}` to `then`:

```hocon
click.any.actions = [{
    type = "input"
    mode = "AUTO"                       # AUTO | DIALOG | ANVIL | CHAT | FORM
    title = "&dSet Nickname"
    prompt = "&eEnter your new nickname (or type Cancel):"
    initial = "%xmenu_varp_nick:%"
    submit = "&aSave"
    cancel = "Cancel"
    max-length = 16
    timeout = "30s"
    match = "^[A-Za-z0-9_]{3,16}$"
    invalid = "&cUse 3–16 letters, numbers, or underscores."
    then = [
        { type = "variable", name = "nick", scope = "PLAYER", value = "{input}" }
        { type = "open", menu = "profile" }
    ]
    on-cancel = [{ type = "message", text = "&7Cancelled." }]
}]
```

With `mode = "AUTO"`, Bedrock clients get a native `CustomForm` (when `bedrock.input-forms: true`), Java 1.21.6+ clients get a native Dialog, and older Java clients (via ViaVersion) get a safe virtual anvil window.

### Control flow, variables, and cooldowns

| Type | Behavior | Keys |
|---|---|---|
| `all` | Runs a nested list as a unit (an abort inside ends only `all`) | `actions` |
| `random` | Picks `count` distinct actions at random | `actions`, `count` |
| `run-for` | Runs `actions` for each element of a `catalog` (up to `limit`, default `100`) | `catalog`, `actions`, `limit` |
| `delay` | Schedules an action on the player's region thread after `ticks` | `ticks`, `action` |
| `chance` | Runs `action` with probability `percent` (`0..100`) | `percent`, `action` |
| `stop` | Aborts the current action list | — |
| `variable` | Modifies a variable; `replace = false` and `min`/`max` abort atomically | `name`, `op` (`SET`, `REMOVE`, `INC`, `DEC`, `MUL`, `DIV`), `value`, `scope` (`GLOBAL`, `PLAYER`), `player`, `expiry`, `replace`, `min`, `max` |
| `cooldown` | Starts cooldown `cooldown_<key>`; aborts atomically if active unless `replace = true` | `key`, `duration` (omit for permanent), `scope` (`PLAYER`, `GLOBAL`), `replace` |

## Built-in conditions

Conditions are read-only checks evaluated on every refresh and click. Numeric bounds accept placeholders; omitted bounds are unlimited.

### Permissions, economy, and inventory

| Type | Holds when | Keys |
|---|---|---|
| `permission` | Viewer has permission node | `node` |
| `group` | Viewer belongs to Vault permission group | `name` |
| `money` | Viewer has at least `amount` of `currency` | `amount`, `currency` |
| `item` | Viewer carries at least `amount` of matching item | `material`, `amount`, `name`, `lore` |
| `held-item` | Item in `hand` matches | `material`, `name`, `model`, `amount`, `hand` (`HAND`, `OFF_HAND`, `HEAD`, `CHEST`, `LEGS`, `FEET`, `BODY`, `SADDLE`) |
| `free-slots` | Viewer has at least `min` empty storage slots (default `1`) | `min` (`0..36`) |

### Player stats and world

| Type | Holds when | Keys |
|---|---|---|
| `health`, `food`, `level`, `experience`, `online-count` | Value is within `[min, max]` | `min`, `max` |
| `gamemode` | Viewer is in one of `modes` | `modes` (`SURVIVAL`, `CREATIVE`, `ADVENTURE`, `SPECTATOR`) |
| `world` | Viewer is in one of `names` | `names` |
| `region` | Viewer stands in a matching WorldGuard region (any if empty) | `names` |
| `near` | Viewer is within `distance` blocks of point | `world`, `x`, `y`, `z`, `distance` |
| `online` | Named player is online | `player` |

### Expressions, variables, cooldowns, and client

| Type | Holds when | Keys |
|---|---|---|
| `compare` | Numeric comparison holds (`left` / `right` non-numeric always fails) | `left`, `op` (`GT`, `GTE`, `EQ`, `NEQ`, `LT`, `LTE`), `right` |
| `text` | String comparison holds | `input`, `op` (`EQUALS`, `EQUALS_IGNORE_CASE`, `CONTAINS`), `value` |
| `regex` | Entire `input` matches regular expression `pattern` | `input`, `pattern` |
| `variable-exists` | Variable exists and has not expired | `name`, `scope` (`GLOBAL`, `PLAYER`) |
| `cooldown` | Cooldown `key` is **not** running (unavailable stores count as running) | `key`, `scope` (`PLAYER`, `GLOBAL`) |
| `client` | Viewer's client matches all specified filters | `edition` (`JAVA`, `BEDROCK`), `devices`, `os`, `inputs`, `ui` |

### Logic and probability

| Type | Holds when | Keys |
|---|---|---|
| `and` | All `conditions` hold | `conditions` |
| `or` | At least one of `conditions` holds | `conditions` |
| `one-of` | Exactly one of `conditions` holds | `conditions` |
| `at-least` | At least `count` of `conditions` hold | `count`, `conditions` |
| `not` | `condition` does not hold | `condition` |
| `chance` | Succeeds `percent`% of the time (use in click `require`, not item `view`) | `percent` (`0..100`) |
| `never` | Never holds (used by the DeluxeMenus importer to fail closed) | — |

## Placeholders and expressions

Text in actions, conditions, and items expands:

1. **Menu scope**: `{arg}` command arguments, `{name}` catalog values, `{input}` from `input`, `{id}` from dialogs/Bedrock custom forms, `{page}` / `{pages}` / `{total}` / `{page_next}` / `{page_prev}`.
2. **Built-in player placeholders** (from `util`): `{player_name}`, `{player_level}`, `{player_world}`, `{player_health_rounded}`, etc.
3. **PlaceholderAPI (`%...%`)**, including XaliMenu's own `%xmenu_...%` placeholders:
   - `%xmenu_var_<name>[:default]%`, `%xmenu_varp_<name>[:default]%`
   - `%xmenu_vart_<name>[:default]%`, `%xmenu_varpt_<name>[:default]%`
   - `%xmenu_page%`, `%xmenu_pages%`, `%xmenu_total%`, `%xmenu_page_next%`, `%xmenu_page_prev%`
   - `%xmenu_client_edition%`, `%xmenu_client_device%`, `%xmenu_client_os%`, `%xmenu_client_input%`, `%xmenu_client_ui%`

## Atomic reward and cooldown patterns

Always claim before granting so concurrent clicks across Folia regions cannot duplicate rewards:

```hocon
# One-time reward (atomic claim via replace = false)
click.any.actions = [
    { type = "variable", name = "starter_claimed", scope = "PLAYER", value = "1", replace = false }
    { type = "give-item", item = { material = "diamond_sword", name = "&bStarter Sword" }, overflow = "ABORT" }
    { type = "refresh" }
]

# Daily cooldown reward (atomic claim via cooldown)
click.any.actions = [
    { type = "cooldown", key = "daily", duration = "24h" }
    { type = "money", amount = "250" }
    { type = "message", text = "&aClaimed your daily $250!" }
    { type = "refresh" }
]

# Limited global stock (atomic decrement with min = "0")
click.any.actions = [
    { type = "variable", name = "event_stock", scope = "GLOBAL", op = "DEC", value = "1", min = "0" }
    { type = "give-item", item = { material = "nether_star" }, overflow = "DROP" }
]
```
