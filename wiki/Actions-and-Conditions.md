# Actions and Conditions

This page covers how actions run safely, click handlers, checks (`require`), built-in actions and conditions, placeholders, and ready-to-use recipes.

## How Actions Run Safely

Two quick terms used on this page:
- A **gate** is a check block (like `open`, `view`, or `require`) that decides whether a menu can open, an item can appear, or a button can run.
- **Abort** means stopping the rest of the action list immediately so later rewards do not run.

How XaliMenu keeps clicks safe:

- **Folia-safe**: Actions and checks run on the player's own region thread. `console` actions run on the global thread.
- **Stop on failure**: Actions run in order from top to bottom. If an action **aborts**, the rest of the list stops. Common aborts include `take-item`, `money`, `experience`, or `level` without enough balance; `give-item` with `overflow = "ABORT"` and a full inventory; `variable` failing `replace = false` or `min`/`max`; an active `cooldown` with `replace = false`; or `stop`.
- **No free rewards**: If a charging action (`money`, `experience`, `level`, `permission`, `group`, `variable`, `cooldown`, `take-item`, or `clear-items`) hits an error, XaliMenu stops the list. Later rewards are never given for free.
- **Click re-check**: When a player clicks a slot, XaliMenu checks that item's `view` gate again (skipping `chance`). If the item should no longer be visible, the menu redraws and nothing runs. If the menu changed or disappeared during a reload, the menu closes safely.

> [!WARNING]
> A menu's `open` gate is **not** checked again when a player clicks a button, and modified clients can keep a menu open for a long time. Always add a `require` gate to any button that runs sensitive or restricted actions.

## Click Handlers

Each item's `click` block maps click types (`left`, `right`, `shift-left`, `shift-right`, `middle`, `any`) to an optional `require` gate and an `actions` list.

In this shop button, left-click checks for `$100` and `1` free slot, takes `$100` first, and then gives `1` diamond. Right-click shows the price, and `any` plays a click sound for other clicks. Notice `require { require = [...] }`: the outer `require` is the check block (gate), and the inner `require` list holds the individual rules.

**File:** `plugins/XaliMenu/menus/shop.conf`
```hocon
title = "&8Shop"
size = 27
items {
    buy-diamond {
        material = "diamond"
        slot = 13
        name = "&bDiamond"
        lore = [
            "&7Left-click: Buy for &a$100"
            "&7Right-click: Check price"
        ]
        click {
            left {
                require {
                    require = [
                        { condition = { type = "money", amount = "100" }, deny = [{ type = "message", text = "&cYou need $100." }] }
                        { condition = { type = "free-slots", min = 1 }, deny = [{ type = "message", text = "&cYour inventory is full." }] }
                    ]
                    deny = [{ type = "sound", sound = "entity.villager.no" }]
                }
                actions = [
                    { type = "money", amount = "100", take = true }
                    { type = "give-item", item = { material = "diamond", amount = 1 }, overflow = "ABORT" }
                    { type = "sound", sound = "entity.experience_orb.pickup" }
                    { type = "message", text = "&aBought 1x Diamond for $100." }
                ]
            }
            right.actions = [{ type = "message", text = "&7Price: $100" }]
            any.actions = [{ type = "sound", sound = "ui.button.click" }]
        }
    }
}
```

> [!WARNING]
> Avoid putting important actions on `shift-left` alone. Bedrock touch and controller players (and automated clients) cannot send shift-clicks directly. Use `bedrock.click-fallback` and button labels (`bedrock.left-label`, `right-label`, `shift-left-label`) so Bedrock players can pick secondary clicks from a list.

## Gates and Requirements

Gates work on menus (`open`), items (`view`), clicks (`require`), triggers (`require`), animation frames (`require`), and dialog or Bedrock buttons (`view`, `require`).

In this menu, `shop.access` is required, and the player must also pass at least one of the two `optional = true` checks (level 10 or `$500`) to meet `minimum = 2`:

