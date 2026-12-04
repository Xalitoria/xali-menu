# Inventory-menu duplication glitches

Research notes for whoever audits or hardens XaliMenu's click handling next: the known ways that a menu (a custom inventory window on a Bukkit
server) has been made to duplicate, lose or hand out items, what each one needs, and where XaliMenu stands against it.
[Measured on a live server](#measured-on-a-live-server) says what has been tried against the plugin since, and what it found; it wins over any
*Status* further down.

Written 2026-11-27 against XaliMenu 0.6.0 on Paper and Folia 26.x. Read [`README.md`](README.md) ("Slots that take an item", "How a menu behaves")
for what the plugin promises, and [`CONTRIBUTING.md`](CONTRIBUTING.md) for how to test a change.

**Why this exists.** The owner wants menus to work for clients back to Minecraft 1.8.9 on servers that run ViaVersion (with ViaBackwards and
ViaRewind), and wants servers that run Via protected from the glitches below. The README does not promise old clients yet; it only says that
ViaVersion tells `input` which version a client is. That goal makes [group I](#i-older-clients-through-viaversion) the part of this page most
likely to matter in production: a menu cancels *every* click, and a cancelled click is what a translated old client handles worst.

## Contents

- [Measured on a live server](#measured-on-a-live-server): [Setup](#setup), [Holes found](#holes-found), [What held](#what-held), [Modified clients](#modified-clients), [Still open](#still-open)
- [How far to trust this page](#how-far-to-trust-this-page)
- [Vocabulary](#vocabulary)
- [How XaliMenu handles a click today](#how-xalimenu-handles-a-click-today)
- [The catalog](#the-catalog): [A](#a-clicks-that-a-plugin-forgot-to-cancel), [B](#b-event-order-and-the-life-of-a-window), [C](#c-one-gesture-run-twice), [D](#d-windows-with-logic-of-their-own), [E](#e-the-client-and-the-protocol), [F](#f-bedrock-and-geyser), [G](#g-persistence-and-crashes), [H](#h-values-that-a-menu-can-be-made-to-create), [I](#i-older-clients-through-viaversion)
- [Findings in XaliMenu today](#findings-in-xalimenu-today)
- [Test matrix](#test-matrix)
- [Hardening backlog](#hardening-backlog)
- [Out of scope](#out-of-scope)
- [Sources](#sources)

## Measured on a live server

Run on 2026-12-02 (0.10.1), 2026-12-03 (0.11.0), and 2026-12-04 (Paper standalone, Velocity, PacketEvents, ping spoofing). This section is newer than the rest of the page.

### Setup

Folia 26.2-7, Paper 26.2-135, and Paper 26.3-273 (standalone and behind Velocity 4.2.0-30 / 4.3.2-SNAPSHOT with two backends), XaliMenu 0.10.1 / 0.11.0, ProtocolLib and PacketEvents 2.14.0, mineflayer 4.39; for `legacy.js` also ViaVersion 5.12.3, ViaBackwards 5.12.3 and ViaRewind 4.2.0 (and ViaVersion/ViaBackwards 5.12.4 on 26.3); for the Bedrock/Geyser runs Geyser-Spigot 2.12.1 + floodgate-spigot 2.2.5 (standalone, native 26.3) and Geyser-Velocity 2.12.1 + floodgate-velocity 2.2.5 + floodgate-spigot 2.2.5 (Velocity); for ping spoofing a local latency/Blink TCP proxy (200 ms RTT + TCP burst flushing) with delayed `keep_alive` responses (`player.ping` 1000–1700 ms). Every
assertion is on what the server holds (`/xmdump` of `live/addon/XmDemo.java`: inventory, cursor, ender chest, items on the
ground, and the display mark), never on what the bot believes.

| Script | Checks | Result |
|---|---|---|
| `live/bot/clicks.js` | The [test matrix](#test-matrix)'s gestures as hand-made packets, on a button, an own stack and outside; with and without `accept` slots; survival and creative | 128 of 128 pass |
| `live/bot/hacked.js` | What a [modified client](#modified-clients) does, failing/aborting deposit actions, offhand `clear-items`, `chance`-sibling gates, creative anvil paper, input prompt reloads | 8 holes found and fixed (3 in 0.10.1, 5 in 0.11.0), then all pass |
| `live/bot/legacy.js` | Clients 1.8.9, 1.12.2, 1.16.5, 1.17.1, 1.21.4 and current on menus `dupe`, `dupea` and `p`: server unchanged, and the client's view equal to it after each gesture | 180 of 180 pass |
| Round 2 probes (0.11.0) | 12 non-chest container types (`workbench` through `crafter`) + special packets, 6-region Folia race (`GLOBAL` cooldown & bounded `DEC`), Geyser-Spigot + Floodgate boot + 17 live Bedrock form/picker/overlay/deposit checks | Folia stock race reproduced (1/25 dual wins) and closed (0/25 with `min = "0"`); all 12 container types and all 17 Bedrock/Geyser checks pass |
| Paper standalone + Velocity + ping-spoof probes | Paper 26.2 standalone (`Geyser-Spigot` + `floodgate-spigot` + `ProtocolLib`), Velocity 4.2.0 (`Geyser-Velocity` + `floodgate-velocity`) + 2 Paper backends (`lobby` ProtocolLib, `survival` PacketEvents 2.14.0), 1000–1700 ms KeepAlive ping spoofing + 200 ms RTT + Blink bursts, `connect` server-switch clicks, cursor-on-switch, dynamic-title overlays, Bedrock cross-cooldown & 2-tick deferred form/picker races | 5 issues found and fixed (see below), then 12/12 standalone + 26/26 Velocity pass |
| Paper 26.3 + Velocity 4.3.2 + Mobile Pocket UI probes | Paper 26.3-273 standalone (native Geyser 2.12.1) and Velocity 4.3.2-SNAPSHOT + 2 Paper 26.3 backends (ProtocolLib vs PacketEvents 2.14.0), ping spoofing (1003–1123 ms), mobile auto-form `inventory-slots` & PUA-only lore lines, Pocket UI partial/rejected deposit cursor traps | Outdated ProtocolLib 5.5.0 breakage on 26.3 now degrades cleanly with 1 warning (PacketEvents 2.14.0 passes 10/10 with 0 errors); all 4 mobile Bedrock issues fixed and verified |
| Paper 26.3 + ViaVersion/ViaBackwards 1.13–26.3 audit (0.12.0) | Paper 26.3-273 + ViaVersion 5.12.4-SNAPSHOT + ViaBackwards 5.12.4-SNAPSHOT + PacketEvents 2.14.0: `legacy.js` across `1.13.2`, `1.16.5`, `1.17.1`, `1.20.4` on `xdupe`, `xdupea`, `xp` (120/120 pass); plus targeted live probes on `1.13.2`, `1.16.5`, `1.20.4`, `1.21.1` for styled items (`i.conf`, I5), anvil prompts (`input` mode `ANVIL`, I6), out-of-band `block_dig` hand swaps, cursor deposits, and death-while-open | 9 additional duplication/desync/bypass vectors hardened (see below); 120/120 legacy matrix checks and all 16/16 targeted probes pass |

### Holes found

All eight were reproduced on a live Folia server, fixed in 0.10.1 or 0.11.0, and covered by unit and live tests.

| Hole | What happened | Fix |
|---|---|---|
| **A hidden button stayed live** (`hacked.js` part `stale`, 0.10.1) | A once-only reward behind a `view` gate, with no `refresh`: four clicks half a second apart gave four rewards. No modified client needed. | The slot's `view` gates are asked again at the click (`MenuView.stillShows`); the same for deposits, drawn-over inventory slots and Bedrock forms. |
| **A failing action refunded the item and kept the reward** (`broken`, 0.10.1) | `then = [potion (no such effect), give-item]` in an `accept`: three shift-clicks gave three emeralds and cost nothing, since a failure returned the item but let the rest of the list run. By the same rule a `money take` that *threw* was followed by what it paid for (from the code; not reproduced). | A failure ends `then`, and returns the item only if nothing committing had run before it. A failing action that takes something ends any list. |
| **A window survived a reload** (`reload`, 0.10.1) | A window opened before `/xmenu reload` kept running the old file's actions, for as long as the client kept it. | A window whose menu changed or is gone closes at its next click without running anything. |
| **An abort after a reward refunded a deposit** (`depositAbort`, 0.11.0) | In an `accept` slot's `then`, a full-inventory `give-item (overflow = ABORT)`, `take-item`, `stop`, or an abort after `delay(give-item)` returned the offered item while keeping the emerald already given (pure vanilla). | `runDeposit` tracks whether a committing/granting action (`commitsDeposit`) has run; any abort or failure after one keeps the item and logs a warning, while aborts before any granting action still refund. |
| **Offhand/armor bypassed `clear-items` after `item` condition** (`offhandClear`, 0.11.0) | Putting 1 diamond in the offhand passed `item` (`inventory.contents`) while `clear-items` only cleared `storageContents` (0..35): 3 clicks gave 3 emeralds and kept the diamond (infinite vanilla dupe). | `take-item` and filtered `clear-items` scan `inventory.contents` (storage, armor and offhand), and `Filter` + `Conditions.Item` reject menu display items. |
| **A `chance` sibling disabled `view` recheck on the slot** (`chanceSibling`, 0.11.0) | A priority-0 item with a `chance` gate in the same slot as a priority-1 once-only reward short-circuited `stillPicks` to `true`, letting the once-only button give 3 gold ingots from 3 clicks. | `stillPicksItem` always checks the shown item's own `stillHolds` and checks all higher-priority non-random siblings without re-rolling `chance` siblings. |
| **Creative client placed marked anvil paper while open** (`inputPrompt`, 0.11.0) | Sending `set_creative_slot` with `xalimenu:anvil_input` paper while an anvil prompt was open put the paper into slot 0 before close. | `Anvils` now blocks `InventoryCreativeEvent` and non-anvil clicks on marked papers and sweeps on next tick. |
| **Pending `input` prompts survived `/xmenu reload`** (`inputPrompt`, 0.11.0) | Editing a menu to remove a reward and running `/xmenu reload` while a chat/anvil/dialog/form prompt was waiting still ran the old `then` on submit. | `Prompt` snapshots the loaded `Menu` and `Inputs.submit`/`expire` skip stale prompts if the menu changed or was removed (or the player disconnected). |

Also fixed in 0.10.1: the startup line left ViaBackwards out, since it enables after XaliMenu.
Also fixed in 0.11.0:
- **Folia multi-region races**: reproduced 1/25 dual wins across 6 Folia regions on `compare + variable DEC` stock; `cooldown` now defaults to `replace = false` (one-step atomic claim) and `variable` numeric ops accept atomic `min`/`max` bounds (0/25 dual wins with `min = "0"`).
- **Bedrock / Geyser hardening**: `BedrockHooks.detect` uses a composite Floodgate + Geyser bridge when both are installed (detecting Java-account Bedrock players) and handles null APIs during post-world boot; `BedrockPlanner` keeps `accept` deposit menus as inventories under `touch-form`/`always-form`; `BedrockForms` uses per-form one-shot `AtomicBoolean` guards, online checks, and `stillPicksItem` sibling checks; `MenuClicks.needsResyncAfterCancel` and `Anvils` resync Bedrock players after cancelled clicks; `MenuManager`, `MenuListener`, and `Social.Input` defer Bedrock forms by 2 ticks after closing a chest inventory to avoid Geyser `USER_BUSY` drops.
- **Paper standalone, Velocity, PacketEvents, and ping-spoofing fixes**:
  - **Velocity `connect` transfer clicks**: `Actions.Connect` previously left the menu open while Velocity negotiated the backend transfer, letting a lagged or ping-spoofing client click reward/deposit buttons mid-handoff. `Actions.Connect` now calls `MenuManager.detachAndClose`, synchronously marking `MenuView.closing = true`, closing Bedrock forms, and closing the inventory window; `MenuListener.onClick` checks `isCurrent(view)` before deposit pass-through.
  - **Unified inventory + Bedrock click cooldown**: `MenuListener` and `BedrockForms` now share `MenuManager.allowClick(player)` (cleared only on quit), and opening an inventory menu calls `bedrockForms.close(player)` instead of `left(player)` so switching between forms and chests cannot bypass `click-cooldown`.
  - **Deferred Bedrock form and action-picker races**: `MenuManager` tracks a per-player monotonic open token (`nextOpenToken` / `isCurrentToken`); deferred 2-tick Bedrock form opens and action pickers abort if another menu opened, closed, transferred, or reloaded during the delay.
  - **Overlay unbound by dynamic title updates (ProtocolLib & PacketEvents)**: `Overlay.onOtherWindowOpened` keeps the overlay bound when Paper's `InventoryView.setTitle` resends `OPEN_WINDOW` with the same `windowId`, and `MenuListener.onClose` always sweeps display items on close (including overlay menus).
  - **Paper 26.3 packet-backend resilience**: outdated ProtocolLib builds (`5.5.0-SNAPSHOT`) fail with `NoSuchMethodException: CraftItemStack.asCraftMirror(ItemStack)` on 26.3; `Screens.backendFailed` catches rewrite failures, logs one actionable warning, and disables the broken backend instead of throwing on every packet (`PacketEvents 2.14.0` works cleanly on 26.3).
  - **Mobile (Bedrock Touch / Pocket UI) parity**: `BedrockForms.showSimple` now includes `inventory-slots` buttons and strips PUA glyphs before choosing the first non-blank lore line; `MenuListener.schedulePocketCursorReturn` returns partial or rejected deposit stacks from Pocket UI's invisible server-side cursor back into `player.inventory` on the next tick.
- **Paper 26.3 + ViaVersion/ViaBackwards (1.13–26.3) hardening (0.12.0)**:
  - **Pre-HashedStack (1.13–1.21.4) click & deposit resync**: `Clients.isPreHashedClickClient` (`protocol < 770`, covering 1.13–1.16.5 legacy clicks and 1.17–1.21.4 full-stack clicks translated to 26.3 `HashedStack`s) now triggers debounced next-tick `player.updateInventory()` on cancelled clicks in both `MenuListener` and `Anvils`; deposit offers also schedule a next-tick resync.
  - **Anvil input hardening for 1.13–1.21.5 clients**: `Anvils` now restricts result submission to `MenuClicks.HANDLED_CLICKS`, removes the `Material.PAPER` check on `xalimenu:anvil_input`, sweeps + resyncs on drag and anvil close, and logs/resyncs on `MONITOR` un-cancels.
  - **Unified marked-item & nested-container protection**: `MenuClicks.isMenuDisplayItem` now detects both `xalimenu:menu_item` and `xalimenu:anvil_input`, including stacks nested inside `BundleMeta` or `BlockStateMeta` `Container` items (shulker boxes); `MenuClicks.hasMarkedInClick` also checks `hotbarButton` (`NUMBER_KEY`) and `itemInOffHand` (`SWAP_OFFHAND`) so leaked marked items cannot be moved into normal chests; `BlockPlaceEvent`, `PlayerInteractEvent`, `PlayerInteractEntityEvent`, `PlayerArmorStandManipulateEvent`, `InventoryDragEvent`, and `PlayerDeathEvent` drops all block/strip marked stacks.
  - **Out-of-band hand swaps & death-tick races**: `PlayerSwapHandItemsEvent` is cancelled while a menu or anvil prompt is open; `PlayerDeathEvent` strips marked drops, detaches/closes active menus, and cancels pending prompts; `MenuListener.onClick`, `Anvils.onClick`, `MenuManager.open`, `Inputs`, and `BedrockForms` all guard against `!player.isOnline || player.isDead`.
  - **Deposit pass-through allowlist & cursor smuggling**: `MenuListener.isDepositPassThrough` enforces an explicit `MenuClicks.BOTTOM_DEPOSIT_ACTIONS` allowlist (rejecting cross-inventory actions like `MOVE_TO_OTHER_INVENTORY`/`COLLECT_TO_CURSOR` even if paired with `LEFT`/`RIGHT`), and `Inventory.ClearItems` also clears matching (or any, when unfiltered) items on `player.itemOnCursor`.
  - **Remaining non-chest container events**: `CraftItemEvent`, `SmithItemEvent`, `PrepareItemEnchantEvent`, `EnchantItemEvent`, and `PlayerTakeLecternBookEvent` are cancelled while a `MenuView` is open.
  - **Economy decimal precision**: `MenuClicks.positiveDecimal` and `nonNegativeDecimal` reject scientific notation (`1e-500`, `1e9999999`) and double-underflow/overflow amounts, and `Economy.withdraw`/`deposit` reject amounts whose `Double` value is `<= 0.0` or non-finite.

### What held

- **Gestures**: no gesture of the matrix moved, dropped or created an item (beyond what a button or an `accept` slot is
  meant to), or ran an action for anything but the five button clicks, including slots -1, 500 and 32767 and a wrong window id.
- **Click flood** (UI-Utils *Delay packets*): 300 clicks sent at once gave one reward; 100 offers at once took one item for
  one reward.
- **Leaving with clicks in flight** (*Disconnect and send packets*): at most one reward, and item plus reward conserved.
- **Lectern's "Take Book" and other special container types** (`workbench`, `anvil`, `smithing`, `grindstone`, `stonecutter`, `loom`, `cartography`, `enchanting`, `furnace`, `brewing`, `beacon`, `crafter`, `lectern`): tested on Folia 26.2 with `enchant_item` (button clicks), `name_item`, `craft_recipe_request` (recipe book), `set_beacon_effect`, all click modes and closing; no menu display items leaked, crafted or dropped. Recheck on a server bump.
- **Creative echo**: a marked stack sent back with the creative-slot packet is refused (both `xalimenu:menu_item` and `xalimenu:anvil_input`, including on overlay menus); the same stack without the mark arrives, which a creative player may do anyway.
- **Cursor on disconnect / menu switch and same-flush click + close**: holding items on the cursor in an `accept` menu while quitting or switching menus returns them with no loss or dupe; shift-offering and closing in the same TCP flush conserves item + reward.
- **Drops and hand swaps under a drawn-over inventory**: these are not window clicks and the server takes them with the
  menu open. They move the player's real items only.
- **Old clients**: server state and client view agreed on every version. A control run with XaliMenu's legacy resync
  switched off also passed on 1.8.9, 1.12.2 and 1.16.5 (menu `dupe`): ViaBackwards 5.12.3 sends the corrections itself, and
  the resync sends them a second time. It stays for older ViaBackwards builds, which this run did not include.

The legacy bot's prediction is mineflayer's, helped along where it differs from vanilla (up to 1.16.5 it waits for a
confirmation that ViaBackwards does not send; it ignores cursor corrections; it cannot predict a double-click). A vanilla
1.8.9 client, its creative inventory (I4), styled items (I5) and the anvil prompt (I6) have still not been tried.

### Modified clients

[UI-Utils](https://github.com/Coderx-Gamer/ui-utils) is a client mod made for probing plugin windows (README **read**), and
it is the tool named in a reward-plugin duplication report ([NDailyRewards #174](https://github.com/BX-Team/NDailyRewards/issues/174),
**read**: delay packets, spam the claim, release).

| Feature | What the server sees | XaliMenu |
|---|---|---|
| Delay packets | Many clicks in one tick | Per-player `click-cooldown`, measured on the server's clock: one runs. `click-cooldown: 0` gives this up. |
| Disconnect and send packets | Clicks, then the connection closes | Actions run in the click, in order. `delay`ed actions are dropped. |
| Close without packet | Nothing: the window stays open on the server while the player walks around | **Cannot be seen.** The window is as clickable as before, which is why `view` and reloads are checked at the click. |
| De-sync | The server closed it, the client still draws it | Clicks are for a window that is gone, and ignored. |
| Fabricate packet | Any slot, button, mode and window id | The matrix above. |
| Send packets: off | Nothing | n/a |

### Still open

- **The menu's `open` gate is not asked again** (by design, see `README.md`, since menus can set an opening cooldown). Confirmed live: someone who keeps a window keeps its buttons after losing the opening condition. Put a `require` on sensitive buttons.
- **Two-step limits without bounds.** A `compare` on a stock variable followed by an unbounded `variable DEC` still has a window across Folia regions (reproduced live: 1/25 dual wins across 6 regions). Use `variable` `DEC` with `min = "0"` (or `cooldown` with default `replace = false`, or `variable SET` with `replace = false`), which enforce the check atomically in one step.
- **Shared variables** (`network` store) are first decided by each server's copy, so one claim can succeed on two servers within `poll-interval`.
- **`console`, `delay` and commands** run outside the list: a later abort or failure doesn't take them back (inside an `accept` slot's `then`, any committing action now keeps the offered item on a later abort or failure so it cannot duplicate).
- **ViaVersion's own warning** (printed at start): the vanilla protocol of 1.20.5 to 1.21.4 is "easily exploitable", and it
  suggests `block-versions` for servers that don't need those.
- **Not run**: a real Bedrock game client over UDP through Geyser (we tested Geyser-Spigot + Floodgate standalone and Geyser-Velocity + Floodgate behind Velocity with real Cumulus form serialization and live Bedrock form/picker/overlay/deposit probes), and legacy ViaVersion styled items (I5) / anvil prompt (I6) / creative (I4).

## How far to trust this page

The research was done with web search and page fetches on 2026-11-27. It is thinner than the title suggests, for two reasons:

- **Spigot's Jira refused every automated fetch (HTTP 403).** Every `SPIGOT-` ticket below is known only from a search-result summary, which is
  model-written and can be wrong in detail. The tickets are named so that they can be opened by hand.
- **Most reports are old.** The bulk of the Bukkit-level reports are from 1.8 to 1.17. Paper has changed inventory handling since, so an old
  report is a hypothesis to test on the current server, not a fact about it.

Each entry carries one of these evidence tags:

| Tag | Meaning |
|---|---|
| **read** | The page was fetched and read for this write-up. |
| **snippet** | Known from a search-result summary only; the page was not opened. |
| **knowledge** | Not sourced here. It comes from general knowledge of the Bukkit and vanilla inventory protocol and should be checked before it is relied on. |

Entries marked **Status: open** in XaliMenu mean that the code gives no reason to believe the problem is handled, or that the answer depends on a
real server. They are not confirmed bugs. Nothing from here to the [test matrix](#test-matrix) had been reproduced against XaliMenu
when it was written.

Search results also surfaced public exploit tooling (dupe modules for cheat clients, "dupe utility" plugins). None of it was opened or is endorsed
here. It is a reminder that a hole that is published gets used within days.

## Vocabulary

- **Top** and **bottom** inventory: the menu's own slots, and the player's inventory rows shown under them. `InventoryClickEvent.clickedInventory`
  says which one was clicked; `null` is a click outside the window.
- **Cursor**: the stack the player holds with the mouse. It is part of the player's state, not of the window.
- **Cancel**: `event.isCancelled = true`, which in Bukkit is `event.result = DENY`. The server then resends the affected slots and the cursor to the
  client. Cancelling only stops the *server's* change; whether the *client* ends up showing the truth depends on that resend.
- **Ghost item**: an item that the client shows and the server does not have. It looks like a duplicate and, until the next resync, can be clicked
  like one. Most "dupe" reports on forums are ghost items; a few are real.
- **Real dupe**: the server holds two stacks where there was one (or one stack and a reward that was meant to cost it).
- **Action replay**: one player gesture runs a menu's actions more than once. It duplicates the *reward* of an action, not an item.
- **Legacy client**: a client older than Minecraft 1.17 (protocol 755, from memory), which joins a newer server only through ViaVersion with
  ViaBackwards and, for 1.8 and 1.9, ViaRewind. 1.17 is the line because it changed the click packet to carry the slots that the click changed
  and a state id; older clients send none of that, so Via has to invent it. `Clients.versionOf(player)` (`runtime/Clients.kt`) already returns
  the client's protocol number through ViaVersion's API.

## How XaliMenu handles a click today

Read from the code, not tested. File paths are under `paper/kotlin/mc/xalitoria/menu/paper/`.

1. **Everything is cancelled first.** `runtime/MenuListener.kt:22` (`onClick`, priority `HIGHEST`) cancels *every* click in a window whose holder
   is a `MenuView`, before it looks at the click type, the clicked inventory or the player. The only exception is described in step 3.
2. **Drags are cancelled** for the same holder (`MenuListener.kt:109`).
3. **Deposit slots (`accept`) let some clicks through.** With a slot that takes an item on screen, a `LEFT` or `RIGHT` click in the *bottom*
   inventory gets its original result back (`MenuListener.kt:34`-`37`), so a player can pick items up to the cursor. Every other click type stays
   cancelled. A click on the slot itself, or a shift-click in the bottom inventory, is turned into an `Offer`: the item is read from the server's
   own state, taken first, and given back if the slot's actions do not run to their end (`runtime/Deposits.kt`, `reserving`).
4. **Handlers.** After the checks, `handler()` (`MenuListener.kt:95`) picks the handler for `LEFT`, `RIGHT`, `SHIFT_LEFT`, `SHIFT_RIGHT` or
   `MIDDLE`. **Any other click type** (`DOUBLE_CLICK`, `NUMBER_KEY`, `DROP`, `CONTROL_DROP`, `SWAP_OFFHAND`, `CREATIVE`, `UNKNOWN`) gets `null`
   and falls back to the item's `click.any` handler (`MenuListener.kt:105`).
5. **Rate limit.** `click-cooldown` (default 150 ms, `config/MainConfig.kt:16`) is kept in `MenuView.lastClick` (`runtime/MenuView.kt:87`),
   per open view. A value of 0 means "no click yet", so the first click of a new view is never limited.
6. **Opening and closing are deferred.** `MenuManager.open(player, name, args)` schedules the real open on the player's scheduler
   (`runtime/MenuManager.kt:419`); the `close` action does the same (`runtime/ActionRunner.kt:43`); the Bedrock action picker closes through the
   scheduler too. Nothing opens or closes a window inside the click event, which is what the Paper javadoc asks for (see [B1](#b-event-order-and-the-life-of-a-window)).
7. **A menu that draws in the player's inventory never touches it.** The items exist only in rewritten window packets
   (`screen/Screens.kt`, `PacketEventsBackend`, `ProtocolLibBackend`); the server's inventory keeps the real items. `Screens.end` resends the
   inventory after the window goes (`Screens.kt:122`). The live test `live/bot/inventory.js` with `XM_MODE=saved` reads saved player data to prove it.
8. **The text-input anvil marks its paper** with a persistent-data key `xalimenu:anvil_input`, clears the window on close, removes the paper from
   drops and pickups, and sweeps the player's inventory, cursor and ender chest on join and after any anvil closes (`runtime/Anvils.kt:75`).
9. **Menus never hold real items.** The window's slots are display items from templates or item sources; `accept` takes an item *from* the
   player and never stores it in the window. This removes a whole family of dupes (see [B3](#b-event-order-and-the-life-of-a-window) and [G](#g-persistence-and-crashes)).

What no test covers: `paper/test` has no test that names `ClickType`, `InventoryAction` or `InventoryClickEvent`. The live bots
(`live/bot/deposit.js`, `inventory.js`) use plain clicks (`clickWindow(slot, 0, 0)`) and shift-clicks (`clickWindow(slot, 0, 1)`) only. Number
keys, offhand swaps, drops, double-clicks, drags and creative-mode clicks have never been driven against the plugin.

## The catalog

Each entry says what happens, the evidence, XaliMenu's status and, where it helps, how to try it. The click mode numbers are the vanilla window
click packet's `mode`, which is what mineflayer's `bot.clickWindow(slot, mouseButton, mode)` takes (see [Test matrix](#test-matrix)).

**Status** is one of *covered* (the code handles it by construction), *partly*, *open* (not handled, or depends on a real server) or *n/a*.

### A. Clicks that a plugin forgot to cancel

A plugin that cancels only clicks on its own slots, or only some click types, lets the rest do what vanilla does to the window. XaliMenu cancels
before it looks, so most of this group is *covered*; it is here because it is the largest family of reports and the checklist for an audit.

- **A1. Shift-click from the player's inventory into the menu** (`MOVE_TO_OTHER_INVENTORY`, `SHIFT_LEFT`/`SHIFT_RIGHT`, mode 1). A handler that
  tests `clickedInventory == topInventory` ignores it, and the item lands in the menu or, with a cancelled click, appears in both. *Evidence:*
  snippet (Spigot threads 179948 and 382121, and the "chest that cancels clicks" report below). *Status:* covered (`MenuListener.kt:26`); the
  deposit path is the one place where it is meant to move something and is read from server state.
- **A2. Double-click "collect to cursor"** (`COLLECT_TO_CURSOR`, `DOUBLE_CLICK`, mode 6, sent *after* a plain pickup). It gathers every stack of
  the same material from **both** inventories, wherever the click was, so a guard that checks only the clicked slot misses a double-click that
  starts in the player's own inventory and pulls items out of the menu. *Evidence:* read (joshymc-plugin PR #849: trade, giveaway editor and sell
  GUIs; the author notes the fix was not tested on a live client). *Status:* covered; with `accept` slots a `LEFT` pickup in the bottom inventory
  is allowed but the following `DOUBLE_CLICK` is not (it is not in `OFFERING`, `MenuListener.kt:91`).
- **A3. Shift-double-click fires one event per matching stack.** `ClickType.DOUBLE_CLICK` is reported only for a non-shift double-click; with
  shift held the client sends one shift-click per slot that holds the same item, so a handler can run dozens of times from one gesture. *Evidence:*
  snippet (Spigot thread 478897; SPIGOT-5672 appeared for the same query and was not opened). *Status:* partly: cancelled, and `click-cooldown`
  drops the burst, but see [finding F1](#findings-in-xalimenu-today) for the handler side.
- **A4. Number-key swap** (`HOTBAR_SWAP`, `NUMBER_KEY`, mode 2, button 0 to 8). Swaps the clicked slot with a hotbar slot. Cancelled correctly,
  it can leave a ghost item in the hotbar until a resync. *Evidence:* snippet (SPIGOT-6145 and SPIGOT-6291 below). *Status:* covered for the
  server; client resync is **open**.
- **A5. Offhand swap (F key)** (`SWAP_OFFHAND`, mode 2, button 40). Reported on 1.16.4: cancelling the click did not stop the item being copied
  into the offhand, and a ghost copy stayed in the menu. SPIGOT-6145 and PLUG-409 were closed *Invalid*; SPIGOT-6291 was closed as a duplicate.
  The workaround in the thread is to resend the offhand slot on the next tick. *Evidence:* snippet. *Status:* **open** (never tried on 26.x).
- **A6. Drop keys over a menu item** (`DROP`, `CONTROL_DROP`, mode 4). If the slot held a real stack, an uncancelled drop would throw it into
  the world. `DROP_ALL_CURSOR`/`DROP_ONE_CURSOR` (a click outside the window, `WINDOW_BORDER_LEFT/RIGHT`) throw the cursor. *Evidence:* knowledge.
  *Status:* covered (cancelled); XaliMenu's display items are not real stacks anyway.
- **A7. Drag across slots** (`InventoryDragEvent`, mode 5 in three phases). It is a different event from `InventoryClickEvent`; a plugin that
  handles only the click lets a drag spread the cursor over menu slots. *Evidence:* knowledge; Paper's javadoc describes the event
  (cancelling means none of the planned changes apply); SPIGOT-1299 (2015, snippet) says a cancelled drag cannot also change the cursor.
  *Status:* covered (`MenuListener.kt:109`); the cursor after a cancelled drag has not been looked at.
- **A8. Middle-click and creative-mode clicks** (`CLONE_STACK`, `MIDDLE`, mode 3; `CREATIVE`, `InventoryCreativeEvent`). In creative mode the
  client is authoritative over its own inventory, so cancelling does not always stop the client from keeping what it did. *Evidence:* snippet:
  SPIGOT-6346 (2021) says a cancelled click in creative mode leaves the item in the slot **and** puts it on the cursor, and a maintainer said it
  probably cannot be fixed; SPIGOT-2816 (2016, 1.11, resolved) is the same symptom; SPIGOT-8007 (1.21.4) says cancelling a creative click crashed
  the vanilla client. The Paper javadoc says `InventoryCreativeEvent` is a subclass of `InventoryClickEvent` (read). *Status:* **open**: see
  [F2](#findings-in-xalimenu-today); this matters most where a menu shows real items (XaliAuctions' `xaliauctions:` item source).
- **A9. Bundle actions** (`PICKUP_FROM_BUNDLE`, `PICKUP_ALL_INTO_BUNDLE`, `PICKUP_SOME_INTO_BUNDLE`, `PLACE_FROM_BUNDLE`, `PLACE_ALL_INTO_BUNDLE`,
  `PLACE_SOME_INTO_BUNDLE`). A guard that lists the `InventoryAction`s it knows about (an allow- or deny-list) misses these newer ones; one that
  cancels on any action does not. *Evidence:* read (the action list is in the Paper 1.21.11 javadoc: 25 actions). *Status:* covered (no list).
- **A10. Unknown future click types.** `ClickType.UNKNOWN` and `InventoryAction.UNKNOWN` exist, and the javadoc says UNKNOWN "should never be
  relied upon". Deny by default is the only safe rule. *Evidence:* read. *Status:* covered.
- **A11. Another plugin un-cancels.** A later handler at the same priority, or a plugin that sets `result = ALLOW`, re-enables the vanilla move.
  *Evidence:* knowledge. *Status:* partly: `HIGHEST` is the last priority before `MONITOR`, but it is not the last word among handlers at
  `HIGHEST`, and nothing watches at `MONITOR` for a menu click that ended up allowed.
- **A12. Which inventory the event names.** `event.inventory` is the window's top inventory even when the click was in the bottom one, and
  `clickedInventory` says where the click was. A handler must identify *its* window by the first and apply slot rules by the second.
  *Evidence:* knowledge. *Status:* covered (the holder check is on `event.inventory`, the slot rules on `clickedInventory`).

### B. Event order and the life of a window

- **B1. Opening or closing a window inside the click handler.** The Paper javadoc for `InventoryClickEvent` says the event fires in the middle of
  an inventory modification, that view-changing methods (`HumanEntity.closeInventory()`, `openInventory(...)`, `InventoryView.close()`) must not
  be called from its handler, and that they should be scheduled. Done inline, the cursor is returned to the inventory and then vanilla keeps
  processing the same click against a window that has changed. *Evidence:* read (javadoc, 1.21.11). *Status:* covered (step 6 above).
- **B2. Close right after a cancelled click.** Shift-click in a menu whose clicks are cancelled, then close at once with Escape, leaves a ghost
  item; easier at high ping. *Evidence:* snippet (SPIGOT-6727, 2021). *Status:* **open**. XaliMenu resends the inventory on close only for a
  menu that draws in it (`Screens.end`), not for an ordinary chest menu.
- **B3. A close handler and a cancel path both return the same snapshot.** The pattern that duplicates in GUIs that *hold* real items (trade,
  listing editor, kit editor, collect window): a player cancels after proceeding, the cancel path returns the held item, then the close event
  returns it again. The fix was to settle each snapshot exactly once. *Evidence:* snippet (DonutOrders PR #6, "Fix delivery item duplication on
  cancel after proceed"). *Status:* n/a for XaliMenu itself (it holds nothing); **applies to any extension or addon that stores items in a
  menu** (`menu-ext/essentials`'s `EssentialsKitsExtension.kt` is the nearest case) and to XaliAuctions' draft listing.
- **B4. The cursor on open and close.** Opening a window returns the cursor's item to the inventory. A reward given and then an `open` that
  returns the item leaves the player with both. *Evidence:* knowledge; the same reasoning is in `runtime/Deposits.kt` (`reserving`,
  `afterSettling`). *Status:* covered for deposits (taken first, an `open` is deferred until the deposit settles). Not relevant to ordinary
  buttons, which never touch the cursor.
- **B5. Cancelled click that deletes the cursor item.** SPIGOT-2250 (snippet, unresolved when seen) and Bukkit threads 472034 and 308621
  report the cursor item vanishing, or a "duplicate" that is really a ghost, after a cancel; the usual advice is `player.updateInventory()`.
  *Evidence:* snippet. *Status:* **open**, as A4 and B2.
- **B6. Two views at once.** Opening a second menu while the first is open must not run the first's `on-close` as if the player had closed it.
  XaliMenu registers the new view first so the old window's close event finds a different view and does nothing (`MenuManager.kt:483`).
  *Evidence:* the code comment. *Status:* covered.

### C. One gesture run twice

These duplicate the reward of an action, not an item, and they are the cause of most "free purchase" reports.

- **C1. The client sends two clicks for a double-click.** A purchase on right-click ran twice in every plugin; the Spigot maintainer closed
  SPIGOT-1658 (2016) as a duplicate and *won't fix*, because the client really sends the second click. *Evidence:* snippet. *Status:* partly:
  see [F1](#findings-in-xalimenu-today).
- **C2. Click spam on a confirm or buy button.** A buy/sell GUI where "if you are fast enough, you can get another one of the item for free"
  (ChestCommands report); DonutOrders v2.8 fixed duplication in a collect GUI under rapid clicks; Order and Auction GUI 2.0.9 added a per-order
  lock; a DonutShop release fixed confirm spam buying or charging twice. The fixes are per-player or per-order locks, a cooldown, or one guarded
  database statement, not anything Folia-specific. *Evidence:* snippet (vendor changelogs). *Status:* partly: sequential per player on the region
  thread, plus the cooldown; the protection stops at the plugin's border (the action list is not transactional).
- **C3. Two players, one listing.** Both click "buy" in the same tick on different region threads. *Evidence:* snippet (DonutOrders v2.8 "duplicate
  orders can't be accepted by multiple players at once"). *Status:* out of the menu's hands: XaliAuctions' and XaliEco's rule is one guarded
  `UPDATE ... WHERE state = ...` (see `AGENTS.md`). A menu only has to make sure its `open`/`command` actions carry the listing id and not a slot.
- **C4. Resetting the cooldown by reopening.** `lastClick` belongs to the view, a new view starts at 0, and `open` makes a new view. *Evidence:*
  the code. *Status:* **open**, minor ([F4](#findings-in-xalimenu-today)).
- **C5. Stale slot mapping (refresh, animation, page turn).** The client clicks what it saw one tick ago; the server maps the slot to what it
  shows *now*. A menu that swaps "Cancel" and "Buy" on refresh, or a paged shop that turns the page, runs the wrong item's actions.
  *Evidence:* knowledge. *Status:* **open** (not a dupe, but the same audit); bind ids, not slots, into the action and confirm.

### D. Windows with logic of their own

`menu.type` accepts any `InventoryType` name (`MenuManager.kt:214`, `:472`), so a menu may be a crafting table, anvil, furnace and so on.
Those windows run vanilla slot logic (results, recipes) that is not all click-driven.

- **D1. Recipe-book auto-fill bypasses click events.** Clicking a recipe in the recipe book moves items between the grid and the inventory
  with no `InventoryClickEvent`, which defeated EssentialsX's `/recipe` (a plugin put recipe items in a crafting window and cancelled clicks until
  close). Closed via PaperMC/Paper PR #3351 (2020); a commenter says the autocraft permission went away in 1.12.1 and the dupe was fixed in
  1.13.1. *Evidence:* read (Paper issue #1783). *Status:* **open** for a `type = "crafting"`/`"workbench"` menu; Paper has a recipe-book click event
  (name from memory: `PlayerRecipeBookClickEvent`, verify) that has not been wired in. The sensible rule is to refuse these types or to cancel it.
- **D2. Result-slot shift-click.** A batch of vanilla tickets (MC-271708, MC-271697, MC-271810, all marked resolved) report duplication when
  shift-clicking out of crafting tables; MC-44291, MC-104799 and MC-207172 (duplicates of older tickets) are about items lost when the inventory is
  nearly full. *Evidence:* snippet. *Status:* covered while every click is cancelled; **open** for types whose results do not need a click.
- **D3. Anvil, smithing, grindstone, stonecutter, cartography, loom.** The result is computed by vanilla (`PrepareAnvilEvent` and relatives).
  XaliMenu's own text-input anvil is the one place it uses one, and it is hardened (step 8). A *menu file* with `type = "anvil"` is not.
  *Evidence:* knowledge. *Status:* open for configured menus.
- **D4. Windows that exist only on one side.** A server that closes a window a Bedrock client still shows, see [F2](#f-bedrock-and-geyser) below.

### E. The client and the protocol

- **E1. The client's claim about the stacks.** Click packets carry the client's idea of the changed slots and of the cursor (full stacks before
  1.21.5, hashes after). The server compares against its own and resyncs on a mismatch, but it does not take the client's word. A plugin that
  trusts `event.cursor` or the `ItemStack` the packet implied for payment is trusting the wrong side. *Evidence:* knowledge. *Status:* covered
  for deposits, which read `player.itemOnCursor` or `player.inventory.getItem(slot)` at the moment of the offer (`Deposits.kt:32`, `:51`).
- **E2. Out-of-range slots and stale window ids.** A hacked client sends slot numbers beyond the window, or clicks for a window id that was
  closed. *Evidence:* knowledge. *Status:* covered: `shown.getOrNull` and `inventoryItemAt` return null for a bad slot; Paper ignores clicks for
  the wrong window id.
- **E3. The packet-rewritten overlay.** A menu that draws in the player's rows shows items that exist only in packets. The risks are display-only
  (a menu item left on the hotbar after the window closes, or shown in a different window) and the data saved with the window open. *Evidence:*
  the README states it and `live/bot/inventory.js` checks it. *Status:* covered, with one unknown: what the *creative* client sends back for a
  slot whose stack was rewritten (not exercised).
- **E4. Click rate.** Client mods that spread or move items (Mouse Tweaks-style shift-drag) send many click packets per tick; cheat clients send
  more. *Evidence:* knowledge. *Status:* covered by the cooldown for actions; the cancel path costs one event per packet regardless.

### F. Bedrock and Geyser

Geyser translates Bedrock's item-stack requests into Java clicks, so its idea of a click is different from the Java client's.

- **F1. Bedrock sends changes, not buttons.** Geyser's inventory-transaction work notes that the Bedrock client does not say whether it left- or
  right-clicked, only the changed amounts, and that "sometimes an item ghosts around in the custom inventories". *Evidence:* snippet (Geyser PR
  #67 and issue #212, "remaining inventory bugs", closed in 2020 with no per-bug fix). *Status:* partly: XaliMenu answers with forms
  (`bedrock.click-fallback`, `action-picker`) on touch, controller and Pocket UI (`MenuListener.kt:66`-`83`), but the plain-chest path for a
  Bedrock player has only been tested in unit tests (`PLAN.md`, "Not yet tested live").
- **F2. `closeInventory` does not close a Bedrock player's window.** The server closes it and the client keeps showing it, so the client goes on
  clicking a window the server no longer has. Fixed mostly by Geyser PR #5346 (early 2025) except horse inventories. *Evidence:* read (Geyser
  issue #5259). *Status:* open for old Geyser builds; the `close` action and the form path use `closeInventory()`.
- **F3. Recipe-book auto-craft reverts on Bedrock.** The client plays the craft, the server reverts it (Geyser issue #6563, open, 2026,
  Geyser 2.10.1). It is a ghost, not a dupe. *Evidence:* read. *Status:* n/a unless a Bedrock player is shown a crafting-type menu.

### G. Persistence and crashes

- **G1. A window that holds real items when the server stops.** Custom inventories are not saved by vanilla; whatever a plugin keeps in one is lost or
  returned twice, depending on when the plugin writes it. *Evidence:* knowledge. *Status:* n/a for XaliMenu; the overlay design was chosen to
  avoid it, and `XM_MODE=saved` in `live/bot/inventory.js` proves the saved data holds the real items.
- **G2. Reload or disable with windows open.** `MenuManager.closeAll()` closes them (`MenuManager.kt:512`). A window of a plugin instance that
  has gone returns its content to the player when it closes. *Evidence:* the code comment in `Anvils.kt`. *Status:* covered for the anvil paper;
  nothing else is returned because nothing else is held.
- **G3. Rollback on a kick or a failed save.** A packet that makes the server disconnect a player *after* the world changed but *before* their data
  was written lets the player log in to an older save, so anything that left the world or was given since is gone or doubled. The 2024-25
  book-and-quill dupe on Paper 1.20.6 to 1.21.1 (title over 15 characters, `container_set_slot` encode error, kick, relog) is the clearest case; it is
  patched. *Evidence:* read (Quartz note). *Status:* n/a for menu code; a reminder that giving an item and then `connect`-ing or kicking in the same
  tick leaves the order to the server.
- **G4. Dropping while disconnecting.** Older Paper processed packets from a player who had already disconnected, which let items be thrown in
  the gap. Paper's maintainers said it no longer does. *Evidence:* snippet (a long-running Paper issue; the page was not opened). *Status:* n/a.

### H. Values that a menu can be made to create

Not inventory duplication, but the same family: a number that a player can influence reverses an action's direction.

- **H1. A negative amount.** `money`, `experience` and (through placeholders) several other numeric fields parse a string, with no sign check.
  *Evidence:* the code ([F6](#findings-in-xalimenu-today)); no outside source. *Status:* **open**.
- **H2. An argument that is part of a command.** A menu argument is typed by the player (cleaned of `%` and control characters, not of `-`, quotes or
  spaces in a last `...` argument) and is put into `{name}` in text and commands. *Evidence:* the README ("Players type these words"). *Status:*
  partly (cleaned, not validated).

### I. Older clients through ViaVersion

Everything above assumes the client and the server speak the same protocol. With Via they do not: Via rewrites each packet, and the click
packet is the hardest one to rewrite, because its meaning changed in 1.17 and again in 1.21.5. The reports below are the ones found that name
old clients; all were **read** on 2026-11-27 unless marked otherwise.

- **I1. A cancelled click is not repaired for a client older than 1.17.** The server undoes a cancelled click by comparing the click's
  changed-slots list with its own state and sending the slots that differ. Via translated an old click with an *empty* changed-slots list, so the
  server found nothing to correct, and the client kept its prediction. The result is a ghost item that "can be moved, placed in containers, and
  used until relog" (ViaBackwards #389, opened 2021, closed 2022 without a fix; the maintainer wrote he "tried fixing it on a packet level ...
  and failed miserably"; a comment in April 2026 says it is still an issue). ViaBackwards #394 (2021, 1.16.5 client on a 1.17 server) is the
  same thing seen from a plugin: after `InventoryClickEvent` is cancelled, "only the first click is cancelled"; the second grabs the item. The
  reporter's own summary: "It is not a dupe, it is a visual glitch but the item appears duped." The maintainer's reply: Via "operates on a
  packet level and has nothing to do with actually changing items on the server", and creative clients are "a different story".
  *Status:* **open, highest priority**: XaliMenu cancels every click of every menu, which is the trigger.
  *Analysis (not tested):* it is a ghost, not a dupe, as long as nothing on the server believes the client's picture. Deposits read the server's
  cursor and slot (`Deposits.kt`), so a ghost cursor item makes a click on a deposit slot do nothing. The cost is support load and a client that
  keeps "holding" an item.
- **I2. The fix is recent and narrow.** ViaBackwards PR #1243, "Fix inventory desync for <1.17 clients on 1.17+ servers" (merged 2026-04-10,
  commit `63afb2d`), does three things: it remaps `CONTAINER_SET_CONTENT` in 1.17 to 1.16.4; it sends the stale carried (cursor) item to the
  client as a `CONTAINER_SET_SLOT` with window -1 and slot -1; and it gives a plain pickup (mode 0) a placeholder changed slot, so that a cancel
  produces a correction. For shift-click, swap, throw and drag it invalidates the stored state id, which forces a full `CONTAINER_SET_CONTENT`.
  It was tested with a **1.8.9** client on ViaVersion + ViaBackwards + ViaRewind against a 1.21.11 server, and only for cancelled left-click and
  shift-click and for cursor sync; swap, throw and drag were not listed as tested. The ViaBackwards page on Modrinth still listed "<1.17
  clients on 1.17+ servers might experience inventory desyncs on certain inventory click actions" when read, so the note may be stale or the
  fix may be partial. *Which release first contains `63afb2d` was not looked up.* *Status:* depends on the installed ViaBackwards; nothing in
  XaliMenu or its README names a minimum.
- **I3. Drag on a 1.8 client loses items, with or without a menu.** ViaVersion #4485 (1.8 client, 1.21.4 server, ViaVersion 5.3.2): taking soups
  from a stack with drag-clicks, then closing the inventory, made two of three vanish. Closed *not planned* as a duplicate of #4487; a maintainer
  wrote "we cannot fix click slot packets at the moment". This is loss in the player's own inventory, not in a menu, and matters for support: a
  player may blame the menu. *Status:* n/a for the plugin; see I9.
- **I4. Creative mode on a legacy client.** ViaRewind #567 (open since 2025-03, "Unconfirmed", reproduced on 1.9.4 in June 2026): in the 1.8
  creative inventory, shift-clicking the destroy-item button does not clear it, and dropping items in creative creates an extra one; a
  contributor suspects the creative-slot rewrite in ViaBackwards. ViaBackwards #940 (1.21.1 client, 1.21.3 server; closed in July 2026 by a
  commit in a fork, not upstream): the same destroy-item shift-click deletes on the server only; the maintainer's approach was to "send empty
  inventory contents when detecting that action". Combined with A8 and F2, creative clicks on a menu from an old client are the least certain
  case. *Status:* **open**.
- **I5. Item data that the translator does not round-trip.** ViaVersion #4558 (1.21.5 client on a 1.21.4 server; fixed upstream in `97b411a`):
  placing an item from the cursor left it on the cursor, visually duplicated, but only for items with certain data: a custom name whose text
  components carry explicit `obfuscated` or `underlined` booleans, and splash potions with `custom_color` or `custom_effects`. Plain items were
  fine. The direction is the opposite of the old-client case (a newer client), but the lesson holds: whether a click reconciles can depend on the
  data of the *displayed* item. XaliMenu draws heavily styled items (names and lore from MiniMessage, components, custom models, potions,
  banners, fireworks, tools). *Status:* **open**; `live/menus/i.conf` (the item-properties menu) through a legacy client is the test.
- **I6. Prompts for old clients.** A client without dialogs (before 1.21.6, protocol 771) gets an anvil for `input` (`Clients.dialogs`). That
  window is translated like any other, and its rename text and result slot go through Via. *Status:* `PLAN.md` lists "ViaBackwards `ANVIL`
  prompts" as not tested live.
- **I7. The packet overlay on a translated connection.** A menu that draws in the player's inventory rewrites window packets with PacketEvents
  or ProtocolLib. Whether those libraries see packets before or after Via translates them, and whether `Overlay.windowId` and `windowIndex`
  (`screen/Screens.kt`) match what a 1.8 client numbers, was not looked up. The README's claim that nothing drawn there can reach the player's
  items rests on the rewrite being outgoing-only, which does not depend on the client's version; what can differ is what the client *shows*.
  *Status:* **open**: `live/bot/inventory.js` has not been run with a legacy client.
- **I8. Click semantics differ by protocol band.** 1.8 has no offhand (`SWAP_OFFHAND` cannot come from it), no bundles and no dialogs; 1.9 to
  1.16 have an offhand but the old click packet; 1.17 to 1.21.4 send changed slots with full stacks; 1.21.5 and later send hashes. Each band
  is a separate translation. *Evidence:* knowledge (the 1.21.5 hash change is from memory). *Status:* the test matrix needs one client per band.
- **I9. Triage rule.** A report that only a legacy client shows is Via's to fix, not the menu's. Reproduce on a client without Via first. Record
  the client's protocol (`Clients.versionOf`) and the exact ViaVersion, ViaBackwards and ViaRewind builds, and report to the project that owns the
  translation (ViaBackwards for 1.17 to 1.21 targets, ViaRewind for 1.8 and 1.9 clients). A plugin cannot fix a packet translation; it can only
  make its own cancels easier to repair (see F8).

## Findings in XaliMenu today

Ordered by how likely each is to matter. All are from reading the code; none was run. F8 is first because of the stated goal.

### F8. Every click is cancelled, which is what a legacy client handles worst

See I1 and I2. The plugin never uses what it already knows about the client: `Clients.versionOf` returns the protocol number (null when Via
is absent), and it is used only for dialogs. Nothing resyncs a legacy client after a cancel, and no ViaBackwards version is named anywhere.

*Try:* the legacy rows of the [test matrix](#test-matrix): a 1.8.9 and a 1.16.5 bot against a server with the Via trio, a menu, and a log of
what the server sends back after each cancelled click (a `set_slot` for the clicked slot, a `set_slot` with window -1 and slot -1 for the
cursor, or a `window_items`). The question is whether the correction arrives, not whether the bot's inventory looks right.
*Options:*
(a) Document a minimum ViaBackwards (the release that contains PR #1243) in the README next to the ViaVersion row of the dependency table.
(b) For a client with `versionOf(player) < 755`, call `player.updateInventory()` on the next tick after a cancelled click, at most once per
`click-cooldown`; the cost is a full window resend per click, paid only by legacy clients.
(c) Log the client's protocol and the Via versions once at enable and in `/xmenu` debug output, so a report carries them (I9).
(d) A setting to turn (b) off or on for all clients, since it may hide a real problem on a fixed Via.

## Other findings

Ordered by how likely each is to matter.

### F1. `click.any` runs for double-click, number-key, drop and offhand clicks

`handler()` returns the item's `any` handler for every click type that has no handler of its own (`MenuListener.kt:95`-`105`). A double-click is
sent as a plain pickup followed by `PICKUP_ALL` (`DOUBLE_CLICK`), which Bukkit reports as two events; the vanilla client's double-click window is
about 250 ms (from memory, not verified), and the default `click-cooldown` is 150 ms (`MainConfig.kt:16`). A deliberate double-click on a button
with only an `any` handler can therefore run its actions twice. `NUMBER_KEY` and `DROP` over a button also run it, which is surprising for a button
the player did not click. Action replay is the likeliest real-world loss in the catalog (C1, C2).

*Try:* `live/bot` with a menu whose only handler is `click.any` and whose action is `variable add`; send a click and a double-click and count.
*Options:* resolve a handler only for the five click types the schema names and ignore the rest; or raise the cooldown above the double-click
window; or make the cooldown per item as well as per view.

### F2. Creative mode is not handled

There is no reference to `GameMode`, `InventoryCreativeEvent` or `CLONE_STACK` in the click path. A creative player can middle-click a menu item
(mode 3); on the server `CLONE_STACK` is cancelled with everything else, but the creative client is authoritative about what it holds (A8), so a copy
of the item may still end up on the cursor or in the inventory. For an ordinary display item the harm is a stray item with the menu's name. Where a
menu shows a **real** item (XaliAuctions draws a listing as the item itself with its own name and lore, per `AGENTS.md`), the copy is a copy of a real item.

*Try:* a creative bot middle-clicks a menu slot and a shift-middle; compare the inventory and cursor before and after, and the saved player data.
*Options:* mark every item the menu builds with a persistent-data key (as `Anvils.kt:146` does for its paper), and remove marked items on pickup,
inventory click, join and close; or deny `CLONE_STACK` and `CREATIVE` and resend the inventory next tick.

### F3. No resync of the player's inventory after a cancelled click or a close

`Screens.end` resends the inventory only for menus that draw in it. An ordinary menu relies on the server's own resend after a cancel. A4, A5,
B2 and B5 are reports that this resend is incomplete for hotbar and offhand swaps and for a close right after a click, at least on older versions.
Nothing in the repository shows whether 26.x has the problem.

*Try:* number-key swap onto a menu slot, offhand swap, shift-click then close in the same tick, with the bot at 150 ms latency (mineflayer has no
latency option; use `tc netem` on loopback or a proxy). Compare `bot.inventory` with the server's `/data get entity`.
*Options:* `player.updateInventory()` on the next tick after a cancelled click of those types, and on close.

### F4. The first click of every view is not rate-limited

`view.lastClick != 0L &&` (`MenuListener.kt:41`) skips the check for a new view, and an `open` of the same menu creates a new view. It does not
help a player past a real cost (the money or item is taken by the action), so it is minor; it matters for an action that is free to run and has a
side effect that should be rare.

### F5. Menu items carry no marker

Only the anvil paper is tagged. If a menu item ever leaves a window (F2, a plugin that un-cancels, a client bug), nothing recognizes it and
nothing removes it. A marker costs little for display items; for a real item drawn from an item source it changes what the copy looks like to
`isSimilar`, so the marker belongs on the *shown* stack only, never on what a `give-item` or deposit hands over.

### F6. Negative amounts reverse `money` and `experience`

`Money` parses `ctx.parse(amount)` with `toBigDecimalOrNull()` and hands the value to the economy (`action/Actions.kt:166`); `Experience` uses
`toIntOrNull()` and then `giveExp(if (take) -value else value)` (`:184`). With a player-typed argument or a placeholder a player controls, `-50`
makes `take` give 50 experience points and, depending on the Vault provider, `money take -50` is a deposit (`hook/Economy.kt:36` does not check
the sign). `take-item` and the fixed `amount` fields reject values below 1, so only the string-typed ones are open.

*Try:* a menu with `args = ["n"]` and `experience { amount = "{n}", take = true }`; run it with `-50`.
*Options:* require a positive value in both actions, and in the `Within` annotation of the editor.

### F7. `menu.type` accepts windows with vanilla logic

See D1 and D3. The config check (`MenuManager.kt:214`) only checks that the name is an `InventoryType`. A menu of type `workbench`, `anvil`, `smithing`
and so on has result slots and recipe logic that the click cancel does not reach.

*Options:* allow the types that are plain containers (chest, hopper, dropper, dispenser, shulker box, barrel) and warn on the rest, or add a
handler for the recipe-book click event.

### What is already right

Worth keeping when the code changes: the unconditional cancel before any logic (`MenuListener.kt:26`); `HIGHEST` priority; drag cancelled;
deposits read from the server and taken first (`Deposits.kt`); `open` and `close` deferred; the new view registered before the old one is closed;
the overlay that never touches the real inventory; the anvil paper's marker, sweep and clear. The README's sentences "nothing can be lost, taken
or duplicated" and "Nothing can be moved in or out of a menu" hold as far as the code is concerned and are not yet backed by a test.

## Test matrix

Run the whole matrix twice: once with a client at the server's own version (the baseline, no Via), once per legacy band (see below). A
difference between the two is Via's, a failure in both is the plugin's.

Add `live/bot/clicks.js` (same shape as `deposit.js`). For each row: before the click take a snapshot of the bot's inventory, cursor and offhand,
and of the menu's slots; after it wait 700 ms (as `deposit.js` does), take another, and read the server's data for the player. Expected result for
every row: **nothing moved, the cursor is empty or unchanged, and any action ran at most once**.

mineflayer's `bot.clickWindow(slot, mouseButton, mode)` sends the vanilla packet; window slots count the menu first, then the player's rows
(`HOT0 = 54` in a 3-row chest, see `deposit.js`). The modes and buttons below are the protocol's, written from memory and not checked against
mineflayer's source: confirm each with a first run that logs what the server's `InventoryClickEvent` saw (`click` and `action`).

| Case | Call | Bukkit |
|---|---|---|
| Plain click on a button | `clickWindow(s, 0, 0)` / `(s, 1, 0)` | `LEFT` / `RIGHT` |
| Shift-click on a button, and on an own item | `clickWindow(s, 0, 1)` | `SHIFT_LEFT` |
| Number key onto a menu slot | `clickWindow(s, n, 2)`, n 0 to 8 | `NUMBER_KEY` |
| Offhand swap | `clickWindow(s, 40, 2)` | `SWAP_OFFHAND` |
| Middle click (creative bot) | `clickWindow(s, 2, 3)` | `MIDDLE`, `CREATIVE` |
| Drop, Ctrl-drop | `clickWindow(s, 0, 4)` / `(s, 1, 4)` | `DROP` / `CONTROL_DROP` |
| Click outside the window with a cursor item | `clickWindow(-999, 0, 0)` | `WINDOW_BORDER_LEFT` |
| Drag across menu slots | `clickWindow` with mode 5, buttons 0, 1, 2 for start, add, end | `InventoryDragEvent` |
| Double-click on an own stack, on a button | `clickWindow(s, 0, 0)` then `(s, 0, 6)` within 100 ms | `LEFT`, `DOUBLE_CLICK` |
| Two clicks 160 ms apart (above the cooldown) | two `clickWindow` calls | counts actions run |
| Click, then close in the same tick | `clickWindow` then `closeWindow` | B2 |
| Open the same menu repeatedly, click at once | the menu's own command in a loop | C4 |
| Each of the above in creative mode | `gamemode creative` first | A8 |
| Each of the above with an `accept` slot on screen | `deposit.js` menu | the pass-through path |
| Each of the above in a menu that draws in the player's inventory | `inventory.js` menu | the overlay |

**Legacy bands.** The dev server (`run/folia/plugins`) has ProtocolLib but no Via jars; copy ViaVersion, ViaBackwards and ViaRewind into it
and pass them with `XM_PLUGINS` (it copies by the start of the jar name). Record the three builds in the test output. mineflayer takes a
`version` option; use one client per band of I8: `1.8.9` (needs ViaRewind), `1.12.2`, `1.16.5` (the last before the change), `1.17.1`, `1.21.4`
(the last with full stacks in the click packet) and the current one. Note `live/README.md`: the harness already patches mineflayer to speak
the dev server's own protocol; the Via cases change only the client's version.

| Legacy case | What to do | Expected |
|---|---|---|
| Cancelled click, then a second click (ViaBackwards #394) | click a menu item, click the same slot again within 100 ms | the server sends a correction after each; the cursor is empty on the server and on the bot |
| Cancelled shift-click, swap, throw, drag (PR #1243 did not list the last three) | each once, on a button and on an own item | a full resync arrives; no item moves; no ghost on the cursor |
| Cursor held while a menu opens or closes | pick up a stack, run a command that opens a menu, close it | the stack is where the server says, once |
| Creative, legacy client | middle-click, shift-click the destroy slot, drop | nothing extra in the inventory (I4) |
| `accept` slot, legacy client | `deposit.js` with the legacy bot | the same counts as the baseline |
| Overlay menu, legacy client | `inventory.js`, with `XM_MODE=saved` | the same as the baseline; saved data holds the real items |
| Styled items | open `live/menus/i.conf` | every item shows, and a click on each leaves no ghost (I5) |
| Anvil prompt | `bot/text.js` | the same as the baseline (I6) |

Mineflayer works out the predicted slot changes of a click itself, so a click that the server should refuse can still be sent as a *raw* packet
(`bot._client.write('window_click', {...})`) with a lying cursor or changed-slots list, which is the way to try E1. Do not trust a test that only
asserts on the bot's own view: assert on the server (`xvar`, the saved player data via `/xmsave`, `/data get entity`).

Unit tests (`paper/test`) can cover what is pure: a table-driven test that every `ClickType` resolves to the handler that the schema promises, and
that `UNKNOWN` resolves to none, once F1 is decided. A mocked server cannot show client resync; do not add a test that pretends to.

## Hardening backlog

Implemented in XaliMenu 0.6.0 (`MenuClicks.kt`, `MenuListener.kt`, `MenuView.kt`, `MenuManager.kt`, `Clients.kt`, `Anvils.kt`, `Deposits.kt`, `Actions.kt`, `Effects.kt`, `Economy.kt`, tested in `ClickHardening.kt`):

- **F1 (`click.any` replay / stray keys):** `MenuClicks.resolveHandler` restricts `click.any` to the five schema button clicks (`LEFT`, `RIGHT`, `SHIFT_LEFT`, `SHIFT_RIGHT`, `MIDDLE`). `DOUBLE_CLICK`, `NUMBER_KEY`, `DROP`, `CONTROL_DROP`, `SWAP_OFFHAND`, `CREATIVE`, border clicks and `UNKNOWN` remain cancelled and never trigger `click.any`.
- **F2 & F5 (Creative clones & display-item marker):** Stacks built for display in `MenuView` (top inventory and packet overlay; never `give-item` or deposits) are tagged with `xalimenu:menu_item`. `MenuListener` blocks `InventoryCreativeEvent` for menu windows and marked items, refuses marked items in `Deposits.fits`, removes dropped/picked-up marked items, and sweeps inventories/ender chests/cursors on join, enable, close and suspicious clicks.
- **F3 & F8 (Legacy pre-1.17 & swap/drop/close resync):** `Clients.isLegacyInventoryClient` detects pre-1.17 protocols (`< 755`, 1.8.9–1.16.5 via ViaVersion). `MenuListener.scheduleResync` debounces next-tick `player.updateInventory()` after cancelled clicks for legacy clients, creative players, hotbar/offhand swaps, drops, double-clicks, drags and menu closes; `Anvils` uses `HIGHEST` priority and resyncs legacy clients too. Installed ViaVersion/ViaBackwards/ViaRewind versions are logged at startup and client protocol in debug open logs.
- **F4 (Per-player cooldown):** `click-cooldown` is tracked per player in `MenuListener` rather than per `MenuView`, so reopening a menu cannot bypass the cooldown.
- **F6 (Positive-only amounts):** `money`, `experience` and `level` require strictly positive values (aborting on zero/negative/invalid input), `health` and `food` require finite non-negative numbers, and `Economy.withdraw`/`deposit` reject non-positive amounts.
- **F7 & D1/D3 (Vanilla recipe & result windows):** `PlayerRecipeBookClickEvent` is cancelled while a menu is open, `PrepareItemCraftEvent`/`PrepareAnvilEvent`/`PrepareSmithingEvent`/`PrepareGrindstoneEvent` clear results for `MenuView` holders, and `MenuManager.problemsOf` warns on container types outside `CHEST`, `HOPPER`, `DISPENSER`, `DROPPER`, `SHULKER_BOX`, `BARREL`.
- **A11 (`MONITOR` tamper check):** `MenuListener` watches clicks and drags at `MONITOR` priority, logging a warning and forcing an immediate resync + sweep if another plugin un-cancels a menu event outside the deposit pass-through.

Fixed in 0.10.1 after the live runs: see [Holes found](#holes-found). What is left is under [Still open](#still-open);
re-run `clicks.js`, `hacked.js` and `legacy.js` on every Paper, Geyser and Via bump.

## Out of scope

Dupes that do not go through an inventory window, listed so nobody searches for them here: the book-and-quill dupe (see G3), the trident dupe
(patched in Paper 1.21.4 by 2025-02-16 per a community plugin's notes), shulker-box tile entity removal (a Forge port of Paper's fixes lists it),
and TNT, carpet and rail dupes (Paper fixed them and keeps an unsupported setting to bring vanilla's behavior back, per Paper's documentation).
All are **snippet** evidence. Chunk, piston, portal and entity-transfer dupes are not covered by this page.

## Sources

Read in full for this page:

- Modified clients and reports against other plugins (read 2026-12-02, through a fetch tool's summary): [UI-Utils](https://github.com/Coderx-Gamer/ui-utils), [NDailyRewards #174](https://github.com/BX-Team/NDailyRewards/issues/174), [PaperMC/Paper #4869](https://github.com/PaperMC/Paper/issues/4869) (offhand swap over a cancelled slot, closed 2022), [#7661](https://github.com/PaperMC/Paper/issues/7661) (phantom cursor item on reopening), [PR #11699](https://github.com/PaperMC/Paper/pull/11699) (closing through a stale `Player`, not merged), [BlockStreet #65](https://github.com/Hugo1307/BlockStreet/issues/65).

- ViaVersion family (read 2026-11-27): [ViaBackwards PR #1243](https://github.com/ViaVersion/ViaBackwards/pull/1243), [ViaBackwards #394](https://github.com/ViaVersion/ViaBackwards/issues/394), [#389](https://github.com/ViaVersion/ViaBackwards/issues/389), [#940](https://github.com/ViaVersion/ViaBackwards/issues/940), [ViaVersion #4485](https://github.com/ViaVersion/ViaVersion/issues/4485), [#4489](https://github.com/ViaVersion/ViaVersion/issues/4489), [#4558](https://github.com/ViaVersion/ViaVersion/issues/4558), [ViaRewind #567](https://github.com/ViaVersion/ViaRewind/issues/567), and the known-issues list on the [ViaBackwards page](https://modrinth.com/plugin/viabackwards).
- [PaperMC/Paper #5222, "GUI Issues & Dupes"](https://github.com/PaperMC/Paper/issues/5222): a Paper 1.16 title change, not a click bug.
- [PaperMC/Paper #1783, recipe book click event](https://github.com/PaperMC/Paper/issues/1783): auto-fill moves items with no event; EssentialsX `/recipe`.
- [LiamBMX/joshymc-plugin PR #849](https://github.com/LiamBMX/joshymc-plugin/pull/849) and [issue #1116](https://github.com/LiamBMX/joshymc-plugin/issues/1116): collect-to-cursor; the audit checklist.
- [Paper javadoc, `InventoryClickEvent`](https://jd.papermc.io/paper/1.21.11/org/bukkit/event/inventory/InventoryClickEvent.html), [`InventoryAction`](https://jd.papermc.io/paper/1.21.11/org/bukkit/event/inventory/InventoryAction.html), [`ClickType`](https://jd.papermc.io/paper/1.21.11/org/bukkit/event/inventory/ClickType.html).
- [GeyserMC #5259](https://github.com/GeyserMC/Geyser/issues/5259), [#6563](https://github.com/GeyserMC/Geyser/issues/6563), [#212](https://github.com/GeyserMC/Geyser/issues/212).
- [Quartz note, "PaperMC Dupe Glitch"](https://quartz.durocodes.me/Minecraft/PaperMC-Dupe-Glitch).

Known from search-result summaries only (open them by hand before quoting):

- Spigot Jira, all 403 to automated fetches: [SPIGOT-6145](https://hub.spigotmc.org/jira/browse/SPIGOT-6145) (HOTBAR_SWAP and offhand), [SPIGOT-6280](https://hub.spigotmc.org/jira/browse/SPIGOT-6280), [SPIGOT-6291](https://hub.spigotmc.org/jira/browse/SPIGOT-6291) (ghost item after a cancelled swap), [SPIGOT-6346](https://hub.spigotmc.org/jira/browse/SPIGOT-6346) and [SPIGOT-2816](https://hub.spigotmc.org/jira/browse/SPIGOT-2816) (creative cancel dupe), [SPIGOT-6727](https://hub.spigotmc.org/jira/browse/SPIGOT-6727) (ghost item on close), [SPIGOT-8007](https://hub.spigotmc.org/jira/browse/SPIGOT-8007), [SPIGOT-2250](https://hub.spigotmc.org/jira/browse/SPIGOT-2250), [SPIGOT-1299](https://hub.spigotmc.org/jira/browse/SPIGOT-1299), [SPIGOT-1658](https://hub.spigotmc.org/jira/browse/SPIGOT-1658) (double-click runs a purchase twice), [SPIGOT-5672](https://hub.spigotmc.org/jira/browse/SPIGOT-5672), [PLUG-409](https://hub.spigotmc.org/jira/browse/PLUG-409) (CraftEnhance, offhand).
- Forum threads: [shift double-click (478897)](https://www.spigotmc.org/threads/issue-with-inventory-double-shift-clicks.478897/), [item duping with shift click (179948)](https://www.spigotmc.org/threads/item-duping-with-shift-click.179948/), [inventory click control (382121)](https://www.spigotmc.org/threads/inventory-click-control.382121/), [cancel deletes item (308621)](https://www.spigotmc.org/threads/cancel-inventoryclickevent-deletes-item.308621/), [Bukkit 472034](https://bukkit.org/threads/cancel-inventoryclickevent-deletes-item.472034/).
- Plugin fixes: [DonutOrders PR #6](https://github.com/MeherBenSalem/DonutOrders/pull/6), [DonutOrders updates](https://builtbybit.com/resources/donutorders.69065/updates), [Order & Auction GUI updates](https://builtbybit.com/resources/order-auction-gui-plugin.82221/updates?page=5), [ChestCommands "item dup"](https://bitbucket.org/facha/chestmaster-v2.0/issues/6/item-dup).
- Geyser: [PR #67 inventory transactions](https://github.com/GeyserMC/Geyser/pull/67).
- Vanilla: Mojang tickets MC-271708, MC-271697, MC-271810, MC-44291, MC-104799, MC-207172, MC-156644, MC-58039 (bugs.mojang.com).
- Paper and others: [FixTridentDupe](https://github.com/milkteamc/FixTridentDupe), [PaperFixes](https://www.curseforge.com/minecraft/mc-mods/paperfixes).
