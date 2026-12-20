# Live tests

**The live tests** run XaliMenu on a real Folia (or Paper) server with a Node.js Minecraft bot (mineflayer) acting as the player. They do not run during `./gradlew test`. Use them by hand to verify changes that unit tests and mocks cannot catch.

## Contents

- [Installation](#installation): [Requirements](#requirements), [Setting up](#setting-up)
- [Usage](#usage): [Setup variables](#setup-variables), [Bot variables](#bot-variables), [The scripts](#the-scripts)
- [Why the setup is odd](#why-the-setup-is-odd)
- [See also](#see-also)

## Installation

### Requirements

- **Node.js and npm** (to run mineflayer, which `setup.sh` installs into `$XM_DIR/bot`) and **Python 3** (used by `bot/nbt.py`).
- **`JAVA_HOME`** pointing at a valid JDK. If unset or invalid, `setup.sh` falls back to `/opt/openjdk-bin-25`, so export `JAVA_HOME` first.
- **A dev server in `run/folia`** (see [Dev Servers and Publishing](../../xali-gradle/wiki/Dev-Servers-and-Publishing.md)): `setup.sh` copies its Folia jar and libraries.

### Setting up

```console
user $ menu/live/setup.sh
user $ menu/live/server.sh start
user $ node /tmp/xm-live/bot/act.js > /tmp/xm-live/act.txt; cat /tmp/xm-live/act.txt
user $ menu/live/server.sh stop
```

## Usage

The test server runs in offline mode (no Mojang authentication) and is meant to be thrown away after testing. Do not pipe a bot's output into `head`—closing the pipe stops the bot early.

### Setup variables

Set these environment variables before running `setup.sh` (and `server.sh`):

| Variable | Default | Effect |
|---|---|---|
| `XM_DIR` | `/tmp/xm-live` | Directory where the temporary server and bot files are placed. |
| `XM_PORT` | `25599` | Port the test server listens on. |
| `XM_PAPER=<jar>` | dev server's Folia | Run a Paper jar instead of Folia (needed for plugins like DeluxeMenus that do not support Folia). |
| `XM_VERSION=<ver>` | newest Folia in `run/folia` | Pick a specific Folia version from `run/folia` (for example, `26.3`) instead of the newest one. |
| `XM_PLUGINS="Name ..."` | none | Copy extra plugins from `run/folia/plugins` by jar filename prefix (for example, `"FancyNpcs SkinsRestorer"`). |
| `XM_RELAY=<url>` | none | Sets `editor.relay.url` in `config.yml` for testing `/xmenu edit` and `/xmenu share` through a relay. |
| `XM_EDITOR=1` | off | Turns on the direct HTTP web editor endpoint (`editor.enabled: true`). Tune with `XM_EDITOR_PORT` (default `8123`), `XM_EDITOR_PACK` (path to a pack zip), and `XM_GLYPHS` (a Nexo or Oraxen glyphs folder). |
| `XM_PACK_URL=<url>` | none | Sets `editor.pack-url` in `config.yml` to a public URL where a resource pack zip is hosted. |
| `XM_ADDON=1` | off | Builds and installs `addon/XmDemo.java`, a demo Java plugin that adds an activator, `/xmsave`, `/xmdump` (used by the duplication bots), and its own menu folder (`xmdemo:greeting`). |
| `XM_EXTENSION=1` | off | Builds `extension/DemoExtension.java` (a PlaceholderAPI extension) into `plugins/XaliMenu/extensions/demo.jar`. |
| `XM_ESSENTIALS=<jar>` | none | Installs the given EssentialsX jar (use a Folia build on Folia), the [`menu-ext/essentials`](../../menu-ext/README.md) jar (build it first with `scripts/xali build menu-ext --jar`) as `plugins/XaliMenu/extensions/essentials.jar`, and its bot scripts. |

### Bot variables

Some bot scripts accept extra environment variables when you run them:

| Variable | Used by | Default | Effect |
|---|---|---|---|
| `XM_MODES` | `bot/clicks.js` | `survival,creative` | Comma-separated game modes to test. |
| `XM_ONLY` | `bot/hacked.js` | all parts | Comma-separated list of test parts to run. |
| `XM_VERSIONS` | `bot/legacy.js` | `1.8.9,1.12.2,1.16.5,1.17.1,1.21.4,26.1` | Comma-separated Minecraft client versions to test through ViaVersion. |
| `XM_MENUS` | `bot/legacy.js`, `bot/compare.js` | `xdupe,xdupea,xp` (legacy); `basics_menu,advanced_menu,requirements_menu` (compare) | Comma-separated menu commands or names to test. |
| `XM_MODE` | `bot/inventory.js` | `run` | Set to `saved` to save player data while the overlay menu is open (`XM_ADDON=1`) and verify only real items are written to disk. |
| `XM_OP` | `bot/compare.js` | op `Tester` | Set to `false` to deop `Tester` instead of opping it before comparing DeluxeMenus and XaliMenu. |
| `XM_READONLY` | `bot/relay.js` | off | Set to `1` to run `/xmenu share readonly` and verify saves are refused. |
| `XM_WEB` | `bot/relay.js` | `../../editor/web` | Path to `menu/editor/web` when running `relay.js` from the copied `$XM_DIR/bot` folder. |

### The scripts

To test a plugin other than XaliMenu, copy its newest jar from `build/libs/<module>/` into `$XM_DIR/server/plugins` before running `server.sh start`, and add a bot script in `bot/`.

| Script | Menu | What it tests |
|---|---|---|
| `bot/clicks.js` | `dupe`, `dupea` | Sends every gesture from the [click matrix](../DUPLICATION.md#test-matrix) as raw packets in survival and creative mode (`XM_MODES`). Verifies nothing moves and only the five button clicks run actions. Needs `XM_ADDON=1`. |
| `bot/hacked.js` | `dupe`, `dupea`, `dupepages`, `lectern`, `p` | Simulates a [modified client](../DUPLICATION.md#modified-clients): click floods, disconnecting with clicks in flight, stale hidden buttons, reloads while open, failing deposit actions, lectern buttons, and creative echoes. Needs `XM_ADDON=1` (`p` also needs PacketEvents or ProtocolLib). |
| `bot/legacy.js` | `dupe`, `dupea`, `p` | Tests older clients through ViaVersion, ViaBackwards, and ViaRewind (`XM_PLUGINS="ProtocolLib ViaVersion ViaBackwards ViaRewind"`). Checks that server state is unchanged and matches what the client sees. |
| `bot/act.js` | `t` (`/xt`) | Tests built-in actions: give/take/clear items, potions, teleport, gamemode, health/food, levels, titles, boss bars, books, particles, `run-for`, `random`, and chat `input` prompts (including cancel word and timeout). |
| `bot/text.js` | `u` (`/xu`) | Tests `input` prompts using raw client packets for both anvil menus and Java 1.21.6+ dialogs (invalid input, valid input, closing/canceling, timeout, and item safety). Add ViaVersion to test version detection. |
| `bot/deposit.js` | `d` (`/xd`) | Tests `accept` deposit slots: taking 2 items at a time from the cursor, refusing the leftover 1, refusing wrong items, aborting vs succeeding actions, shift-click deposits, and inventory state after close. |
| `bot/cond.js` | `c` (`/xc`) | Tests conditions (`free-slots`, `held-item`, `gamemode`, `cooldown`, variables) by checking which `view`-gated items appear after each state change. |
| `bot/livevars.js` | `v` (`/xv`) | Tests automatic redraws when variables change from the console (no `refresh` needed): `update` items redraw immediately while static items do not. Needs PlaceholderAPI and `op Tester`. |
| `bot/inventory.js` | `p` (`/xp`) | Tests drawing items in the player's own inventory (needs PacketEvents or ProtocolLib): clicking overlay slots vs real slots, variable updates, `view` gates, and restoring real items on close. Use `XM_MODE=saved` with `XM_ADDON=1` to inspect saved player data on disk. |
| `bot/inventory-rejoin.js` | `p` (`/xp`) | Gives a known inventory, clicks and shift-clicks while an overlay menu is open, closes it, reconnects, and checks that the inventory matches both client-side and server-side (`SAME`). |
| `bot/props.js` | `i` (`/xi`) | Gives one item for every item property; inspect the saved player data afterward with `python3 bot/nbt.py <server>/world/players/data/<uuid>.dat` (Folia has no `/data` command for entities). |
| `bot/complete.js` | `a` (`/xa`) | Tests tab completion of menu `args` from `complete` (`@players`, fixed words, and trailing `...` arguments). |
| `bot/addon.js` | `e` (`/xe`) | Tests a custom addon activator from `addon/XmDemo.java` (`XM_ADDON=1`): `/xmwave` fires it with values, testing matching, gates, `cancel`, and rejected keys. |
| `bot/namespaces.js` | `menus/shop/` and `XmDemo` | Tests [namespaces](../wiki/Menu-Format.md#namespaces) (`XM_ADDON=1`, `op Tester`): tab completion, nested folders (`shop/deeper:more`), plugin folders (`xmdemo:greeting`), bare names, letter casing, missing namespaces, and `/xmenu list`. |
| `bot/extension.js` | `x` (`/xx`) | Tests `extension/DemoExtension.java` (`XM_EXTENSION=1`): `demo:join` activator, `demo:papi` condition, `demo:say` action, `/xmenu extensions` status/info/reload, and clean failure when the jar is removed. |
| `bot/essentials.js`, `bot/kits.js` | `essentials:*`, `kits:*` | Tests the [EssentialsX extensions](../../menu-ext/wiki/EssentialsX-Extension.md) and their shipped menus (`XM_ESSENTIALS=<jar>`; `op Tester` for admin checks, `node bot/kits.js nonop` for permission gates). |
| `bot/layout.js` | `l` (`/xl`) | Tests a menu `matrix` (`cells` and `map`) and checks the item in every slot. |
| `bot/npc.js` | `n` (`/xn`) | Tests FancyNpcs `npc` activators by spawning an NPC and left/right-clicking it (`XM_PLUGINS=FancyNpcs`). |
| `bot/skin.js` | `s` (`/xs`) | Tests `skin` and `skin-reset` with SkinsRestorer (`XM_PLUGINS=SkinsRestorer`), including missing skins. |
| `bot/compare.js` | imported DeluxeMenus | Opens menus in both DeluxeMenus and XaliMenu and prints differences. Needs Paper (`XM_PAPER=<paper jar>`), `XM_PLUGINS=DeluxeMenus`, and `/xmenu import deluxemenus` run first (`dm/compare_menu.yml` covers most options). |
| `bot/region.js` | `r` (`/xr`) | Tests WorldGuard `region-enter`/`region-leave` activators and the `region` condition (`XM_PLUGINS="FastAsyncWorldEdit worldguard"` on Paper). |
| `bot/editor.js` | none | Joins, runs `/xmenu edit` (`XM_EDITOR=1`, `op Tester`), prints the link, and stays online so `curl` can test endpoints like `POST /v1/elements` for a live player. Exits when stdin closes. |
| `bot/nexo.js` | `nx` (`/xnx`) | Tests Nexo custom items (`item_model`, names, counts, and missing-item warnings). Copy Nexo into plugins and set `pack.dispatch.send_pre_join: false` and `mandatory: false` in Nexo's `settings.yml` so the bot is not kicked. |
| `bot/relay.js` | none | Tests `/xmenu share` through a running `node menu/relay/relay.js` (`XM_RELAY=<url>`, `op Tester`) using the web editor's own `relay.js` client: reads menus, tests held saves (or `403` with `XM_READONLY=1`), and runs `/xmenu edits`, `apply`, and `drop`. |
| `bot/tools.js` | `c` | Runs `/xmenu inspect`, `info`, `validate`, and `reload <menu>` (check `server/server.log` for output). |

The test menus live in `menus/`. `i.conf` includes one intentional error so `/xmenu validate` has something to report.

## Why the setup is odd

- **Protocol patching:** Mineflayer speaks protocol 775 (Minecraft 26.1) while the dev Folia server speaks 776 (26.2). `setup.sh` maps the 26.1 protocol data to number 776 so the bot can join cleanly (`hideErrors` silences harmless packet warnings).
- **Local `util` libraries:** XaliMenu downloads `com.xalitoria.util:paper` (plus `common`, `strings`, and `color`) at runtime using the workspace's version, which may not be published yet. `setup.sh` copies the freshly built workspace jars straight into the server's library folder so the loader finds them.
- **Item names:** Mineflayer reports Minecraft 26.1 item names, while window titles and custom names match the server.
- **Stopping the server:** Always stop the server with `server.sh stop`—never kill it with `pkill -f`.

## See also

- [XaliMenu](../README.md) — the plugin these scripts test
- [Web editor](../editor/README.md) and [relay](../relay/README.md) — exercised by `bot/editor.js` and `bot/relay.js`
- [Dev Servers and Publishing](../../xali-gradle/wiki/Dev-Servers-and-Publishing.md) — how the shared dev servers are set up
