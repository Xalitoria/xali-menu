# Commands and Permissions

This page covers common commands, `/xalimenu` admin commands, `/xvar` and `/xvarp` variable commands, custom menu commands, DeluxeMenus importing, and permissions.

## Common Command Examples

| Command | What It Does |
|---|---|
| `/xmenu open example` | Open a menu for yourself. |
| `/xmenu open shop:food Steve` | Open a namespaced menu for another player. |
| `/xmenu open profile Steve Alex` | Open `profile` for Steve with argument `"Alex"`. |
| `/xmenu validate` | Check every menu file for errors and warnings. |
| `/xmenu validate shop:food` | Check one menu file. |
| `/xmenu reload shop:food` | Reload just one menu file. |
| `/xmenu inspect Steve` | See why every slot in Steve's open menu looks the way it does. |
| `/xmenu client Steve` | Check Steve's Java/Bedrock edition, device, controls, and UI style. |
| `/xmenu edit shop:food --auto-reload` | Open the web editor with auto-reload on save. |
| `/xmenu share readonly shop:food` | Create a read-only editor link for builders. |
| `/xvar set event_stock 50` | Set a global variable. |
| `/xvar set double_xp true 2h` | Set a global variable that expires in 2 hours. |
| `/xvar inc event_stock 10` | Add `10` to a global variable. |
| `/xvarp Steve set starter_claimed 1` | Set a per-player variable for Steve. |

**What you see in-game (sample `/xmenu client Steve` output):**

```text
Steve: bedrock (android/mobile, input touch, UI pocket, dialogs bedrock form)
```

## Admin Commands (`/xalimenu`)

Root command: `/xalimenu` (aliases: `/xmenu`, `/menu`). Every subcommand requires `xalimenu.admin`.

### Opening, Reloading, and Inspecting Menus

| Command | Description |
|---|---|
| `/xmenu` | Shows the command help list. |
| `/xmenu list` | Lists every loaded menu by full namespace ID. |
| `/xmenu open <menu> [player [args...]]` | Opens `<menu>` for yourself, or for `[player]` with optional `[args...]`. |
| `/xmenu reload [menu]` | Reloads `config.yml`, `language/<lang>.yml`, and all menus. With `[menu]`, reloads only that file (keeping the old copy if there is an error). Does **not** reload extension jars. |
| `/xmenu info <menu>` | Shows summary info for `<menu>`: kind, title, size, commands, args, item/matrix counts, refresh, pages, animation, Bedrock/dialog settings, triggers, and open gate. |
| `/xmenu validate [menu]` | Checks every menu (or one menu) for syntax and schema (config structure) errors without opening a menu. |
| `/xmenu inspect [player]` | Explains why every slot in `[player]`'s open menu shows what it displays (or summarizes their active dialog, fallback chest, or Bedrock form) plus their client profile. Shows up to `inspect-shown` (default `30`) lines in chat and all lines in console. |
| `/xmenu client [player]` | Shows `[player]`'s detected edition, OS/device, input mode, UI style, and dialog/form support. |

### Web Editor, Sharing, and Import Commands