**File:** `plugins/XaliMenu/menus/vip-shop.conf`
```hocon
title = "&8VIP Shop"
size = 27
items {
    vip-crate {
        material = "ender_chest"
        slot = 13
        name = "&dClaim VIP Crate"
        click.any {
            require {
                minimum = 2
                stop-at-success = true
                require = [
                    { condition = { type = "permission", node = "shop.access" } }                          # Required
                    { condition = { type = "level", min = "10" }, optional = true }                        # Optional
                    { condition = { type = "money", amount = "500" }, optional = true, deny = [{ type = "message", text = "&cNeed $500 or level 10." }] }
                ]
                pass = [{ type = "sound", sound = "entity.experience_orb.pickup" }]
                deny = [{ type = "sound", sound = "entity.villager.no" }]
            }
            actions = [{ type = "message", text = "&aAccess granted!" }]
        }
    }
}
```

- Every non-`optional` check must pass.
- When `minimum` is set, at least `minimum` total checks (required + optional) must pass.
- With `stop-at-success = true`, remaining optional checks stop as soon as `minimum` is met (required checks always run).
- Each individual check can have its own `pass` and `deny` actions, and the outer gate's `pass` and `deny` actions run afterward.

## Built-In Actions

### Commands and Chat

| Type | What It Does | Keys |
|---|---|---|
| `player` | Makes the viewer run a command | `command` |
| `console` | Runs a command as console (global thread on Folia) | `command` |
| `chat` | Makes the viewer send a chat message (rejects text starting with `/` — use `player` to run commands) | `text` |

### Messages and Visual Effects

| Type | What It Does | Keys |
|---|---|---|
| `message` | Sends formatted text to the viewer | `text` |
| `broadcast` | Sends formatted text to everyone online | `text` |
| `actionbar` | Shows text above the viewer's hotbar | `text` |
| `json` | Sends a JSON text component | `json`, `broadcast` |
| `title` | Shows a title and subtitle | `title`, `subtitle`, `fade-in`, `stay`, `fade-out` (ticks) |
| `boss-bar` | Shows a timed boss bar | `text`, `color`, `style`, `progress` (`0..1`), `duration` |
| `book` | Opens a written book | `pages`, `title`, `author` |
| `sound` | Plays a sound key (for example `ui.button.click`) | `sound`, `volume`, `pitch` (`0.5..2`), `scope` (`PLAYER`, `WORLD`, `SERVER`) |
| `particle` | Spawns particles around the viewer | `particle`, `count` (`1..1000`), `spread`, `speed`, `dx`, `dy`, `dz`, `everyone` |
| `log` | Writes a message to the server console log | `text`, `level` (`INFO`, `WARNING`, `ERROR`) |

### Menu Navigation and Proxy Transfer

| Type | What It Does | Keys |
|---|---|---|
| `open` | Opens another menu (by full ID or unique name) | `menu`, `args` |
| `close` | Closes the viewer's open menu | — |
| `refresh` | Redraws the open menu | — |
| `page` | Turns pages on a paged menu | `by` (offset) or `to` (`first`, `last`, or 1-based page number) |
| `connect` | Sends the viewer to another proxy server (closes the menu first) | `server` |

### Inventory and Items

| Type | What It Does | Keys |
|---|---|---|
| `give-item` | Gives an item using full item properties | `item`, `overflow` (`DROP` or `ABORT`) |
| `take-item` | Takes matching items from storage, armor, and offhand; aborts if too few | `material`, `amount`, `name`, `model` |
| `clear-items` | Clears all matching items (or the whole inventory if no filters are set) | `material`, `name`, `model` |

### Economy, Permissions, and Metadata

| Type | What It Does | Keys |
|---|---|---|
| `money` | Gives or charges money via Vault/VaultUnlocked; aborts if balance is too low | `amount`, `take`, `currency` |
| `permission` | Adds or removes a Vault permission node | `node`, `take` |
| `group` | Adds or removes a Vault permission group | `name`, `take` |
| `meta` | Sets or removes a LuckPerms metadata key (requires LuckPerms) | `key`, `value` (omit to remove) |

### Player State and World

