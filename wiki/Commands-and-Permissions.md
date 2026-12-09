# Commands and Permissions

This page lists every XaliMenu administration command, variable command, menu-defined command rule, DeluxeMenus import command, and permission node.

## Administration commands (`/xalimenu`)

The root command is `/xalimenu`, with aliases `/xmenu` and `/menu`. All subcommands require `xalimenu.admin`.

| Command | Description |
|---|---|
| `/xmenu` | Shows the command help list. |
| `/xmenu list` | Lists all loaded menus by their full namespace IDs. |
| `/xmenu open <menu> [player] [args...]` | Opens `<menu>` for yourself or `[player]`, optionally passing menu arguments. |
| `/xmenu reload [menu]` | Reloads `config.yml`, `language/<lang>.yml`, and all menus. With `[menu]`, reloads only that menu's file (preserving the old menu if the file has errors). Does **not** reload extension jars. |
| `/xmenu info <menu>` | Displays metadata for `<menu>`: kind (simple/paged/animated/bedrock/dialog), title, size, commands, args, item/matrix counts, refresh, pages, animation, Bedrock config, dialog config, activators, and open gate. |
| `/xmenu validate [menu]` | Checks every menu (or one menu) for schema errors, warnings, and failed loads without opening any menu. |
| `/xmenu inspect [player]` | Explains why every slot in `[player]`'s open menu displays what it shows (or summarizes their active Java dialog, legacy fallback chest, or Bedrock form) alongside their detected client profile. Prints up to `inspect-shown` (default 30) lines in chat and all lines to console. |
| `/xmenu client [player]` | Displays `[player]`'s detected edition, OS/device, input mode, UI profile, and dialog/form support. |
| `/xmenu edit [menu] [--auto-reload]` | Opens a 12-character end-to-end encrypted web editor session (or direct HTTP/offline link). Pass `--auto-reload` (before or after `[menu]`) to reload changed menus automatically on save. |
| `/xmenu edit stop` | Closes active edit sessions created by you (or all edit sessions when run from console). |
| `/xmenu share [readonly] [menu]` | Opens a shared editor link whose saves are held in `/xmenu edits` for admin approval (or read-only with `readonly`). |
| `/xmenu share stop` | Closes active shared editor links. |
| `/xmenu edits` | Lists pending menu edits waiting for approval (from shared links or IP verification holds), including privileged-action warnings. |
| `/xmenu edits inspect <id>` | Inspects pending edit `<id>`: client IP, hold reason, full scan of privileged actions (`console`, `permission`, `group`, `meta`, `gamemode`, `player`, command `chat`), and schema problems. |
| `/xmenu edits apply <id>` | Validates, writes (with `.conf.bak`), and live-reloads pending edit `<id>`. Refuses menus too deeply nested to scan completely. |
| `/xmenu edits drop <id>` | Discards pending edit `<id>`. |
| `/xmenu push <menu> <link-or-code>` | Pushes local menu `<menu>` to another XaliMenu server using that server's `/xmenu edit` or `/xmenu share` link or 12-character code. Written into the target server's root `menus/` folder. |
| `/xmenu import deluxemenus [overwrite] [folder]` | Imports DeluxeMenus YAML menus into `plugins/XaliMenu/menus/` (see [Importing from DeluxeMenus](#importing-from-deluxemenus)). |
| `/xmenu extensions [list]` | Lists all jar and plugin-registered extensions with version, author, and state (`registered`, `waiting for ...`, `skipped`, `failed: ...`) plus broken jars. |
| `/xmenu extensions info <extension>` | Shows an extension's source (jar or plugin), description, state, required plugins, and everything it registered. |
| `/xmenu extensions reload` | Unregisters all extensions, re-reads every jar in `plugins/XaliMenu/extensions/`, and reloads all menus. |

## Variable commands (`/xvar` and `/xvarp`)

Global variables use `/xvar` (alias `/var`) and per-player variables use `/xvarp` (alias `/varp`). Both require `xalimenu.admin`. Player targets on `/xvarp` work for both online players and offline players cached by the server.

| Command | Description |
|---|---|
| `/xvar get <name>` | Prints the value of global variable `<name>`. |
| `/xvar set <name> <value> [time] [replace]` | Sets `<name>` to `<value>`, with optional expiry (`30m`, `1h`, `2d`) and optional `replace` boolean (`true`/`false`). |
| `/xvar rem <name>` | Removes global variable `<name>`. |
| `/xvar inc\|dec\|mul\|div <name> <number>` | Performs exact decimal arithmetic on `<name>` (missing variables count as `0`; `mul`/`div` keep 8 decimal places). |
| `/xvarp <player> get\|set\|rem\|inc\|dec\|mul\|div ...` | Same operations scoped to `<player>`'s personal variables. |

> [!NOTE]
> Variable names are case-insensitive. If a variable belongs to the `network` store and the shared database is not yet connected, `/xvar` and `/xvarp` report it unavailable and change nothing.

## Menu-defined commands

Every menu can declare `commands = ["jobs", "jobs browse"]`, `args = ["category", "reason..."]`, and `complete { ... }`:

- **One-word entries** (`"jobs"`) are registered with Brigadier at server startup when `register = true` (default). Adding or removing a registered one-word command requires a server restart (XaliMenu logs a warning on `/xmenu reload` when registered command labels change).
- **Multi-word entries** (`"jobs browse"`) and any menu with `register = false` are intercepted when typed without registering a Brigadier root command.
- **Takeover**: A menu command takes precedence over an existing command from another plugin with the same label.
- **Tab completion**: `complete` maps argument names to literal words, `@players`, `@worlds`, or `@plugin:name` custom completers (works on registered one-word commands).
- **Argument sanitization**: Player-typed arguments have `%` and control characters stripped, formatting neutralized in displayed text, and JSON characters escaped inside `json` actions.

## Importing from DeluxeMenus

```console
user $ /xmenu import deluxemenus
user $ /xmenu import deluxemenus overwrite
user $ /xmenu import deluxemenus overwrite plugins/DeluxeMenusBackup
```

- Reads `config.yml` and `gui_menus/` from `plugins/DeluxeMenus` (or the specified `[folder]`) and writes `.conf` files into `plugins/XaliMenu/menus/`.
- Existing files are skipped unless `overwrite` is passed.
- Converts `dynamic_amount` to `amount`, carries over `damage`, `rarity`, `hide_tooltip`, `enchantment_glint_override`, `trim`, `minimum_requirements`, and legacy numeric material IDs.
- Unsupported DeluxeMenus features (`[meta]`, `[placeholder]` commands; `javascript`, `is object`, and `has meta` requirements) are listed as comments at the top of each generated file. Unsupported requirements become `{ type = "never" }` so imported menus fail closed rather than opening for everyone.

## Permissions

| Permission | Default | Grants |
|---|---|---|
| `xalimenu.admin` | OP | Access to all `/xalimenu` (`/xmenu`, `/menu`), `/xvar` (`/var`), and `/xvarp` (`/varp`) subcommands, plus IP-verified direct saving in the web editor. |

XaliMenu does not hard-code per-menu permission nodes. Instead, restrict any menu, item, button, or activator using a `permission` condition inside its `open`, `view`, or `require` gate:

```hocon
open {
    require = [{ condition = { type = "permission", node = "myserver.menu.vip" } }]
    deny = [{ type = "message", text = "&cYou do not have permission to open this menu." }]
}
```
