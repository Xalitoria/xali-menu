# Inventory-menu duplication audit

This document tracks every known way a Minecraft inventory menu can duplicate, lose, or hand out items by mistake, how XaliMenu prevents each one, and what live server tests proved.

> [!NOTE]
> **Status as of 0.15.1:** This audit started on `0.6.0` (2026-11-27). **All eight original findings (`F1`–`F8`) have since been implemented** and are covered by unit tests (`ClickHardening.kt`) and live server bot suites (`clicks.js`, `hacked.js`, `legacy.js`). [Measured on a live server](#measured-on-a-live-server) reflects the latest live test results and overrides any older historical *Status* notes below.

Read [`README.md`](README.md) ("Deposit slots (`accept`)", "How a menu behaves") for user-facing guarantees, and [`CONTRIBUTING.md`](CONTRIBUTING.md) for how to test changes.

**Why this audit exists:** Servers often use ViaVersion and ViaBackwards so older Minecraft clients can join modern 26.x servers. XaliMenu's current supported floor is **Minecraft 1.13+** (`Clients.MIN_SUPPORTED_PROTOCOL = 393`, documented in [`README.md`](README.md#requirements)), though early research and `legacy.js` bot runs also probed back to 1.8.9 through ViaRewind. Because inventory menus cancel every click—and canceled clicks are the hardest packets for ViaVersion to translate—[Section I (Older clients through ViaVersion)](#i-older-clients-through-viaversion) is especially important in production.

## Contents

- [Vocabulary](#vocabulary)
- [Measured on a live server](#measured-on-a-live-server): [Setup](#setup), [Holes found](#holes-found), [What held](#what-held), [Modified clients](#modified-clients), [Still open](#still-open)
- [How far to trust this page](#how-far-to-trust-this-page)
- [How XaliMenu handles a click (0.15.1)](#how-xalimenu-handles-a-click-0151)
- [The catalog](#the-catalog): [A](#a-clicks-a-plugin-forgot-to-cancel), [B](#b-event-order-and-window-lifecycle), [C](#c-one-gesture-run-twice), [D](#d-windows-with-vanilla-logic), [E](#e-client-and-protocol), [F](#f-bedrock-and-geyser), [G](#g-persistence-and-crashes), [H](#h-values-a-menu-can-create), [I](#i-older-clients-through-viaversion)
- [Findings in XaliMenu](#findings-in-xalimenu)
- [Test matrix](#test-matrix)
- [Hardening backlog](#hardening-backlog)
- [Out of scope](#out-of-scope)
- [Sources](#sources)

## Vocabulary

- **Top and bottom inventory:** The menu's slots (`event.inventory`) vs the player's inventory rows underneath. `InventoryClickEvent.clickedInventory` tells you which one was clicked (`null` means outside the window).
- **Cursor:** The item stack held on the player's mouse pointer (belongs to the player, not the window).
- **Cancel:** Setting `event.isCancelled = true` (`event.result = DENY`). This stops the *server* change; whether the *client* shows the right item depends on the server resending the corrected slots and cursor.
- **Ghost item:** An item shown only on the client that does not exist on the server. Most forum "dupe" reports are ghosts, though some are real.
- **Real dupe:** The server actually holds two stacks instead of one (or keeps both the cost and the reward).
- **Action replay:** One player gesture runs a button's actions more than once, duplicating the *reward*.
- **Legacy / pre-hashed client:** Clients before Minecraft 1.17 (protocol `755`) lack changed-slot lists and state IDs in click packets; clients from 1.17 to 1.21.4 (protocol `< 770`) send full item stacks translated to 26.x `HashedStack`s. `Clients.versionOf(player)` reads the client protocol via ViaVersion (supported floor: `Clients.MIN_SUPPORTED_PROTOCOL = 393`, Minecraft 1.13+).

## Measured on a live server

Live test runs took place on 2026-12-02 (`0.10.1`), 2026-12-03 (`0.11.0`), 2026-12-04 (Paper standalone, Velocity, PacketEvents, ping spoofing), and `0.12.0` (Paper 26.3 + ViaVersion/ViaBackwards 1.13–26.3). Every assertion checks **server state** (`/xmdump` in `live/addon/XmDemo.java`: inventory, cursor, ender chest, ground drops, and display-item markers), never what the bot thinks it holds.

### Setup

| Component | Versions / configuration tested |
|---|---|
| Servers & proxy | Folia `26.2-7`, Paper `26.2-135`, Paper `26.3-273` (standalone and behind Velocity `4.2.0-30` / `4.3.2-SNAPSHOT` with two backends) |
| XaliMenu & packet libs | XaliMenu `0.10.1` / `0.11.0` / `0.12.0`, ProtocolLib, PacketEvents `2.14.0`, mineflayer `4.39` |
| Legacy translation (`legacy.js`) | ViaVersion `5.12.3` / `5.12.4`, ViaBackwards `5.12.3` / `5.12.4`, ViaRewind `4.2.0` |
| Bedrock / Geyser | Geyser-Spigot `2.12.1` + Floodgate-Spigot `2.2.5` (standalone, native 26.3); Geyser-Velocity `2.12.1` + Floodgate-Velocity `2.2.5` + Floodgate-Spigot `2.2.5` |
| Latency & ping spoofing | Local TCP latency/Blink proxy (200 ms RTT + TCP burst flushing) with delayed `keep_alive` replies (`player.ping` 1000–1700 ms) |

| Suite | What it tested | Result |
|---|---|---|
| `live/bot/clicks.js` | Every gesture in the [test matrix](#test-matrix) sent as raw packets on buttons, player items, and outside slots, with/without `accept` slots, in survival and creative | 128 / 128 pass |
| `live/bot/hacked.js` | [Modified client](#modified-clients) attacks, failing/aborting deposit actions, off-hand `clear-items`, `chance`-sibling gates, creative anvil paper, and input reloads | 8 holes found and fixed (3 in `0.10.1`, 5 in `0.11.0`), then all pass |
| `live/bot/legacy.js` | Historical 1.8.9 & 1.12.2 (ViaRewind) plus supported 1.16.5, 1.17.1, 1.21.4, and current clients on `dupe`, `dupea`, and `p` | 180 / 180 pass |
| Round 2 probes (`0.11.0`) | 12 non-chest container types (`workbench` through `crafter`) + special packets, 6-region Folia race (`GLOBAL` cooldown & bounded `DEC`), Geyser-Spigot + Floodgate boot + 17 live Bedrock checks | Folia stock race reproduced (1/25 dual wins) and closed (0/25 with `min = "0"`); all 12 container types and 17/17 Bedrock checks pass |
| Paper standalone + Velocity + ping spoof | Paper 26.2 standalone, Velocity 4.2.0 + 2 Paper backends (`lobby` ProtocolLib, `survival` PacketEvents), 1000–1700 ms ping spoofing + Blink bursts, `connect` switch clicks, dynamic-title overlays, Bedrock cross-cooldown & 2-tick form/picker races | 5 issues found and fixed, then 12/12 standalone + 26/26 Velocity pass |
| Paper 26.3 + Velocity 4.3.2 + Pocket UI | Paper 26.3-273 standalone and Velocity 4.3.2-SNAPSHOT + 2 Paper 26.3 backends, ping spoofing (1003–1123 ms), mobile auto-form `inventory-slots` & PUA-only lore, Pocket UI deposit cursor traps | Outdated ProtocolLib `5.5.0` degrades cleanly with 1 warning (PacketEvents passes 10/10); all 4 mobile Bedrock issues fixed |
| Paper 26.3 + Via 1.13–26.3 audit (`0.12.0`) | `legacy.js` across `1.13.2`, `1.16.5`, `1.17.1`, `1.20.4` on `xdupe`, `xdupea`, `xp` (120/120 pass), plus targeted probes on `1.13.2`, `1.16.5`, `1.20.4`, `1.21.1` for styled items (`i.conf`, I5), anvil prompts (`input` mode `ANVIL`, I6), `block_dig` hand swaps, cursor deposits, and death-while-open | 9 additional vectors hardened; 120/120 legacy checks and 16/16 targeted probes pass |

### Holes found

All eight holes below were reproduced on a live Folia server, fixed in `0.10.1` or `0.11.0`, and locked down with unit and live tests:

| Hole | What happened | Fix |
|---|---|---|
| **Hidden button stayed live** (`hacked.js` `stale`, `0.10.1`) | A one-time reward behind a `view` gate with no `refresh` gave 4 rewards in 4 clicks—no hacked client needed. | Slot `view` gates recheck at click time (`MenuView.stillShows`), including deposits, overlay slots, and Bedrock forms. |
| **Failing action refunded deposit and still gave reward** (`broken`, `0.10.1`) | `then = [broken potion, give-item]` in `accept` refunded the deposited item yet kept running `give-item` (3 free emeralds). | Any error stops `then`, and only refunds if nothing committing ran first. Failing taking/recording actions stop any list. |
| **Window survived `/xmenu reload`** (`reload`, `0.10.1`) | A menu opened before reload kept running its old actions indefinitely. | Next click on a modified or removed menu closes the window without running actions. |
| **Abort after reward refunded deposit** (`depositAbort`, `0.11.0`) | In `accept.then`, a later abort (full-inventory `give-item`, `take-item`, `stop`, or after `delay`) refunded the deposit while keeping an earlier reward. | `runDeposit` tracks whether a committing action (`commitsDeposit`) has run; aborts or failures afterward keep the item and log a warning. |
| **Off-hand/armor bypassed `clear-items`** (`offhandClear`, `0.11.0`) | A diamond in off-hand passed the `item` condition (`inventory.contents`) while `clear-items` only wiped `storageContents` (0..35), allowing infinite free trades. | `take-item` and filtered `clear-items` scan all `inventory.contents` (storage, armor, off-hand), and item checks reject menu display items. |
| **`chance` sibling broke `view` recheck** (`chanceSibling`, `0.11.0`) | A priority-0 item with `chance` in the same slot as a priority-1 one-time reward short-circuited `stillPicks` to `true`. | `stillPicksItem` always verifies the clicked item's own `stillHolds` and checks all higher-priority non-random siblings without re-rolling `chance`. |
| **Creative client placed marked anvil paper** (`inputPrompt`, `0.11.0`) | Sending `set_creative_slot` with `xalimenu:anvil_input` paper during an anvil prompt placed it in slot 0 before close. | `Anvils` blocks `InventoryCreativeEvent` and non-anvil clicks on marked paper and sweeps on the next tick. |
| **Pending `input` prompts survived reload** (`inputPrompt`, `0.11.0`) | Editing a menu to remove a reward and running `/xmenu reload` while an input prompt waited still ran the old `then`. | `Prompt` snapshots the loaded `Menu`, and `Inputs.submit`/`expire` skip stale prompts if the menu changed, was removed, or the player left. |

Additional hardening shipped alongside these fixes:

- **0.10.1:** Startup diagnostics now include ViaBackwards even when it enables after XaliMenu.
- **0.11.0 — Folia multi-region races:** Reproduced 1/25 dual wins across 6 regions on two-step `compare + variable DEC`; fixed by defaulting `cooldown` to `replace = false` (atomic claim) and adding atomic `min`/`max` bounds on `variable` numeric ops (0/25 dual wins with `min = "0"`).
- **0.11.0 — Bedrock / Geyser hardening:** Composite Floodgate + Geyser detection catches Java-account Bedrock players; `accept` deposit menus stay as chest inventories under auto-form modes; one-shot `AtomicBoolean` form guards prevent duplicate form submissions; Bedrock clients resync after canceled clicks; Bedrock forms defer by 2 ticks after closing a chest to avoid Geyser `USER_BUSY` drops.
- **0.11.0 — Velocity, PacketEvents, ping-spoofing & mobile parity:**
  - `Actions.Connect` synchronously marks `MenuView.closing = true` and detaches/closes chests and forms before backend transfer, preventing mid-transfer clicks.
  - Inventory clicks and Bedrock forms share one per-player `MenuManager.allowClick(player)` cooldown (closing active forms when opening a chest).
  - Monotonic per-player open tokens (`nextOpenToken` / `isCurrentToken`) cancel stale deferred 2-tick Bedrock forms and action pickers.
  - `Overlay.onOtherWindowOpened` preserves packet overlays when `InventoryView.setTitle` resends `OPEN_WINDOW` with the same `windowId`, and `MenuListener.onClose` always sweeps display items.
  - Broken packet backends (such as outdated ProtocolLib `5.5.0` on Paper 26.3) catch rewrite failures, log one warning, and disable cleanly.
  - Mobile Touch/Pocket UI auto-forms include `inventory-slots` buttons, strip PUA glyphs before picking lore previews, and `schedulePocketCursorReturn` returns partial/rejected deposit items from Pocket UI's invisible cursor back into the player's inventory on the next tick.
- **0.12.0 — Paper 26.3 + ViaVersion/ViaBackwards (1.13–26.3):**
  - `Clients.isPreHashedClickClient` (`protocol < 770`, covering 1.13–1.21.4) triggers debounced next-tick `player.updateInventory()` on canceled clicks and deposit offers in both `MenuListener` and `Anvils`.
  - `Anvils` restricts result submission to `MenuClicks.HANDLED_CLICKS`, removes the `Material.PAPER` restriction on `xalimenu:anvil_input`, sweeps/resyncs on drag and close, and watches `MONITOR` un-cancels.
  - `MenuClicks.isMenuDisplayItem` inspects both `xalimenu:menu_item` and `xalimenu:anvil_input`, including stacks nested inside bundles and shulker boxes; `hasMarkedInClick` also inspects `NUMBER_KEY` hotbar and `SWAP_OFFHAND` slots; place, interact, armor-stand, drag, and death-drop events all strip marked items.
  - `PlayerSwapHandItemsEvent` is canceled while a menu or anvil prompt is open; `PlayerDeathEvent` strips marked drops, closes menus, and cancels pending prompts; entry points guard against `!player.isOnline || player.isDead`.
  - `MenuListener.isDepositPassThrough` enforces an explicit `MenuClicks.BOTTOM_DEPOSIT_ACTIONS` allowlist, and `Inventory.ClearItems` also clears matching items on `player.itemOnCursor`.
  - `CraftItemEvent`, `SmithItemEvent`, `PrepareItemEnchantEvent`, `EnchantItemEvent`, and `PlayerTakeLecternBookEvent` are all canceled while a `MenuView` is open.
  - `MenuClicks.positiveDecimal` / `nonNegativeDecimal` reject scientific notation (`1e-500`, `1e9999999`) and double underflow/overflow; `Economy.withdraw`/`deposit` reject non-positive or non-finite values.

### What held

- **All matrix gestures:** No click, drag, swap, drop, out-of-range slot (`-1`, `500`, `32767`), or stale window ID moved, dropped, or created items, and only the five schema button clicks ran actions.
- **Click floods (UI-Utils *Delay packets*):** 300 buffered clicks gave 1 reward; 100 buffered deposit offers took 1 item for 1 reward.
- **Disconnect with clicks in flight:** At most 1 reward ran, and item + reward totals were conserved.
- **Non-chest containers:** All 13 non-chest container types (`workbench`, `anvil`, `smithing`, `grindstone`, `stonecutter`, `loom`, `cartography`, `enchanting`, `furnace`, `brewing`, `beacon`, `crafter`, `lectern`) passed with special packets (`enchant_item`, `name_item`, `craft_recipe_request`, `set_beacon_effect`); recheck after major server bumps.
- **Creative echo:** Marked stacks echoed via `set_creative_slot` (`xalimenu:menu_item` and `xalimenu:anvil_input`, including overlays) are refused.
- **Cursor on disconnect / switch / same-flush close:** Items held on the cursor in an `accept` menu return cleanly without loss or duplication.
- **Drops and hand swaps under overlays:** Out-of-window drops move only the player's real items; hand swaps are canceled while a menu is open.
- **Old clients (bot runs):** Server state and client view matched on every tested protocol band—including targeted 0.12.0 bot probes for styled items (`i.conf`, I5) and anvil prompts (`input` mode `ANVIL`, I6) on 1.13.2–1.21.1. *(Note: a control run with XaliMenu's legacy resync off also passed on ViaBackwards 5.12.3, which sends corrections itself; XaliMenu keeps its resync for older ViaBackwards builds and pre-1.21.5 `HashedStack` translation mismatches.)*

Mineflayer's legacy prediction is approximate (pre-1.17 waits for confirmations ViaBackwards does not send, ignores some cursor corrections, and does not predict double-clicks). A **real vanilla legacy client** (especially 1.8.9 creative mode, I4) has not yet been tested by hand.

### Modified clients

[UI-Utils](https://github.com/Coderx-Gamer/ui-utils) is a well-known mod for probing plugin GUIs (**read**), cited in real duplication reports like [NDailyRewards #174](https://github.com/BX-Team/NDailyRewards/issues/174) (**read**: delay packets, spam claim, release).

| Mod feature | What the server sees | XaliMenu defense |
|---|---|---|
| Delay packets | Burst of clicks in one tick | Per-player server-clock `click-cooldown` runs only one (setting `click-cooldown: 0` disables this). |
| Disconnect and send packets | Clicks right before disconnect | Actions run inline in order; `delay`ed actions drop if the player disconnects. |
| Close without packet | Nothing—the server still sees the window as open | **Undetectable.** This is why `view` gates and menu reloads are rechecked on every click. |
| De-sync | Server closed the window; client still draws it | Clicks arrive for a closed window ID and are ignored. |
| Fabricate packet | Arbitrary slot, button, mode, and window ID | Covered by the [test matrix](#test-matrix). |
| Send packets: off | Nothing | n/a |

### Still open

- **`open` gate is not rechecked on click (by design):** Menus often set an opening cooldown. Because a modified client can keep a window open, always put a `require` gate on sensitive buttons.
- **Unbounded two-step stock checks:** A `compare` followed by an unbounded `variable DEC` can still race across Folia regions (1/25 dual wins across 6 regions). Always use atomic `variable DEC` with `min = "0"`, `cooldown` (default `replace = false`), or `variable SET` with `replace = false`.
- **Cross-server `network` variables:** Decided locally first and synced on `poll-interval`, so two servers can both succeed inside the poll window.
- **Side effects outside the action list:** `console` commands and `delay`ed actions cannot be rolled back if a later action fails (inside `accept.then`, any committing action keeps the deposited item on later abort/failure so it cannot duplicate).
- **ViaVersion's 1.20.5–1.21.4 warning:** ViaVersion warns at startup that vanilla protocols 1.20.5–1.21.4 are easily exploitable and recommends `block-versions` if you do not need them.
- **Not manually run with real game clients:** A real Bedrock game client over UDP through Geyser (automated Geyser-Spigot/Velocity + Floodgate + Cumulus checks already pass), and manual testing with a real vanilla legacy client for creative mode (I4) and old-client styled items/anvils (I5/I6 were verified with bots on 1.13.2–1.21.1 in `0.12.0`).

## How far to trust this page

The catalog research was gathered on 2026-11-27 with two limits to keep in mind:

- **Spigot Jira blocked automated fetches (HTTP 403).** Every `SPIGOT-` ticket below comes from search summaries only and should be opened manually before citing details.
- **Many reports are historical (1.8–1.17).** Paper's inventory code has evolved greatly since then, so older reports serve as test hypotheses rather than proof of current bugs.

Each catalog item carries an evidence tag:

| Tag | Meaning |
|---|---|
| **read** | Full page or issue was fetched and read. |
| **snippet** | Known only from a search summary; full page was not opened. |
| **knowledge** | General Bukkit / Minecraft protocol knowledge; verify before relying on it. |

Public exploit tools surfaced in search results were never opened or endorsed—they are only a reminder that published holes are exploited within days.

## How XaliMenu handles a click (0.15.1)

File paths are under `menu/paper/kotlin/mc/xalitoria/menu/paper/`. *(The original `0.6.0` audit found gaps in steps 3, 4, 5, and missing tests—all noted under [Findings](#findings-in-xalimenu) and [Hardening backlog](#hardening-backlog).)*

1. **Cancel first, check later.** `MenuListener.onClick` (priority `HIGHEST`) cancels *every* click inside a `MenuView` (or `DialogFallbacks.FallbackHolder`) before inspecting click type or slot, and `MenuListener.onClickMonitor` watches at `MONITOR` priority to catch and resync if another plugin un-cancels an event.
2. **Drags, creative clicks, and special containers are blocked.** `MenuListener` cancels drags, `InventoryCreativeEvent` (`onCreative`), `PlayerSwapHandItemsEvent`, `PlayerRecipeBookClickEvent`, crafting/smithing/anvil/grindstone prepare events, enchanting, and lectern book takes while a menu is open.
3. **Deposit slots (`accept`) use an explicit allowlist.** `MenuListener.isDepositPassThrough` restores the original click result **only** for safe bottom-inventory actions in `MenuClicks.BOTTOM_DEPOSIT_ACTIONS` (rejecting `MOVE_TO_OTHER_INVENTORY` and `COLLECT_TO_CURSOR`). Clicking the deposit slot or shift-clicking an item creates a server-side `Offer` that removes the real stack first (`Deposits.reserving`) before running `then`.
4. **Only the five schema button clicks run handlers.** `MenuClicks.resolveHandler` matches only `MenuClicks.HANDLED_CLICKS` (`LEFT`, `RIGHT`, `SHIFT_LEFT`, `SHIFT_RIGHT`, `MIDDLE`). Non-button clicks (`DOUBLE_CLICK`, `NUMBER_KEY`, `DROP`, `CONTROL_DROP`, `SWAP_OFFHAND`, `CREATIVE`, border clicks, `UNKNOWN`) stay canceled and **never** fall back to `click.any`. *(In `0.6.0`, they did—fixed in F1.)*
5. **Per-player click cooldown.** `click-cooldown` (default `150` ms in `MainConfig`) is tracked per player in `MenuManager.allowClick` across both chest menus and Bedrock forms, so reopening a menu cannot reset it. *(In `0.6.0`, it was per-view—fixed in F4.)*
6. **Deferred opens and closes.** `MenuManager.open`, `Actions.Close`, and Bedrock action pickers schedule window changes on the player's Folia region scheduler rather than calling `openInventory`/`closeInventory` inline during click events (per Paper's Javadoc—see [B1](#b-event-order-and-window-lifecycle)).
7. **Display-item tagging and resyncs.** Every displayed menu item carries `xalimenu:menu_item` (`MenuClicks.markDisplayItem`), and anvil prompt paper carries `xalimenu:anvil_input`. Marked stacks (even nested in bundles/shulkers) are blocked from creative, drops, pickups, placements, and deposits, and swept on close/join/death. `MenuListener.scheduleResync` debounces next-tick `player.updateInventory()` for pre-1.21.5 clients (`Clients.isPreHashedClickClient`), Bedrock clients, creative mode, and risky clicks (`MenuClicks.RESYNC_CLICKS`).
8. **Packet-only player-inventory overlays.** Overlay items (`inventory-slots`) exist only in rewritten outgoing packets (`screen/Screens.kt` with `PacketEventsBackend` or `ProtocolLibBackend`); real player inventory is never mutated (`live/bot/inventory.js` with `XM_MODE=saved` verifies saved player data).
9. **Menus never store real items.** Slots hold display items only; `accept` consumes directly without storing stacks in the window, eliminating persistence dupes ([B3](#b-event-order-and-window-lifecycle), [G](#g-persistence-and-crashes)).

**Test coverage:** Pure click/resync/marker/bound rules are tested in `paper/test/ClickHardening.kt`, and all click modes, hacked-client vectors, and legacy protocols are exercised live by `live/bot/clicks.js`, `hacked.js`, and `legacy.js`.

## The catalog

Each entry notes what happens, its evidence tag, and its status. Click modes match Minecraft's window-click packet (`bot.clickWindow(slot, mouseButton, mode)`). Status notes reflect the original 0.6.0 audit unless updated with `(0.15.1)`.

### A. Clicks a plugin forgot to cancel

Plugins that only cancel clicks on top slots or specific click types let the remaining actions run vanilla item moves. XaliMenu cancels unconditionally first.

- **A1. Shift-click from bottom inventory into menu** (`MOVE_TO_OTHER_INVENTORY`, `SHIFT_LEFT`/`SHIFT_RIGHT`, mode 1). Handlers that check `clickedInventory == topInventory` miss it. *Evidence:* snippet (Spigot threads 179948, 382121). *Status:* covered (`MenuListener.onClick`); deposit shift-clicks read server state directly.
- **A2. Double-click "collect to cursor"** (`COLLECT_TO_CURSOR`, `DOUBLE_CLICK`, mode 6). Pulls matching stacks from **both** inventories even when clicked in the bottom inventory. *Evidence:* read (joshymc-plugin PR #849). *Status:* covered; `MenuClicks.BOTTOM_DEPOSIT_ACTIONS` excludes `COLLECT_TO_CURSOR`.
- **A3. Shift-double-click burst.** Sends one shift-click event per matching stack in the inventory. *Evidence:* snippet (Spigot thread 478897, SPIGOT-5672). *Status:* covered (`0.15.1`—canceled, rate-limited by per-player cooldown, and [F1](#f1-clickany-ran-for-double-click-number-key-drop-and-off-hand-clicks) fixed).
- **A4. Number-key swap** (`HOTBAR_SWAP`, `NUMBER_KEY`, mode 2, buttons 0–8). Can leave a hotbar ghost item if not resynced. *Evidence:* snippet (SPIGOT-6145, SPIGOT-6291). *Status:* covered (`0.15.1`—canceled + next-tick resync via [F3](#f3-no-inventory-resync-after-risky-canceled-clicks-or-close)).
- **A5. Off-hand swap (F key)** (`SWAP_OFFHAND`, mode 2, button 40). Historical 1.16.4 reports of ghost/copied off-hand items (SPIGOT-6145, PLUG-409, SPIGOT-6291). *Evidence:* snippet. *Status:* covered (`0.15.1`—`InventoryClickEvent` + `PlayerSwapHandItemsEvent` canceled, resynced, and tested in `clicks.js`).
- **A6. Drop keys over menu items** (`DROP`, `CONTROL_DROP`, mode 4; `WINDOW_BORDER_LEFT/RIGHT`). Drops real items or cursor stacks if uncanceled. *Evidence:* knowledge. *Status:* covered (canceled + resynced; display items are tagged and stripped on drop).
- **A7. Drag across slots** (`InventoryDragEvent`, mode 5). Separate event from clicks. *Evidence:* knowledge, Paper Javadoc, SPIGOT-1299 (snippet). *Status:* covered (canceled + resynced + tested in `clicks.js`).
- **A8. Middle-click and creative-mode clicks** (`CLONE_STACK`, `MIDDLE`, mode 3; `CREATIVE`, `InventoryCreativeEvent`). Creative clients are authoritative over their own inventory (SPIGOT-6346, SPIGOT-2816, SPIGOT-8007, snippets; Paper Javadoc, read). *Status:* covered (`0.15.1`—[F2](#f2-creative-mode-was-not-handled) and [F5](#f5-menu-items-carried-no-marker) tag display items, block `InventoryCreativeEvent`, and sweep).
- **A9. Bundle actions** (`PICKUP_*_BUNDLE`, `PLACE_*_BUNDLE`). Allow/deny-lists of `InventoryAction` miss new actions; cancel-all does not. *Evidence:* read (Paper 1.21.11 Javadoc: 25 actions). *Status:* covered (cancel-all + nested bundle inspection in `isMenuDisplayItem`).
- **A10. Unknown future click types** (`ClickType.UNKNOWN`, `InventoryAction.UNKNOWN`). Deny by default is mandatory. *Evidence:* read. *Status:* covered.
- **A11. Another plugin un-cancels the event.** Another listener at `HIGHEST` could set `result = ALLOW`. *Evidence:* knowledge. *Status:* covered (`0.15.1`—`MenuListener.onClickMonitor` watches at `MONITOR`, logs a warning, and forces resync + sweep).
- **A12. Confusing `event.inventory` and `clickedInventory`.** `event.inventory` is always the top menu; `clickedInventory` identifies which side was clicked. *Evidence:* knowledge. *Status:* covered.

### B. Event order and window lifecycle

- **B1. Opening or closing a window inside the click handler.** Paper's `InventoryClickEvent` Javadoc warns against calling `openInventory`/`closeInventory` inline; doing so returns the cursor mid-event. *Evidence:* read (Paper 1.21.11 Javadoc). *Status:* covered (deferred onto the player scheduler).
- **B2. Closing immediately after a canceled click.** Shift-click then Escape at high ping can leave a ghost item (SPIGOT-6727, snippet). *Status:* covered (`0.15.1`—next-tick resync on close via [F3](#f3-no-inventory-resync-after-risky-canceled-clicks-or-close), verified in `clicks.js` and `hacked.js`).
- **B3. Double-returning held items on cancel + close.** Affects GUIs that *store* real items (DonutOrders PR #6, snippet). *Status:* n/a for XaliMenu core (holds no real items); **applies to any addon or extension that stores real items** (such as kit editors or auction drafts).
- **B4. Cursor returned on window open/close.** Opening a new menu returns the cursor item to inventory, which would dupe if a reward ran before taking the cursor. *Evidence:* knowledge. *Status:* covered (`Deposits.reserving` takes first and defers `open` until settled).
- **B5. Canceled click deleting the cursor visually.** Historical reports (SPIGOT-2250, Bukkit 472034, Spigot 308621, snippets) fixed with `player.updateInventory()`. *Status:* covered (`0.15.1`—debounced next-tick resync).
- **B6. Switching views without triggering old `on-close`.** Registering the new `MenuView` before closing the old one ensures the old close event sees the new view and skips `on-close`. *Evidence:* code comment (`MenuManager`). *Status:* covered.

### C. One gesture run twice

These duplicate an *action's reward* rather than an inventory stack—the main cause of "free purchase" exploits.

- **C1. Double-click sends two clicks.** Client sends a plain click plus `DOUBLE_CLICK` (SPIGOT-1658, snippet). *Status:* covered (`0.15.1`—[F1](#f1-clickany-ran-for-double-click-number-key-drop-and-off-hand-clicks) blocks `DOUBLE_CLICK` from running `click.any`).
- **C2. Rapid click spam on buy/confirm buttons.** Common across shop/auction plugins (ChestCommands, DonutOrders v2.8, Order & Auction GUI 2.0.9, DonutShop, snippets). *Status:* covered for single-player bursts (sequential region thread + per-player `click-cooldown` + `view` recheck); use atomic `cooldown`/`variable` bounds for shared limits.
- **C3. Two players clicking one shared listing on different Folia regions.** *Evidence:* snippet (DonutOrders v2.8). *Status:* out of menu scope—backend plugins (like XaliAuctions and XaliEco) use one guarded SQL `UPDATE ... WHERE state = ...` and pass listing IDs rather than slot numbers.
- **C4. Resetting cooldown by reopening the menu.** *Evidence:* `0.6.0` code. *Status:* covered (`0.15.1`—[F4](#f4-first-click-of-each-new-view-was-not-rate-limited) moved cooldown tracking to per-player).
- **C5. Stale slot mapping on refresh, animation, or page turn.** Clicking a slot one tick after a redraw can hit a different button. *Evidence:* knowledge. *Status:* partly mitigated (`view` gates recheck at click time); menus should bind item/listing IDs into actions rather than relying on slot positions.

### D. Windows with vanilla logic

`menu.type` accepts any `InventoryType` name, so a menu could open a crafting table, anvil, furnace, or lectern—containers with built-in vanilla behaviors beyond clicks.

- **D1. Recipe-book auto-fill bypasses click events.** Clicking a recipe in a crafting menu moves items without firing `InventoryClickEvent` (Paper #1783, closed via PR #3351, **read**). *Status:* covered (`0.15.1`—[F7](#f7-menutype-accepted-windows-with-vanilla-logic) cancels `PlayerRecipeBookClickEvent` and warns on non-container types).
- **D2. Result-slot shift-clicks.** Vanilla crafting bugs (MC-271708, MC-271697, MC-271810, MC-44291, MC-104799, MC-207172, snippets). *Status:* covered (`0.15.1`—prepare/craft events clear results and clicks are canceled; tested across 12 container types).
- **D3. Anvil, smithing, grindstone, stonecutter, cartography, loom.** Vanilla computes result slots via `Prepare*Event`. *Evidence:* knowledge. *Status:* covered (`0.15.1`—prepare/craft/smith/enchant/lectern events blocked for `MenuView` and `MenuManager` warns on unsafe container types).
- **D4. Windows open on only one side.** See [Bedrock-2](#f-bedrock-and-geyser).

### E. Client and protocol

- **E1. Client stack claims in click packets.** Pre-1.21.5 clients send full stacks and 1.21.5+ clients send hashes; servers must never trust client-reported items for payments. *Evidence:* knowledge. *Status:* covered (`Deposits` reads `player.itemOnCursor` and `player.inventory.getItem(slot)` directly from server state).
- **E2. Out-of-range slots and stale window IDs.** Hacked clients send invalid slots or closed window IDs. *Evidence:* knowledge. *Status:* covered (bounds-checked lookups; Paper drops wrong window IDs; verified in `clicks.js`).
- **E3. Packet-rewritten player-inventory overlay.** Items exist only in outgoing packets. *Evidence:* README + `live/bot/inventory.js`. *Status:* covered (creative echoes of marked items also blocked in `0.15.1`).
- **E4. High click packet rates.** Mods like Mouse Tweaks or cheat clients flood click packets. *Evidence:* knowledge. *Status:* covered by per-player `click-cooldown` and `HIGHEST` cancel.

### F. Bedrock and Geyser

Geyser translates Bedrock item-stack requests into Java click packets, which behave differently from Java clients. *(Entries below are labeled `Bedrock-1`–`Bedrock-3` to distinguish them from Findings `F1`–`F8`.)*

- **Bedrock-1. Bedrock sends stack changes, not mouse buttons.** Geyser PR #67 and issue #212 (snippets) note Bedrock clients report quantity deltas rather than left/right clicks and can show ghost items in custom chests. *Status:* covered (`0.15.1`—XaliMenu supports native Cumulus forms, action pickers, and next-tick resyncs for Bedrock clients; 17 live Geyser/Floodgate checks pass).
- **Bedrock-2. `closeInventory` did not always close Bedrock windows.** Server closed the window while Bedrock kept clicking it; mostly fixed in Geyser PR #5346 except horse inventories (Geyser #5259, **read**). *Status:* mitigated (stale window clicks are ignored server-side; use current Geyser builds).
- **Bedrock-3. Recipe-book auto-craft ghost on Bedrock.** Visual revert only (Geyser #6563, **read**). *Status:* n/a unless using a crafting-type menu on Bedrock.

### G. Persistence and crashes

- **G1. Server stop while a menu holds real items.** Custom inventories are not saved by vanilla. *Evidence:* knowledge. *Status:* n/a (XaliMenu holds no real items; overlay leaves real inventory intact).
- **G2. Reload or disable with windows open.** `MenuManager.closeAll()` closes open menus cleanly, and `Anvils` clears and sweeps marked paper. *Status:* covered.
- **G3. Kick or failed save rollback.** A kick before player data saves can revert inventory changes (such as the patched 2024–25 Paper book-and-quill dupe—Quartz note, **read**). *Status:* n/a for menu code; avoid giving items and immediately `connect`-ing or kicking in the same tick.
- **G4. Dropping items while disconnecting.** Historical Paper issue (snippet), already fixed in Paper. *Status:* n/a.

### H. Values a menu can create

Not an inventory glitch, but the same risk: a player-controlled number reverses an action.

- **H1. Negative amounts.** Passing `-50` to a `take` action could add XP or deposit money instead of charging. *Evidence:* `0.6.0` code ([F6](#f6-negative-amounts-reversed-money-and-experience)). *Status:* covered (`0.15.1`—strict positive checks and decimal validation).
- **H2. Player-typed menu arguments in commands.** Arguments strip `%` and control characters, but `-`, quotes, or spaces in `...` args still pass through. *Evidence:* README. *Status:* partly (sanitized for formatting/placeholders; menu authors should validate args before using them in sensitive commands or regexes).

### I. Older clients through ViaVersion

When client and server speak different Minecraft versions, ViaVersion translates click packets—especially across protocol 1.17 (changed slots + state ID added) and 1.21.5 (hashes replaced full stacks). All issues below were **read** on 2026-11-27 unless noted.

- **I1. Canceled clicks were not repaired for pre-1.17 clients.** Via translated old clicks with an empty changed-slots list, so the server sent no correction and the client kept ghost items ([ViaBackwards #389](https://github.com/ViaVersion/ViaBackwards/issues/389), [#394](https://github.com/ViaVersion/ViaBackwards/issues/394)). *Status:* covered (`0.15.1`—[F8](#f8-every-click-is-canceled-which-legacy-clients-handle-worst) sends debounced next-tick `player.updateInventory()` for all pre-1.21.5 clients).
- **I2. ViaBackwards PR #1243 fix.** Merged 2026-04-10 (`63afb2d`), remapping `CONTAINER_SET_CONTENT`, resending cursor (`-1`, `-1`), and forcing resyncs on shift-click/swap/throw/drag. *Status:* documented in [`README.md`](README.md#requirements) alongside XaliMenu's own next-tick resync fallback.
- **I3. Drag loss on 1.8 clients (with or without menus).** [ViaVersion #4485](https://github.com/ViaVersion/ViaVersion/issues/4485) (1.8 client on 1.21.4) lost items when dragging in the player's own inventory; closed *not planned* as a duplicate of [#4487](https://github.com/ViaVersion/ViaVersion/issues/4487) (related click-packet tracker [#4489](https://github.com/ViaVersion/ViaVersion/issues/4489)). *Status:* n/a for XaliMenu (and 1.8 is below XaliMenu's 1.13+ floor; see I9).
- **I4. Creative mode on legacy clients.** [ViaRewind #567](https://github.com/ViaVersion/ViaRewind/issues/567) (1.8/1.9.4 creative destroy/drop bugs) and [ViaBackwards #940](https://github.com/ViaVersion/ViaBackwards/issues/940) (1.21.1 destroy-slot desync). Combined with A8 and [Finding F2](#f2-creative-mode-was-not-handled), creative mode on legacy clients remains the trickiest edge case. *Status:* hardened server-side; manual real-client testing still open.
- **I5. Styled item data round-trip mismatches.** [ViaVersion #4558](https://github.com/ViaVersion/ViaVersion/issues/4558) (fixed in `97b411a`) caused visual dupes only on items with specific text components or potion metadata. *Status:* covered (`0.12.0`—`Clients.isPreHashedClickClient` resyncs all 1.13–1.21.4 clients, and live bot probes passed on `live/menus/i.conf` across 1.13.2–1.21.1).
- **I6. Anvil `input` prompts on pre-1.21.6 clients.** Clients without dialogs (< 1.21.6, protocol `771`) receive a translated anvil prompt. *Status:* covered (`0.12.0`—`Anvils` hardened and verified with live bot probes on 1.13.2–1.21.1; manual real-client typing remains on `PLAN.md`).
- **I7. Packet overlays on translated connections.** Outgoing-only packet rewrites cannot touch real items, though visual alignment needed verification. *Status:* covered (`legacy.js` passes on `p` across 1.8.9–26.1).
- **I8. Protocol bands.** 1.8 (no off-hand/bundles/dialogs), 1.9–1.16 (old click packet), 1.17–1.21.4 (full-stack changed slots), and 1.21.5+ (hashed stacks) each translate differently. *Evidence:* knowledge. *Status:* `legacy.js` tests one client per band.
- **I9. Triage rule.** Always reproduce a bug without ViaVersion first. If it only happens through Via, record the client protocol (`Clients.versionOf`) and exact ViaVersion/ViaBackwards/ViaRewind builds (logged by XaliMenu at startup) and report it upstream.

## Findings in XaliMenu

The eight findings below (`F1`–`F8`) were identified during the initial `0.6.0` code review and are referenced by `paper/test/ClickHardening.kt`. **All eight are now implemented as of `0.15.1`.**

### F1. `click.any` ran for double-click, number-key, drop, and off-hand clicks

**Status (0.15.1):** Implemented (`MenuClicks.HANDLED_CLICKS` and `MenuClicks.resolveHandler`, tested in `ClickHardening.kt`).

In `0.6.0`, any click type without its own handler fell back to `click.any`—so a double-click (plain click + `DOUBLE_CLICK`), number-key press, or drop key could replay a button's actions (C1, C2). Now `MenuClicks.resolveHandler` matches only the five schema button clicks (`LEFT`, `RIGHT`, `SHIFT_LEFT`, `SHIFT_RIGHT`, `MIDDLE`) and ignores everything else.

*Repro test used:* a menu with only `click.any` running `{ type = "variable", name = "n", op = "INC", value = "1" }`, verifying click + double-click increments once.

### F2. Creative mode was not handled

**Status (0.15.1):** Implemented (`MenuListener.onCreative`, `MenuClicks.MENU_ITEM_MARK`, `MenuClicks.ANVIL_ITEM_MARK`, next-tick resync, and sweeps, tested in `ClickHardening.kt` and `clicks.js`).

In `0.6.0`, creative middle-clicks (`CLONE_STACK`) and `InventoryCreativeEvent` were not specifically handled, risking leaked copies of display items—or real item previews from plugins like XaliAuctions (A8). Now display items are tagged, `InventoryCreativeEvent` is blocked for menus and marked items, and inventories are resynced and swept.

### F3. No inventory resync after risky canceled clicks or close

**Status (0.15.1):** Implemented (`MenuClicks.RESYNC_CLICKS`, `MenuListener.scheduleResync` on swaps/drops/double-clicks/drags/closes, tested in `ClickHardening.kt` and `clicks.js`).

In `0.6.0`, only overlay menus resynced the player's inventory on close, leaving hotbar swaps, off-hand swaps, drops, and fast closes open to client ghosts (A4, A5, B2, B5). XaliMenu now debounces a next-tick `player.updateInventory()` for all risky click types and menu closes.

### F4. First click of each new view was not rate-limited

**Status (0.15.1):** Implemented (`MenuManager.allowClick` per-player cooldown shared across chests and Bedrock forms).

In `0.6.0`, `lastClick` lived on `MenuView` starting at `0`, so reopening a menu bypassed `click-cooldown` (C4). Moving the timestamp to per-player state closed this gap.

### F5. Menu items carried no marker

**Status (0.15.1):** Implemented (`MenuClicks.markDisplayItem` with `xalimenu:menu_item`, plus recursive bundle/shulker checks in `isMenuDisplayItem` and `sweepDisplayItems`).

In `0.6.0`, only anvil prompt paper had a PDC tag. Now every displayed menu item (never `give-item` or deposit outputs) is marked so any escaped stack is rejected from deposits, interactions, placements, drops, and pickups, and automatically swept away.

### F6. Negative amounts reversed `money` and `experience`

**Status (0.15.1):** Implemented (`MenuClicks.positiveInt`, `positiveDecimal`, `nonNegativeDecimal`, `nonNegativeDouble`, and `Economy` sign/finite checks, tested in `ClickHardening.kt`).

In `0.6.0`, string-parsed amounts in `money` and `experience` accepted negative numbers—so `{ type = "experience", amount = "{n}", take = true }` with `n = -50` gave XP instead of taking it (H1). Now `money`, `experience`, and `level` require strictly positive values (rejecting scientific notation and overflow/underflow), and `health`/`food` require finite non-negative numbers.

### F7. `menu.type` accepted windows with vanilla logic

**Status (0.15.1):** Implemented (`MenuClicks.SAFE_CONTAINER_TYPES`, load-time warnings, and event blocks for recipe book, craft, anvil, smithing, grindstone, enchanting, and lectern events).

In `0.6.0`, `menu.type` accepted any `InventoryType` without blocking vanilla recipe or prepare events (D1, D3). Now XaliMenu cancels all non-chest container events while a `MenuView` is open and warns when a menu uses a type outside `CHEST`, `HOPPER`, `DISPENSER`, `DROPPER`, `SHULKER_BOX`, and `BARREL`.

### F8. Every click is canceled, which legacy clients handle worst

**Status (0.15.1):** Implemented (`Clients.isLegacyInventoryClient`, `Clients.isPreHashedClickClient`, `MenuListener.scheduleResync`, `Anvils`, startup Via version logging, and README documentation of ViaBackwards PR #1243).

In `0.6.0`, `Clients.versionOf` was used only for dialogs, so pre-1.17 clients received no resync after canceled clicks (see I1–I2). Today, XaliMenu detects pre-1.21.5 clients (`protocol < 770`, covering the supported 1.13–1.21.4 band and older ViaRewind clients), schedules a debounced next-tick `player.updateInventory()` on canceled clicks and deposit offers, logs installed Via plugin versions at startup, and documents the recommended ViaBackwards build in [`README.md`](README.md#requirements).

### What was already right from the start

Keep these foundations intact on every future change: unconditional `HIGHEST` cancel before logic; drag cancellation; server-side deposit reading and take-first reservation (`Deposits`); deferred `open`/`close`; registering the new view before closing the old one; packet-only overlays; and anvil paper marking and sweeping.

## Test matrix

Run the matrix both natively (no ViaVersion) and across legacy bands. A failure in both is a plugin bug; a failure only on translated clients points to ViaVersion.

`live/bot/clicks.js` runs this matrix (mirroring `deposit.js`), taking snapshots of inventory, cursor, off-hand, and menu slots before and 700 ms after each gesture, then checking server state via `/xmdump`. Expected result on every row: **nothing moved, cursor is unchanged or empty, and any action ran at most once**.

| Case | Raw call (`bot.clickWindow`) | Bukkit event |
|---|---|---|
| Plain click on button | `(s, 0, 0)` / `(s, 1, 0)` | `LEFT` / `RIGHT` |
| Shift-click on button or own item | `(s, 0, 1)` | `SHIFT_LEFT` |
| Number key onto menu slot | `(s, n, 2)` (`n` = 0–8) | `NUMBER_KEY` |
| Off-hand swap | `(s, 40, 2)` | `SWAP_OFFHAND` |
| Middle click (creative) | `(s, 2, 3)` | `MIDDLE`, `CREATIVE` |
| Drop / Ctrl-drop | `(s, 0, 4)` / `(s, 1, 4)` | `DROP` / `CONTROL_DROP` |
| Click outside window with cursor item | `(-999, 0, 0)` | `WINDOW_BORDER_LEFT` |
| Drag across menu slots | mode `5`, buttons `0`, `1`, `2` | `InventoryDragEvent` |
| Double-click on own stack or button | `(s, 0, 0)` then `(s, 0, 6)` within 100 ms | `LEFT`, `DOUBLE_CLICK` |
| Two clicks 160 ms apart (past cooldown) | two `clickWindow` calls | verifies action count |
| Click then close in same tick | `clickWindow` + `closeWindow` | B2 |
| Rapid reopen + click | menu command in a loop | C4 |
| All of the above in creative mode | `gamemode creative` first | A8 |
| All of the above with an `accept` slot | `deposit.js` menu | pass-through allowlist |
| All of the above with an overlay menu | `inventory.js` menu | packet overlay |

**Legacy bands (`live/bot/legacy.js`):** Copy ViaVersion, ViaBackwards, and (for historical pre-1.13 probes) ViaRewind into `run/folia/plugins` and pass them with `XM_PLUGINS`. Supported bands start at `1.13+` (`Clients.MIN_SUPPORTED_PROTOCOL = 393`: `1.13.2`, `1.16.5`, `1.17.1`, `1.21.4`, and current), with optional historical `1.8.9` / `1.12.2` ViaRewind runs.

| Legacy case | What it tests | Expected |
|---|---|---|
| Two fast canceled clicks (ViaBackwards #394) | Click same menu slot twice within 100 ms | Server resyncs; cursor stays empty on both sides |
| Shift-click, swap, throw, drag | Each once on button and own item | Full resync arrives; nothing moves; no ghost cursor |
| Cursor held across menu open/close | Hold stack, open menu by command, close | Stack returns once where the server says |
| Creative on legacy client | Middle-click, destroy slot, drop | No extra items (I4) |
| `accept` slot on legacy client | Deposit offers | Counts match baseline |
| Overlay menu on legacy client | `inventory.js` with `XM_MODE=saved` | Saved player data holds only real items |
| Styled items | `live/menus/i.conf` | All items show; clicking leaves no ghosts (I5) |
| Anvil prompt | `bot/text.js` | Matches baseline (I6) |

Always assert on server state (`/xmdump`, `xvar`, `/xmsave`), never on the bot's local inventory cache. Raw forged packets (`bot._client.write('window_click', ...)`) test E1.

## Hardening backlog

All original findings (`F1`–`F8`) were implemented starting in `0.6.0` (`MenuClicks.kt`, `MenuListener.kt`, `MenuView.kt`, `MenuManager.kt`, `Clients.kt`, `Anvils.kt`, `Deposits.kt`, `Actions.kt`, `Effects.kt`, `Economy.kt`, verified by `ClickHardening.kt`):

- **F1 (`click.any` replay / stray keys):** `MenuClicks.resolveHandler` restricts `click.any` to the five button clicks (`LEFT`, `RIGHT`, `SHIFT_LEFT`, `SHIFT_RIGHT`, `MIDDLE`).
- **F2 & F5 (Creative clones & display-item marker):** Display stacks carry `xalimenu:menu_item`; `MenuListener` blocks `InventoryCreativeEvent` and marked interactions/drops/pickups/deposits and sweeps inventories/ender chests/cursors.
- **F3 & F8 (Legacy & pre-1.21.5 / swap / drop / close resync):** `Clients.isLegacyInventoryClient` (`< 755`) and `Clients.isPreHashedClickClient` (`< 770`, covering the supported 1.13–1.21.4 band plus older ViaRewind builds) trigger debounced next-tick `player.updateInventory()` alongside creative mode, Bedrock, swaps, drops, double-clicks, drags, and closes. Startup logs record installed Via builds.
- **F4 (Per-player cooldown):** `click-cooldown` tracks per player across both chests and Bedrock forms.
- **F6 (Positive-only amounts):** Strict positive checks on `money`, `experience`, `level`, and `Economy`, plus finite non-negative checks on `health`/`food`.
- **F7 & D1/D3 (Vanilla recipe & result windows):** Blocks `PlayerRecipeBookClickEvent` and prepare/craft/smith/enchant/lectern events while a `MenuView` is open; warns on container types outside `CHEST`, `HOPPER`, `DISPENSER`, `DROPPER`, `SHULKER_BOX`, `BARREL`.
- **A11 (`MONITOR` tamper check):** Logs a warning and forces resync + sweep if another plugin un-cancels a menu click or drag outside deposit pass-through.

Live audit follow-ups (`0.10.1`–`0.12.0`) are listed under [Holes found](#holes-found), and remaining items under [Still open](#still-open). Re-run `clicks.js`, `hacked.js`, and `legacy.js` on every major Paper, Geyser, or ViaVersion update.

## Out of scope

Non-menu dupes excluded from this audit (all **snippet** evidence): book-and-quill dupe (G3), trident dupe (patched in Paper 1.21.4), shulker-box tile-entity removal, TNT/carpet/rail dupes, and chunk/piston/portal/entity-transfer dupes.

## Sources

Read in full:

- Modified clients and plugin reports (read 2026-12-02): [UI-Utils](https://github.com/Coderx-Gamer/ui-utils), [NDailyRewards #174](https://github.com/BX-Team/NDailyRewards/issues/174), [PaperMC/Paper #4869](https://github.com/PaperMC/Paper/issues/4869), [#7661](https://github.com/PaperMC/Paper/issues/7661), [PR #11699](https://github.com/PaperMC/Paper/pull/11699), [BlockStreet #65](https://github.com/Hugo1307/BlockStreet/issues/65).
- ViaVersion family (read 2026-11-27): [ViaBackwards PR #1243](https://github.com/ViaVersion/ViaBackwards/pull/1243), [ViaBackwards #394](https://github.com/ViaVersion/ViaBackwards/issues/394), [#389](https://github.com/ViaVersion/ViaBackwards/issues/389), [#940](https://github.com/ViaVersion/ViaBackwards/issues/940), [ViaVersion #4485](https://github.com/ViaVersion/ViaVersion/issues/4485), [#4487](https://github.com/ViaVersion/ViaVersion/issues/4487) (duplicate target of `#4485`), [#4489](https://github.com/ViaVersion/ViaVersion/issues/4489), [#4558](https://github.com/ViaVersion/ViaVersion/issues/4558), [ViaRewind #567](https://github.com/ViaVersion/ViaRewind/issues/567), and the [ViaBackwards Modrinth page](https://modrinth.com/plugin/viabackwards).
- [PaperMC/Paper #5222](https://github.com/PaperMC/Paper/issues/5222) and [#1783](https://github.com/PaperMC/Paper/issues/1783).
- [LiamBMX/joshymc-plugin PR #849](https://github.com/LiamBMX/joshymc-plugin/pull/849) and [issue #1116](https://github.com/LiamBMX/joshymc-plugin/issues/1116).
- Paper Javadoc: [`InventoryClickEvent`](https://jd.papermc.io/paper/1.21.11/org/bukkit/event/inventory/InventoryClickEvent.html), [`InventoryAction`](https://jd.papermc.io/paper/1.21.11/org/bukkit/event/inventory/InventoryAction.html), [`ClickType`](https://jd.papermc.io/paper/1.21.11/org/bukkit/event/inventory/ClickType.html).
- [GeyserMC #5259](https://github.com/GeyserMC/Geyser/issues/5259), [#6563](https://github.com/GeyserMC/Geyser/issues/6563), [#212](https://github.com/GeyserMC/Geyser/issues/212).
- [Quartz note, "PaperMC Dupe Glitch"](https://quartz.durocodes.me/Minecraft/PaperMC-Dupe-Glitch).

Known from search summaries only (open manually before citing):

- Spigot Jira (HTTP 403): [SPIGOT-6145](https://hub.spigotmc.org/jira/browse/SPIGOT-6145), [SPIGOT-6280](https://hub.spigotmc.org/jira/browse/SPIGOT-6280), [SPIGOT-6291](https://hub.spigotmc.org/jira/browse/SPIGOT-6291), [SPIGOT-6346](https://hub.spigotmc.org/jira/browse/SPIGOT-6346), [SPIGOT-2816](https://hub.spigotmc.org/jira/browse/SPIGOT-2816), [SPIGOT-6727](https://hub.spigotmc.org/jira/browse/SPIGOT-6727), [SPIGOT-8007](https://hub.spigotmc.org/jira/browse/SPIGOT-8007), [SPIGOT-2250](https://hub.spigotmc.org/jira/browse/SPIGOT-2250), [SPIGOT-1299](https://hub.spigotmc.org/jira/browse/SPIGOT-1299), [SPIGOT-1658](https://hub.spigotmc.org/jira/browse/SPIGOT-1658), [SPIGOT-5672](https://hub.spigotmc.org/jira/browse/SPIGOT-5672), [PLUG-409](https://hub.spigotmc.org/jira/browse/PLUG-409).
- Forum threads: [shift double-click (478897)](https://www.spigotmc.org/threads/issue-with-inventory-double-shift-clicks.478897/), [shift-click dupe (179948)](https://www.spigotmc.org/threads/item-duping-with-shift-click.179948/), [inventory click control (382121)](https://www.spigotmc.org/threads/inventory-click-control.382121/), [cancel deletes item (308621)](https://www.spigotmc.org/threads/cancel-inventoryclickevent-deletes-item.308621/), [Bukkit 472034](https://bukkit.org/threads/cancel-inventoryclickevent-deletes-item.472034/).
- Plugin fixes: [DonutOrders PR #6](https://github.com/MeherBenSalem/DonutOrders/pull/6), [DonutOrders updates](https://builtbybit.com/resources/donutorders.69065/updates), [Order & Auction GUI updates](https://builtbybit.com/resources/order-auction-gui-plugin.82221/updates?page=5), [ChestCommands "item dup"](https://bitbucket.org/facha/chestmaster-v2.0/issues/6/item-dup).
- Geyser: [PR #67 inventory transactions](https://github.com/GeyserMC/Geyser/pull/67).
- Vanilla: Mojang tickets MC-271708, MC-271697, MC-271810, MC-44291, MC-104799, MC-207172, MC-156644, MC-58039 (`bugs.mojang.com`).
- Paper and others: [FixTridentDupe](https://github.com/milkteamc/FixTridentDupe), [PaperFixes](https://www.curseforge.com/minecraft/mc-mods/paperfixes).
