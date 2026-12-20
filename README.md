# XaliMenu

**XaliMenu** is a Folia-safe custom inventory menu plugin for Paper and Folia servers. Define chest menus, native Minecraft Java `1.21.6+` dialogs, and Bedrock forms in clean HOCON files, edit them live in your browser at **[menu.xali.to](https://menu.xali.to)**, or extend them through the addon API and drop-in extensions.

**AI assistance:** We use AI to help write code, tests, and docs. A human carefully reviews and tests everything before release.

> [!WARNING]
> **0.x.x — Early Development:** XaliMenu is on `0.15.1` and in active development. Configs, commands, APIs, and saved data can change between minor updates. Back up your server and check the release notes or commit log before updating.

## Documentation

Read the full guides on the **[Xalitoria Wiki](https://wiki.xalitoria.com/xali-menu/)**, or browse the Markdown sources in [`wiki/`](wiki/):

- [Home](wiki/Home.md) — overview and quick start
- [Installation](wiki/Installation.md) — setup and optional plugin hooks
- [Configuration](wiki/Configuration.md) — `config.yml`, variables, Bedrock, and web editor settings
- [Menu Format](wiki/Menu-Format.md) — HOCON syntax, matrices, pagination, Bedrock forms, and Java `1.21.6+` dialogs
- [Actions and Conditions](wiki/Actions-and-Conditions.md) — gates, abort rules, clicks, inputs, and item deposits
- [Web Editor and Relay](wiki/Web-Editor-and-Relay.md) — live browser editor at [menu.xali.to](https://menu.xali.to) and share relay
- [Commands and Permissions](wiki/Commands-and-Permissions.md) — `/xmenu`, `/xvar`, `/xvarp`, and permission nodes
- [Public API](wiki/Public-API.md) — `net.xalitoria.menu:api` (`0.15.1`, `MPL-2.0`)
- [Extensions](wiki/Extensions.md) — drop-in extension jars in `plugins/XaliMenu/extensions/`
- [Troubleshooting](wiki/Troubleshooting.md) — common fixes and diagnostics
- [REFERENCE.md](REFERENCE.md) — auto-generated reference of every HOCON key, type, default, and range

## Features

- **Flexible menus:** chest inventories, matrices, paged catalogs, animated frames, per-player and global variables, and item-deposit slots.
- **Cross-edition UI:** native Java `1.21.6+` dialogs with automatic Bedrock Cumulus form mapping and legacy Java fallbacks.
- **Live web editor:** edit menus with live previews and schema validation at [menu.xali.to](https://menu.xali.to), or share encrypted edit links through a relay.
- **DeluxeMenus importer:** convert existing menus with `/xmenu import deluxemenus`.
- **Addons and extensions:** register custom actions, conditions, catalogs, item sources, and shipped plugin menu folders.

## Requirements

- **Server:** Paper or Folia `26.2+` on **Java 25**.
- **Required plugin:** [PlaceholderAPI](https://wiki.placeholderapi.com/).
- **Optional integrations:** Vault / VaultUnlocked, ItemsAdder, Nexo, SkinsRestorer, HeadDatabase, FancyNpcs, WorldGuard, PacketEvents, ProtocolLib, ViaVersion, Floodgate, Geyser.

## Public API

Add `net.xalitoria.menu:api:0.15.1` as `compileOnly` (never shade it). See [Public API](wiki/Public-API.md) and [CONTRIBUTING.md](CONTRIBUTING.md).

## Subprojects & Contributor Docs

- [`editor/`](editor/README.md) — web editor, schema generator, and reference builder
- [`xali-web/relay`](https://github.com/Xalitoria/xali-web/tree/main/relay) — shared Cloudflare Worker & Node.js encrypted relay
- [`live/`](live/README.md) — local Mineflayer integration harness
- [`CONTRIBUTING.md`](CONTRIBUTING.md), [`PLAN.md`](PLAN.md), [`DUPLICATION.md`](DUPLICATION.md)

## Building

From the workspace root (see [`../README.md`](../README.md)):

```console
user $ scripts/xali build menu --jar
```

The plugin jar is written to `build/libs/menu/`.

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](LICENSE). The `api` module is licensed under the **Mozilla Public License Version 2.0** (`MPL-2.0`), see [`api/LICENSE`](api/LICENSE).