| Type | What It Does | Keys |
|---|---|---|
| `teleport` | Teleports the viewer (supports relative `~` and `~5`) | `x`, `y`, `z`, `yaw`, `pitch`, `world` |
| `gamemode` | Changes game mode | `mode` (`SURVIVAL`, `CREATIVE`, `ADVENTURE`, `SPECTATOR`) |
| `health` | Changes health (clamped between `0` and max health) | `amount`, `change` (`SET`, `ADD`, `TAKE`) |
| `food` | Changes hunger (`0..20`) and optional saturation | `amount`, `change`, `saturation` |
| `experience` | Gives or takes XP points; aborts if the player has too few | `amount`, `take` |
| `level` | Gives or takes XP levels; aborts if the player has fewer levels than `amount` | `amount`, `take` |
| `potion` | Adds or removes potion effects (`effect = "all"` clears all effects) | `effect`, `duration`, `amplifier` (`0..255`), `particles`, `remove` |
| `skin` | Applies a player or URL skin via SkinsRestorer | `skin`, `slim` |
| `skin-reset` | Clears a SkinsRestorer skin override | — |

### Text Prompts (`input`)

Closes the menu, asks the player for text, and passes their answer as `{input}` into `then`:

**File:** `plugins/XaliMenu/menus/profile-nick.conf`
```hocon
title = "&8Profile"
size = 27
items {
    change-nick {
        material = "name_tag"
        slot = 13
        name = "&dSet Nickname"
        lore = ["&7Current: &f%xmenu_varp_nick:None%"]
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
                { type = "open", menu = "profile-nick" }
            ]
            on-cancel = [{ type = "message", text = "&7Canceled." }]
        }]
    }
}
```

**What players see:**

```text
[Prompt: Set Nickname]
Enter your new nickname (or type Cancel): [ Starlight ]   [Save] [Cancel]
```

Clicking **Save** stores `"Starlight"` and reopens the profile menu. Clicking **Cancel** prints `Canceled.` in chat.

With `mode = "AUTO"`, Bedrock players get a native input form (when `bedrock.input-forms: true`), Minecraft Java Edition `1.21.6+` players get a Dialog, and older Java players (via ViaVersion) get a virtual anvil prompt.

### Flow Control, Variables, and Cooldowns

| Type | What It Does | Keys |
|---|---|---|
| `all` | Runs a nested action list as one group (an abort stops only `all`) | `actions` |
| `random` | Picks `count` different actions at random | `actions`, `count` |
| `run-for` | Runs `actions` for each entry in a `catalog` (up to `limit`, default `100`) | `catalog`, `actions`, `limit` |
| `delay` | Runs `action` later on the player's region thread after `ticks` (`20` ticks = 1 second) | `ticks`, `action` |
| `chance` | Runs `action` with a `percent` (`0..100`) chance | `percent`, `action` |
| `stop` | Stops the current action list immediately | — |
| `variable` | Updates a variable; `replace = false` and `min`/`max` abort safely | `name`, `op` (`SET`, `REMOVE`, `INC`, `DEC`, `MUL`, `DIV`), `value`, `scope` (`GLOBAL`, `PLAYER`), `player`, `expiry`, `replace`, `min`, `max` |
| `cooldown` | Starts cooldown `cooldown_<key>`; aborts if already active unless `replace = true` | `key`, `duration` (omit for permanent), `scope` (`PLAYER`, `GLOBAL`), `replace` |

How aborts behave in normal lists vs. `all` vs. `chance`:

| Wrapper | If an Action Inside It Aborts (`stop`, low money, etc.) |
|---|---|
| Normal `actions = [...]` list | Stops the rest of that list immediately. |
| `{ type = "all", actions = [...] }` | Stops only the actions inside `all` — the outer list **keeps running**. |
| `{ type = "chance", percent = ..., action = ... }` | If `action` aborts directly, the **outer list stops too** (wrap it in `all` if you want to catch the abort). |

> [!IMPORTANT]
> Do not put `{ type = "stop" }` inside `{ type = "all", ... }` to skip later prizes — `stop` inside `all` only ends that inner group, so the outer list keeps running and could give **both** prizes. Use `random` with `count = 1` for either-or multi-step prizes, or put `stop` directly inside `chance` (for example `{ type = "chance", percent = 75, action = { type = "stop" } }`) to end the outer list before a bonus reward.

## Built-In Conditions

Conditions are read-only checks. When they run depends on which gate you put them in:

- **`open` gate**: Runs once when a player tries to open the menu.
- **`view` gate**: Runs on open, on menu refresh, and again when clicking that slot (skipping `chance`).
- **`click` `require` gate**: Runs when the player clicks the button (use `chance` here, not in `view`).