| Command | Description |
|---|---|
| `/xmenu edit [menu] [--auto-reload]` | Opens an encrypted web editor link with a 12-character session code (or a direct HTTP/offline link). Pass `--auto-reload` (before or after `[menu]`) to reload menus right away on save. |
| `/xmenu edit stop` | Closes your active edit sessions (or all sessions when run from console). |
| `/xmenu share [readonly] [menu]` | Creates a shared editor link whose saves wait in `/xmenu edits` for admin review (or read-only with `readonly`). |
| `/xmenu share stop` | Closes your active shared editor links (or all shared links when run from console). |
| `/xmenu edits` | Lists pending edits waiting for approval (from shared links or IP check holds), flagging privileged actions. |
| `/xmenu edits inspect <id>` | Shows browser IP, hold reason, schema checks, and every privileged action (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, `chat` with commands or placeholders, `dialog-click: RUN_COMMAND`, `json` click events, and addon actions) in edit `<id>`. |
| `/xmenu edits apply <id>` | Validates, backs up the old file to `.conf.bak`, saves, and reloads pending edit `<id>`. Refuses menus too deeply nested to scan safely. |
| `/xmenu edits drop <id>` | Discards pending edit `<id>`. |
| `/xmenu push <menu> <link-or-code>` | Sends a local `<menu>` to another XaliMenu server using its `/xmenu edit` or `/xmenu share` link or 12-character session code (saved into that server's root `menus/` folder). |
| `/xmenu import deluxemenus [overwrite] [folder]` | Converts DeluxeMenus YAML menus into `plugins/XaliMenu/menus/` (see [Importing from DeluxeMenus](#importing-from-deluxemenus)). |

### Extension Commands

| Command | Description |
|---|---|
| `/xmenu extensions [list]` | Lists jar and plugin extensions with version, author, status (`registered`, `waiting for ...`, `skipped`, `failed: ...`), and broken jars. |
| `/xmenu extensions info <extension>` | Shows an extension's source (jar or plugin), description, status, required plugins, and registered items/actions/menus. |
| `/xmenu extensions reload` | Unregisters all extensions, rescans jars in `plugins/XaliMenu/extensions/`, and reloads all menus. |

## Variable Commands (`/xvar` and `/xvarp`)

Global variables use `/xvar` (alias `/var`); per-player variables use `/xvarp` (alias `/varp`). Both require `xalimenu.admin`. `/xvarp` works on both online players and offline players the server has seen before.

| Command | Description |
|---|---|
| `/xvar get <name>` | Shows the value of global variable `<name>`. |
| `/xvar set <name> <value> [time [replace]]` | Sets `<name>` to `<value>`, with optional expiration (`30m`, `1h`, `2d`) and optional `replace` (`true` or `false`, only when `[time]` is given). |
| `/xvar rem <name>` | Deletes global variable `<name>`. |
| `/xvar inc\|dec\|mul\|div <name> <number>` | Exact decimal math on `<name>` (missing variables count as `0`). `mul` and `div` round to 8 decimal places (`HALF_UP`), strip trailing zeros, reject division by zero, and refuse non-numeric values (leaving them unchanged with an error). |
| `/xvarp <player> get\|set\|rem\|inc\|dec\|mul\|div ...` | Same commands for `<player>`'s personal variables. |

### Expiration and Math Examples

Run these one at a time in game or console:

```text
/xvar set booster_active yes 1h30m
/xvar set first_winner Steve 7d false
/xvar set event_pool 100
/xvar inc event_pool 25.5
/xvar mul event_pool 2
/xvarp Steve dec quest_tokens 5
```

- `booster_active` expires automatically after 1 hour and 30 minutes.
- `first_winner` is only written if it is not already set (`replace = false`).
- `event_pool` starts at `100`, increases to `125.5`, and multiplies to `251`.
- `quest_tokens` subtracts `5` from Steve's personal counter.

> [!NOTE]
> Variable names are not case-sensitive. If a `network` variable's database has **not finished connecting since startup**, `/xvar` and `/xvarp` report it as unavailable and leave it unchanged. Once loaded, cached values stay readable during a brief mid-run outage while writes queue and retry automatically.

## Menu-Defined Commands

Menus can define their own commands with `commands = ["jobmenu", "jobmenu browse"]`, `args = ["category", "reason..."]`, and `complete { ... }`:

- **One-word commands** (like `"jobmenu"`) register with Minecraft's command list on startup when `register = true` (default). Newly added one-word commands still run for players right after `/xmenu reload` because XaliMenu intercepts them. However, tab completion, client command highlighting, and removing previously registered commands need a server restart.
- **Multi-word commands** (like `"jobmenu browse"`) and menus with `register = false` are intercepted when typed and work right away on `/xmenu reload`.
- **Overrides**: A menu command takes priority over an existing command with the same name from another plugin.
- **Tab completion**: `complete` maps argument names to fixed words, `@players`, `@worlds`, or `@plugin:name` completers (on registered one-word commands).
- **Input safety**: Player-typed arguments strip `%` and control characters, neutralize color/click formatting in display text, and escape JSON characters inside `json` actions.

## Importing from DeluxeMenus

```text
/xmenu import deluxemenus
/xmenu import deluxemenus overwrite
/xmenu import deluxemenus overwrite plugins/DeluxeMenusBackup
```

- Reads `config.yml` and `gui_menus/` from `plugins/DeluxeMenus` (or `[folder]`) and writes `.conf` menus into `plugins/XaliMenu/menus/`.
- Keeps existing files untouched unless you pass `overwrite`.
- Converts `dynamic_amount` to `amount`, and preserves `damage`, `rarity`, `hide_tooltip`, `enchantment_glint_override`, `trim`, `minimum_requirements`, and older numeric item IDs.
- Notes any unsupported features (`[meta]`, `[placeholder]` commands; `javascript`, `is object`, `has meta` checks) in comments at the top of each file. Unsupported checks become `{ type = "never" }` so imported menus fail safely until reviewed.

## Permissions

| Permission | Default | Grants |
|---|---|---|
| `xalimenu.admin` | OP | All `/xalimenu` (`/xmenu`, `/menu`), `/xvar` (`/var`), and `/xvarp` (`/varp`) commands, plus IP-verified direct saving in the web editor. |

### Quick LuckPerms Setup

```text
/lp group admin permission set xalimenu.admin true
/lp user <player> permission set xalimenu.admin true
/lp group vip permission set myserver.menu.vip true
```

XaliMenu does not hard-code permissions per menu. Restrict any menu, item, button, or trigger with a `permission` condition in its `open`, `view`, or `require` gate:

**File:** `plugins/XaliMenu/menus/vip.conf`
```hocon
title = "&6VIP Lounge"
size = 27
open {
    require = [{ condition = { type = "permission", node = "myserver.menu.vip" } }]
    deny = [{ type = "message", text = "&cYou do not have permission to open this menu." }]
}
```
