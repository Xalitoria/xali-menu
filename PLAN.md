# XaliMenu plan

Our goal is to match—and where practical, go beyond—AbstractMenus while keeping XaliMenu's kebab-case HOCON schema, Java-clean addon API, Folia-safe runtime, Bedrock form support, and web editor. Completed features are documented in [`README.md`](README.md), [`editor/README.md`](editor/README.md), [`REFERENCE.md`](REFERENCE.md), and [`live/README.md`](live/README.md) (the shared relay lives in [`xali-web/relay`](https://github.com/Xalitoria/xali-web/tree/main/relay)). This file tracks only what still remains.

## Remaining features

### Plugin and schema

- **Items catalog**: Add a built-in catalog that lists configured items (similar to `values` and `inventory`), making reusable item lists easier in paged menus.
- **Player inventory extensions**: Support `matrix` layouts, animation frames, and armor/off-hand slots in the player's own inventory area.
- **Multi-word command tab completion**: Support `complete` tab completion for unregistered multi-word commands (today it works only for registered one-word commands).
- **Ongoing click-handling audits**: Original findings `F1`–`F8` and the bot test matrix in [`DUPLICATION.md`](DUPLICATION.md) are already implemented and passing. Still remaining: testing real vanilla legacy clients (such as 1.8.9 creative mode and canceled-click repair) and re-running the audit after major Paper, ViaVersion, or Geyser updates.
- **Extra validation**: Add numeric range checks on placeholder-capable text fields (such as `money.amount` and `level.amount` when given as fixed numbers), plus `ConfigChecker`-style key and value validation for `config.yml`.

### Web editor and relay

- **Hosted `/relay/` deployment**: `https://menu.xali.to/relay` is the configured default URL in `config.yml`, but the public Cloudflare Worker (`web/relay/worker.js`) still needs to be deployed (run `npx wrangler deploy` or add `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID` secrets in `Xalitoria/xali-web` for `.github/workflows/relay.yml`) so `https://menu.xali.to/relay/*` is live. Until then, self-host with `web/relay/relay.js` or deploy your own Worker (see [`xali-web/relay`](https://github.com/Xalitoria/xali-web/tree/main/relay)).
- **Real-time synced collaborative editing**: Live collaborator presence badges and slot/item highlights already ship. What remains is syncing edits in real time when multiple people open the same session (today each browser works on its own copy until saving).
- **Visual polish**:
  - Animated enchantment glint (currently shown as a single static frame).
  - Armor preview from the side and back, or rendered on a player's own skin (currently shown from the front on a plain figure).
  - Inline sentence editors (`src/inline.js`) for list-only actions and conditions (`give-item`, `all`, `gamemode`, `world`, `region`, `and`, `or`, `one-of`, `not`).

## Not yet tested live

Unit tests and automated server checks cover the logic below, but these paths have not yet been tested end-to-end with real clients or external plugins:

- **Real Bedrock clients over UDP**: Automated Geyser-Spigot, Geyser-Velocity, and Floodgate checks already pass, but real Bedrock game clients (PC Classic, Mobile Pocket/Touch, Console/Controller) over UDP still need manual testing.
- **Hosted `/relay/` round-trip**: Testing short 12-character `/xmenu edit` and `/xmenu edit --auto-reload` links against the live hosted `https://menu.xali.to/relay/` route with Nexo packs, glyphs, and items.
- **ItemsAdder and Oraxen**: Verifying resource pack discovery, glyph resolution, custom item models, and `ItemsAdder.getPackUrl` on real installations, plus real S3 `pack-url` CORS downloads and `NexoPlugin.packServer().packUrl()` on a live Nexo server.
- **Optional permission and meta hooks**: Live server checks for the `group` action and condition (Vault) and the `meta` action (LuckPerms).
- **Activators and input edge cases**: Live checks for the `entity` activator, `sneaking`/`require` activator gates, `accept` deposit slots in creative mode and non-chest inventories, and real client typing in Paper dialogs and ViaBackwards anvil prompts.

## Out of scope (left out on purpose)

- **AbstractMenus file compatibility**: XaliMenu keeps its own HOCON schema.
- **Slot-mutating actions** (`place-item`, `button-set`, `item-refresh`): Replaced by declarative `view` gates, `update`, and variables.
- **`recipe-add`**: Changing server crafting recipes is outside a menu plugin's scope.
- **Citizens**: Use FancyNpcs, or match entity NPCs with the `entity` activator.
- **JavaScript conditions and DeluxeMenus-only features**: `[meta]` / `has meta`, `javascript`, `is object`, and `[placeholder]`.