Number ranges accept placeholders, and leaving out `min` or `max` leaves that end unlimited.

### Permissions, Economy, and Inventory

| Type | Passes When | Keys |
|---|---|---|
| `permission` | Viewer has the permission node | `node` |
| `group` | Viewer belongs to the Vault group | `name` |
| `money` | Viewer has at least `amount` of `currency` | `amount`, `currency` |
| `item` | Viewer has at least `amount` of the matching item | `material`, `amount`, `name`, `lore` |
| `held-item` | Item in `hand` matches | `material`, `name`, `model`, `amount`, `hand` (`HAND` or `OFF_HAND`) |
| `free-slots` | Viewer has at least `min` empty storage slots (default `1`) | `min` (`0..36`) |

### Player Stats and World

| Type | Passes When | Keys |
|---|---|---|
| `health`, `food`, `level`, `experience`, `online-count` | Value is between `min` and `max` | `min`, `max` |
| `gamemode` | Viewer is in one of `modes` | `modes` (`SURVIVAL`, `CREATIVE`, `ADVENTURE`, `SPECTATOR`) |
| `world` | Viewer is in one of `names` | `names` |
| `region` | Viewer is inside a matching WorldGuard region (any region if empty) | `names` |
| `near` | Viewer is strictly closer than `distance` blocks to the point (`distance` itself is excluded) | `world`, `x`, `y`, `z`, `distance` |
| `online` | Named player is online | `player` |

### Comparisons, Variables, Cooldowns, and Client

| Type | Passes When | Keys |
|---|---|---|
| `compare` | Numeric comparison holds (non-numbers always fail) | `left`, `op` (`GT`, `GTE`, `EQ`, `NEQ`, `LT`, `LTE`), `right` |
| `text` | Text comparison holds | `input`, `op` (`EQUALS`, `EQUALS_IGNORE_CASE`, `CONTAINS`), `value` |
| `regex` | Entire `input` matches regex `pattern` | `input`, `pattern` |
| `variable-exists` | Variable exists and has not expired | `name`, `scope` (`GLOBAL`, `PLAYER`) |
| `cooldown` | Cooldown `key` is **not** active (offline database stores count as active) | `key`, `scope` (`PLAYER`, `GLOBAL`) |
| `client` | Viewer's Minecraft client matches every filter set | `edition` (`JAVA`, `BEDROCK`), `devices`, `os`, `inputs`, `ui` |

### Logic and Randomness

| Type | Passes When | Keys |
|---|---|---|
| `and` | Every condition in `conditions` passes | `conditions` |
| `or` | At least one condition passes | `conditions` |
| `one-of` | Exactly one condition passes | `conditions` |
| `at-least` | At least `count` conditions pass | `count`, `conditions` |
| `not` | Inner `condition` fails | `condition` |
| `chance` | Succeeds `percent`% of the time (use in click `require`, not item `view`) | `percent` (`0..100`) |
| `never` | Always fails (used by the DeluxeMenus importer so unknown checks fail safely) | — |

## Placeholders

Text in items, actions, and conditions fills in this order:

1. **Menu placeholders**: `{arg}` command arguments, `{name}` catalog values, `{input}` from `input`, `{id}` from dialogs/Bedrock forms, and `{page}` / `{pages}` / `{total}` / `{page_next}` / `{page_prev}`.
2. **Built-in player placeholders**: `{player_name}`, `{player_level}`, `{player_world}`, `{player_health_rounded}`, and more.
3. **PlaceholderAPI (`%...%`)**, including XaliMenu's `%xmenu_...%` placeholders:
   - `%xmenu_var_<name>[:default]%`, `%xmenu_varp_<name>[:default]%`
   - `%xmenu_vart_<name>[:default]%`, `%xmenu_varpt_<name>[:default]%`
   - `%xmenu_page%`, `%xmenu_pages%`, `%xmenu_total%`, `%xmenu_page_next%`, `%xmenu_page_prev%`
   - `%xmenu_client_edition%`, `%xmenu_client_device%`, `%xmenu_client_os%`, `%xmenu_client_input%`, `%xmenu_client_ui%`

## Safe Reward, Toggle, and Bonus Recipes

