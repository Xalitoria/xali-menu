# Commands and Permissions

This page documents common command usage, `/xalimenu` administration commands, `/xvar` and `/xvarp` variable commands, menu-defined commands, DeluxeMenus import, and permissions.

## Common command examples

```text
/xmenu open example                       # Open a menu for yourself
/xmenu open shop:food Steve               # Open a namespaced menu for another player
/xmenu open profile Steve Alex            # Open a menu for Steve with argument "Alex"
/xmenu validate                           # Check all menu files for schema errors/warnings
/xmenu validate shop:food                 # Validate a single menu
/xmenu reload shop:food                   # Reload only one menu file
/xmenu inspect Steve                      # Explain every slot (or active dialog/form) Steve sees
/xmenu client Steve                       # Show Steve's detected edition, OS, input, and UI profile
/xmenu edit shop:food --auto-reload       # Open the web editor with automatic reload on save
/xmenu share readonly shop:food           # Create a read-only share link for builders
/xvar set event_stock 50                  # Set a global variable
/xvarp Steve set starter_claimed 1        # Set a per-player variable
```

## Administration commands (`/xalimenu`)

Root command: `/xalimenu` (aliases: `/xmenu`, `/menu`). All subcommands require `xalimenu.admin`.

| Command | Description |
|---|---|
| `/xmenu` | Prints the command help list. |
| `/xmenu list` | Lists all loaded menus by full namespace ID. |
| `/xmenu open <menu> [player] [args...]` | Opens `<menu>` for yourself or `[player]` with optional menu arguments. |
| `/xmenu reload [menu]` | Reloads `config.yml`, `language/<lang>.yml`, and all menus. With `[menu]`, reloads only that file (keeping the previous menu if parsing fails). Does **not** reload extension jars. |
| `/xmenu info <menu>` | Prints metadata for `<menu>`: kind, title, size, commands, args, item/matrix counts, refresh, pages, animation, Bedrock config, dialog config, activators, and open gate. |
| `/xmenu validate [menu]` | Checks every menu (or one menu) for schema errors, warnings, and failed loads without opening a menu. |
| `/xmenu inspect [player]` | Explains why each slot in `[player]`'s open menu shows what it displays (or summarizes their active Java dialog, legacy fallback chest, or Bedrock form) alongside their client profile. Prints up to `inspect-shown` (default `30`) lines in chat and all lines to console. |
| `/xmenu client [player]` | Shows `[player]`'s detected edition, OS/device, input mode, UI profile, and dialog/form support. |
| `/xmenu edit [menu] [--auto-reload]` | Creates a 12-character encrypted web editor link (or direct HTTP/offline link). Pass `--auto-reload` (before or after `[menu]`) to reload automatically on save. |
| `/xmenu edit stop` | Closes active edit sessions created by you (or all sessions when run from console). |
| `/xmenu share [readonly] [menu]` | Creates a shared editor link whose saves are held in `/xmenu edits` for admin review (or read-only with `readonly`). |
| `/xmenu share stop` | Closes active shared editor links. |
| `/xmenu edits` | Lists pending edits awaiting approval (from shared links or IP verification holds), with privileged-action warnings. |
| `/xmenu edits inspect <id>` | Shows client IP, hold reason, schema issues, and all privileged actions (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, command `chat`) in edit `<id>`. |
| `/xmenu edits apply <id>` | Validates, writes (backing up to `.conf.bak`), and live-reloads pending edit `<id>`. Refuses menus too deeply nested to scan completely. |
| `/xmenu edits drop <id>` | Discards pending edit `<id>`. |
| `/xmenu push <menu> <link-or-code>` | Pushes local `<menu>` to another XaliMenu server using its `/xmenu edit` or `/xmenu share` link or 12-character code (written to the target server's root `menus/` folder). |
| `/xmenu import deluxemenus [overwrite] [folder]` | Imports DeluxeMenus YAML menus into `plugins/XaliMenu/menus/` (see [Importing from DeluxeMenus](#importing-from-deluxemenus)). |
| `/xmenu extensions [list]` | Lists jar and plugin-registered extensions with version, author, state (`registered`, `waiting for ...`, `skipped`, `failed: ...`), and broken jars. |
| `/xmenu extensions info <extension>` | Shows an extension's source (jar or plugin), description, state, required plugins, and registered components. |
| `/xmenu extensions reload` | Unregisters all extensions, re-reads jars in `plugins/XaliMenu/extensions/`, and reloads all menus. |

## Variable commands (`/xvar` and `/xvarp`)

Global variables use `/xvar` (alias `/var`); per-player variables use `/xvarp` (alias `/varp`). Both require `xalimenu.admin`. `/xvarp` accepts both online players and offline players cached by the server.

| Command | Description |
|---|---|
| `/xvar get <name>` | Prints the value of global variable `<name>`. |
| `/xvar set <name> <value> [time] [replace]` | Sets `<name>` to `<value>`, with optional expiry (`30m`, `1h`, `2d`) and optional `replace` (`true`/`false`). |
| `/xvar rem <name>` | Removes global variable `<name>`. |
| `/xvar inc\|dec\|mul\|div <name> <number>` | Exact decimal arithmetic on `<name>` (missing variables count as `0`; `mul`/`div` keep 8 decimal places). |
| `/xvarp <player> get\|set\|rem\|inc\|dec\|mul\|div ...` | Same operations scoped to `<player>`'s personal variables. |

> [!NOTE]
> Variable names are case-insensitive. If a `network` variable's shared database is disconnected, `/xvar` and `/xvarp` report it unavailable and change nothing.

## Menu-defined commands

Menus can declare `commands = ["jobs", "jobs browse"]`, `args = ["category", "reason..."]`, and `complete { ... }`:

- **One-word entries** (`"jobs"`) register with Brigadier at server startup when `register = true` (default). Adding or removing registered one-word commands requires a server restart (XaliMenu warns on `/xmenu reload` when labels change).
- **Multi-word entries** (`"jobs browse"`) and menus with `register = false` are intercepted when typed without Brigadier registration and take effect on reload.
- **Takeover**: A menu command overrides an existing command with the same label from another plugin.
- **Tab completion**: `complete` maps argument names to literal words, `@players`, `@worlds`, or `@plugin:name` custom completers (on registered one-word commands).
- **Argument sanitization**: Player-supplied arguments have `%` and control characters stripped, formatting neutralized in displayed text, and JSON characters escaped inside `json` actions.

## Importing from DeluxeMenus

```text
/xmenu import deluxemenus
/xmenu import deluxemenus overwrite
/xmenu import deluxemenus overwrite plugins/DeluxeMenusBackup
```

- Reads `config.yml` and `gui_menus/` from `plugins/DeluxeMenus` (or `[folder]`) and writes `.conf` files to `plugins/XaliMenu/menus/`.
- Skips existing files unless `overwrite` is passed.
- Converts `dynamic_amount` to `amount`, and preserves `damage`, `rarity`, `hide_tooltip`, `enchantment_glint_override`, `trim`, `minimum_requirements`, and legacy numeric material IDs.
- Lists unsupported features (`[meta]`, `[placeholder]` commands; `javascript`, `is object`, `has meta` requirements) in comments at the top of each generated file. Unsupported requirements become `{ type = "never" }` so imported menus fail closed.

## Permissions

| Permission | Default | Grants |
|---|---|---|
| `xalimenu.admin` | OP | All `/xalimenu` (`/xmenu`, `/menu`), `/xvar` (`/var`), and `/xvarp` (`/varp`) commands, plus IP-verified direct saving in the web editor. |

### Quick LuckPerms setup

```text
/lp group admin permission set xalimenu.admin true
/lp user <player> permission set xalimenu.admin true
/lp group vip permission set myserver.menu.vip true
```

XaliMenu does not hard-code per-menu permissions. Restrict any menu, item, button, or activator with a `permission` condition inside its `open`, `view`, or `require` gate:

**File:** `plugins/XaliMenu/menus/vip.conf`
```hocon
open {
    require = [{ condition = { type = "permission", node = "myserver.menu.vip" } }]
    deny = [{ type = "message", text = "&cYou do not have permission to open this menu." }]
}
```
