# XaliMenu Web Editor

Zero-build static web editor for XaliMenu `.conf` files, hosted at **[menu.xali.to](https://menu.xali.to)**. Forms, defaults, ranges, and inline help come directly from `web/schema.json` (generated from the Kotlin models).

For server setup, `/xmenu edit`, `/xmenu share`, resource-pack loading, and reverse-proxy settings, see **[Web Editor and Relay](../wiki/Web-Editor-and-Relay.md)** ([Xalitoria Wiki](https://wiki.xalitoria.com/xali-menu/web-editor-and-relay/)).

## Development

Requires **Node.js 20+** and the workspace Gradle build (no npm install or build step).

```console
user $ python3 -m http.server -d menu/editor/web 8765        # serve locally at http://127.0.0.1:8765
user $ node --test menu/editor/web/test/                     # run web editor tests
user $ ./gradlew :menu:editor:schema :menu:editor:test       # regenerate & verify web/schema.json
user $ node menu/editor/tools/reference.mjs                  # regenerate ../REFERENCE.md
```

Run `:menu:editor:schema` and `node menu/editor/tools/reference.mjs` whenever you change menu models, built-in types, or KDoc comments.

## Source Layout

| Path | Role |
|---|---|
| `kotlin/com/xalitoria/menu/editor/` | `DumpSchema.kt`, `SchemaBuilder.kt`, `SchemaModel.kt`, `SourceDocs.kt` (kept in sync with `crates/editor`). |
| `test/SchemaTest.kt` | Fails if `web/schema.json` is older than the Kotlin models. |
| `web/schema.json` | Generated schema (do not edit by hand). |
| `tools/reference.mjs`, `web/src/reference.js` | Generates [`../REFERENCE.md`](../REFERENCE.md) from `schema.json` (checked by `reference.test.js`). |
| `web/src/` | Editor UI, HOCON parser/writer, validation (`check.js`), visual editors, Bedrock & Dialog previews. |
| `web/src/shared/` | Synced from [`xali-web/editor`](https://github.com/Xalitoria/xali-web/tree/main/editor) via `scripts/xali sync --web` (do not edit directly). |
| `web/test/` | Node.js test suite (`node --test`). |

## See Also

- [XaliMenu](../README.md) · [Web Editor and Relay](../wiki/Web-Editor-and-Relay.md)
- [Relay](https://github.com/Xalitoria/xali-web/tree/main/relay) · [Live tests](../live/README.md) · [Shared web editor engine](https://github.com/Xalitoria/xali-web/tree/main/editor)

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`../LICENSE`](../LICENSE). Bundled third-party files in `web/src/shared/vendor/` keep their own licenses — see [`web/src/shared/vendor/README.md`](web/src/shared/vendor/README.md).