Always record the claim or deduct the cost **before** giving a reward.

> [!IMPORTANT]
> **Single server vs. multi-server safety**:
> - **On one server**: Atomic cooldowns and `variable` checks (`replace = false`, `min`/`max`) happen in one step, so rapid clicks cannot double-claim a reward.
> - **Across multiple servers**: `network` variables update each server's local cache first and sync to the database in the background (polling every second by default). If a player triggers a claim on two servers at the exact same moment, both can pass before sync finishes. For strict once-only rewards across a network, use a dedicated database-backed reward plugin such as [XaliRedeem](https://wiki.xalitoria.com/xali-redeem/).

### Daily Cooldown Button (Ready vs. Waiting)

Requires **Vault** (or VaultUnlocked) plus an economy plugin for `{ type = "money" }`. Put two items on the same slot with different `priority`: the first shows when ready, and the second shows while waiting.

**File:** `plugins/XaliMenu/menus/daily.conf`
```hocon
title = "&8Daily Reward"
size = 27
commands = ["daily"]

items {
    daily-ready {
        slot = 13, priority = 0
        material = "chest", glow = true
        name = "&a&lClaim Daily Reward"
        lore = ["&7Click to claim &e$250&7!"]
        view.require = [{ condition = { type = "cooldown", key = "daily", scope = "PLAYER" } }]
        click.any.actions = [
            { type = "cooldown", key = "daily", duration = "24h", scope = "PLAYER" }
            { type = "money", amount = "250" }
            { type = "sound", sound = "entity.player.levelup" }
            { type = "message", text = "&aClaimed your daily $250!" }
            { type = "refresh" }
        ]
    }
    daily-waiting {
        slot = 13, priority = 1
        material = "minecart"
        name = "&cAlready Claimed"
        lore = ["&7Next claim in: &f%xmenu_varpt_cooldown_daily:soon%"]
        click.any.actions = [{ type = "sound", sound = "entity.villager.no" }]
    }
}
```

**What players see:**
- **Before claiming**: Slot 13 shows a glowing chest (`Claim Daily Reward — Click to claim $250!`).
- **On click**: Chat prints `Claimed your daily $250!`.
- **After claiming**: Slot 13 turns into a minecart (`Already Claimed — Next claim in: 23h 59m 59s`).

> [!NOTE]
> The cooldown saves **before** paying money so rapid clicks cannot claim twice — there is no automatic rollback if your economy plugin rejects the deposit. If an admin ever needs to clear a player's cooldown manually, run `/xvarp <player> rem cooldown_daily`.

### One-Time Starter Reward (Safe With Full Inventories)

