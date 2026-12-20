# Contributing to XaliMenu

This guide explains how the codebase is organized, how to add new features, how to test your changes, and how to write documentation comments. For user documentation, see [`README.md`](README.md). For remaining work and roadmap items, see [`PLAN.md`](PLAN.md).

## Layout

The project has three modules:

| Module | Contains |
|---|---|
| `api` | Public interfaces for addons and menu files: `Action`, `Condition`, `Catalog`, `XaliMenuApi`, `MenuExtension`, and the menu model in `model/` (`Menu`, `Item`, `Gate`, `Activator`, and more). Depends only on Bukkit/Adventure types, not the server implementation. |
| `paper` | The Paper and Folia plugin. Implements the API and runs menus in-game. |
| `editor` | The static web editor (`web/`, hosted on GitHub Pages) and the schema generator that builds `web/schema.json` from the plugin's classes and KDoc comments. See [`editor/README.md`](editor/README.md). |

Packages inside `paper`, under `mc.xalitoria.menu.paper`:

| Package | Contains |
|---|---|
| `action`, `condition`, `catalog` | Built-in actions, conditions, and catalogs (one file per group, one class per type). |
| `runtime` | Everything that happens while a menu is open: `MenuManager` (loading and opening), `MenuView` (one open window), `ItemFactory` (building items), `Gates`, `Activators`, `ActivatorListener`, `Context`, `Clients`, `Deposits`, `Anvils`, `MenuClicks`, and `MenuListener`. |
| `bedrock` | Bedrock Edition client detection, Cumulus form planning, and form rendering (`BedrockBridge`, `BedrockPlanner`, `BedrockForms`, `ClientProfile`). |
| `screen` | Packet overlays drawn in the player's own inventory (`Screens`, `PacketEventsBackend`, `ProtocolLibBackend`). |
| `format` | Reading and writing HOCON menu files and validating them against the schema. |
| `api` | Implementation of `XaliMenuApi` and the registry for built-in, addon, and extension types. |
| `extension` | Extension loader for jars in `plugins/XaliMenu/extensions` (`Extensions` rules, class loader, and `PluginHost`). The public API is `MenuExtension` and `ExtensionContext` in `api`. |
| `editor` | Server-side web editor HTTP endpoint, encrypted relay client, IP and security checks (`EditorGuard`), and held edits. |
| `command` | `/xmenu`, `/xvar`, `/xvarp`, and the dynamic commands that open menus. |
| `config`, `variable` | `config.yml`, `language/<language>.yml`, and the variable stores (memory, SQLite, and MySQL/MariaDB). |
| `hook` | Integration hooks for optional plugins: Vault (economy and permissions), SkinsRestorer, WorldGuard, FancyNpcs, HeadDatabase, ItemsAdder, Nexo, Floodgate/Geyser (Bedrock), and ViaVersion. |
| `deluxemenus` | Importer for DeluxeMenus YAML files. |
| `util` | Small internal helpers for text formatting and Kotlin `Flow` utilities. |

Whenever you change the menu model, a built-in action/condition/catalog, or a KDoc comment on any of them:

1. Run `./gradlew :menu:editor:schema` to update `editor/web/schema.json` (`:menu:editor:test` fails if it is stale).
2. Run `node editor/tools/reference.mjs` from `menu/` to regenerate [`REFERENCE.md`](REFERENCE.md) (`node --test editor/web/test/` fails if it is stale).
3. Commit both updated files alongside your code changes.

Unit tests live in `paper/test`, `api/test`, and `editor/test`. Web editor tests live in `editor/web/test` (run with `node --test`). Live server tests live in [`live/`](live/README.md).

## Adding a feature

> [!IMPORTANT]
> **Always use `kotlinx.serialization` for JSON and HOCON—never raw maps.** Menu files decode into typed model classes, editor/plugin wire traffic uses the `@Serializable` classes in `paper/.../editor/Wire.kt`, and `schema.json` uses `SchemaFile` in `editor`. Add a typed class there instead of using `mapOf` or casting `unwrapped()`.

### Adding an action, condition, or catalog

1. Add a `@Serializable` class with a `@SerialName` to the matching group file. The `@SerialName` becomes the `type` written in menu files.
2. Register the class in that file's `register` function.
3. Add a round-trip test that reads it from HOCON and writes it back (see `paper/test/MoreActions.kt`).
4. Add a row to the matching table in [`README.md`](README.md).

### Adding an item property

1. Add the field to `Item` in `api` with a KDoc comment. Add `@Within(min, max)` for numeric limits (used by both plugin checks and the editor's input boxes). For numbers or switches that can accept placeholders, use `DynamicInt` or `DynamicBoolean`.
2. Apply the property in `ItemFactory.construct` and report invalid values in `ItemFactory.validate`.
3. Add coverage in `paper/test/ItemProperties.kt` and `live/menus/i.conf`. Run `./gradlew :menu:editor:schema` so the editor form picks it up (`ConfigCheck` fails if any shipped menu produces a warning).

### Adding an activator

1. Add a subclass of `Activator` and a list for it in `ActivatorIndex`.
2. Add a pure `matches` helper in `Activators.kt` and call it from `ActivatorListener`.
3. Add validation handling in `MenuManager.activatorProblems`.

## Testing

Run the unit tests from the workspace root:

```console
user $ ./gradlew :menu:api:test :menu:paper:test
```

Unit tests cannot verify everything a real server does. For changes that affect gameplay, packets, or inventory clicks, also run the bot tests in [`live/README.md`](live/README.md) and fix any issues before committing.

## Documentation comments

Write KDoc in the style of the Gentoo wiki: short, factual, and neutral.

- Document every public class, function, and property unless its name already says everything.
- Start with what the symbol is or does in the present tense ("Returns the slot", not "Will return the slot").
- Write full sentences ending with a period, in sentence case (not Title Case).
- Use the third person. Only use "you" when giving direct instructions to an API user ("Register the type in `onEnable`").
- Avoid contractions in KDoc ("does not", not "doesn't").
- Avoid hype or filler words ("simply", "just", "easy", "powerful", "obviously", "of course").
- Put one idea per sentence, and put exceptions in the next sentence.
- Always name the unit of a number: ticks, slots, blocks, milliseconds.
- Wrap keys, values, commands, and code in backticks, and link related symbols with `[Name]`.
- Explain what happens on failure when it is not obvious.
- Use inline comments (`//`) to explain *why* something is done, not *what* the line does.

## Version control

Repositories in this workspace use Jujutsu (`jj`). Commit once a step works and its tests pass, using a one-line imperative message: `Menu: add the tool item component`.