Check `free-slots` **before** claiming `starter_claimed` (`require.require` sets the rule list inside the click's `require` gate), and use `overflow = "DROP"` as a backup so a full inventory never burns the player's one-time claim without giving the sword:

**File:** `plugins/XaliMenu/menus/starter.conf`
```hocon
title = "&8Starter Kit"
size = 27
items {
    starter-claim {
        slot = 13, priority = 0
        material = "diamond_sword"
        name = "&bClaim Starter Sword"
        lore = ["&7One-time gift for new players!"]
        view.require = [{ condition = { type = "not", condition = { type = "variable-exists", name = "starter_claimed", scope = "PLAYER" } } }]
        click.any {
            require.require = [
                { condition = { type = "free-slots", min = 1 }, deny = [{ type = "message", text = "&cMake room in your inventory first." }] }
            ]
            actions = [
                { type = "variable", name = "starter_claimed", scope = "PLAYER", value = "1", replace = false }
                { type = "give-item", item = { material = "diamond_sword", name = "&bStarter Sword" }, overflow = "DROP" }
                { type = "message", text = "&aYou claimed your Starter Sword!" }
                { type = "refresh" }
            ]
        }
    }
    starter-done {
        slot = 13, priority = 1
        material = "gray_dye"
        name = "&7Already Claimed"
    }
}
```

**What players see:**
- **With a free slot**: Chat prints `You claimed your Starter Sword!`, and slot 13 turns into gray dye (`Already Claimed`).
- **With a full inventory**: Chat prints `Make room in your inventory first.` and the claim stays available.

### Complete ON / OFF Setting Toggle

Use two items on the same slot: one appears when the variable exists (`tips-off`), and the other appears when it does not (`tips-on`). Each click toggles the variable and refreshes:

**File:** `plugins/XaliMenu/menus/settings.conf`
```hocon
title = "&8Player Settings"
size = 27
items {
    tips-off {
        slot = 11, priority = 0
        material = "red_dye"
        name = "&7Chat Tips: &cOFF"
        lore = ["&7Click to turn tips back &aON&7."]
        view.require = [{ condition = { type = "variable-exists", name = "hide_tips", scope = "PLAYER" } }]
        click.any.actions = [
            { type = "variable", name = "hide_tips", scope = "PLAYER", op = "REMOVE" }
            { type = "message", text = "&aChat tips turned ON." }
            { type = "refresh" }
        ]
    }
    tips-on {
        slot = 11, priority = 1
        material = "lime_dye"
        name = "&7Chat Tips: &aON"
        lore = ["&7Click to turn tips &cOFF&7."]
        click.any.actions = [
            { type = "variable", name = "hide_tips", scope = "PLAYER", op = "SET", value = "true" }
            { type = "message", text = "&eChat tips turned OFF." }
            { type = "refresh" }
        ]
    }
}
```

**What players see:**
- **Default**: Slot 11 shows lime dye (`Chat Tips: ON`). Clicking prints `Chat tips turned OFF.`.
- **After clicking**: Slot 11 turns into red dye (`Chat Tips: OFF`). Clicking prints `Chat tips turned ON.`.

### Limited Global Stock and Mystery Roll (`random` + `all`)

First, set the starting stock in game or console before players open the shop:

```text
/xvar set event_stock 50
```

When a player buys a Limited Nether Star, `min = "0"` stops the stock from going negative — once `event_stock` hits `0`, the `variable` action aborts so no item is given. On the right, `random` (`count = 1`) rolls a clean either-or 25% jackpot so a player never wins both prizes:

**File:** `plugins/XaliMenu/menus/event-shop.conf`
```hocon
title = "&8Event Shop"
size = 27
items {
    limited-star {
        slot = 11
        material = "nether_star"
        name = "&6Limited Nether Star"
        lore = ["&7Stock left: &e%xmenu_var_event_stock:0%"]
        click.any.actions = [
            { type = "variable", name = "event_stock", scope = "GLOBAL", op = "DEC", value = "1", min = "0" }
            { type = "give-item", item = { material = "nether_star" }, overflow = "DROP" }
            { type = "message", text = "&aGrabbed a limited Nether Star!" }
        ]
    }
    mystery-roll {
        slot = 15
        material = "ender_chest"
        name = "&dMystery Box &7($100)"
        lore = ["&725% chance to win a &bDiamond&7, otherwise &e16 Gold&7!"]
        click.any.actions = [
            { type = "money", amount = "100", take = true }
            {
                type = "random"
                count = 1
                actions = [
                    # 1 of 4 picks (25%): jackpot Diamond
                    {
                        type = "all"
                        actions = [
                            { type = "give-item", item = { material = "diamond" }, overflow = "DROP" }
                            { type = "message", text = "&bJackpot! You won a Diamond!" }
                        ]
                    }
                    # 3 of 4 picks (75%): 16 Gold Ingots
                    {
                        type = "all"
                        actions = [
                            { type = "give-item", item = { material = "gold_ingot", amount = 16 }, overflow = "DROP" }
                            { type = "message", text = "&eYou won 16 Gold Ingots!" }
                        ]
                    }
                    {
                        type = "all"
                        actions = [
                            { type = "give-item", item = { material = "gold_ingot", amount = 16 }, overflow = "DROP" }
                            { type = "message", text = "&eYou won 16 Gold Ingots!" }
                        ]
                    }
                    {
                        type = "all"
                        actions = [
                            { type = "give-item", item = { material = "gold_ingot", amount = 16 }, overflow = "DROP" }
                            { type = "message", text = "&eYou won 16 Gold Ingots!" }
                        ]
                    }
                ]
            }
        ]
    }
}
```

**What players see when clicking Mystery Box:**
- **25% of rolls (1 in 4)**: `Jackpot! You won a Diamond!`
- **75% of rolls (3 in 4)**: `You won 16 Gold Ingots!`
