# Public API

`menu/api` (`net.xalitoria.menu:api`) lets Paper and Folia plugins open menus, ship their own menu folders, read and write variables, and register custom actions, conditions, catalogs, activators, item sources, item properties, tab completers, and managed extensions.

## Gradle and Maven setup

Publish repository: `https://maven.xali.host/releases`  
Artifact: `net.xalitoria.menu:api:0.14.0`

**Gradle (Kotlin DSL):**

```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.menu:api:0.14.0")
}
```

**Maven:**

```xml
<repositories>
    <repository>
        <id>xalitoria</id>
        <url>https://maven.xali.host/releases</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>net.xalitoria.menu</groupId>
        <artifactId>api</artifactId>
        <version>0.14.0</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

Declare `XaliMenu` as a dependency with `join-classpath: true` in your `paper-plugin.yml` (and load `BEFORE` XaliMenu only if you use soft-dependency hooks; otherwise XaliMenu loads before your addon and reads menus after every plugin enables). **Never shade `net.xalitoria.menu:api` into your plugin jar.**

## API design rules

Every public addon-facing signature in `net.xalitoria.menu` uses **JDK, Bukkit, Adventure, and `net.xalitoria.menu` types only**:

- No Kotlin stdlib types (`Function1`, `KClass`, `Duration`, `DefaultConstructorMarker`) cross the API boundary.
- Interfaces have **no default method bodies** (`DefaultImpls`), using Java-friendly overloads and `Runnable`/`UnaryOperator` instead.
- `menu/api/test/AddonSurface.kt` enforces both rules in CI. Plugins carrying their own isolated Kotlin runtime (via Paper's library loader) and pure Java plugins call the API cleanly without `LinkageError`.
- Always resolve `XaliMenuApi.get()` only after confirming `XaliMenu` is enabled, and keep XaliMenu imports inside a hook class if `XaliMenu` is a soft dependency.

## Core lifecycle and naming

Register your types and menu folders during `onEnable`. XaliMenu loads all menus after every plugin has enabled and automatically unregisters everything owned by your plugin when it disables.

- All custom type names use lowercase `plugin:name` format (letters, digits, `_`, `-`, `.`).
- `Settings` methods have idiomatic names in Kotlin (`string`, `int`, `long`, `double`, `boolean`, `strings`, `section`, `sections`, `requireString`) and bean names in Java (`getString`, `getInt`, `getLong`, `getDouble`, `getBoolean`, `getStrings`, `getSection`, `getSections`, `requireString`).
- **Values in `Settings` are raw text from the menu file.** Always call `ctx.parse(...)` (or `ctx.component(...)`) at runtime on any string that may contain PlaceholderAPI placeholders or `{name}` menu/catalog arguments.
- Calling `api.unregisterAll(plugin)` cleans up everything registered by `plugin`; calling `api.reloadMenus()` re-reads menus after writing or resetting menu files on disk.

## Registering plugin menu folders

Keep your plugin's default menus inside your own data folder rather than writing into `plugins/XaliMenu/menus/`. Write files only when missing (never overwrite an admin's edits on startup), register the folder in `onEnable`, and resolve the active ID with `menuId`:

**Kotlin:**

```kotlin
val api = XaliMenuApi.get()
val namespace = api.registerMenuFolder(plugin, plugin.dataFolder.resolve("menus"))
// Later, when opening a menu for a player:
val id = api.menuId(plugin, "history") ?: "$namespace:history"
api.open(player, id, listOf("recent"))
```

**Java:**

```java
XaliMenuApi api = XaliMenuApi.get();
String namespace = api.registerMenuFolder(plugin, new File(plugin.getDataFolder(), "menus"));
String id = api.menuId(plugin, "history");
if (id != null) {
    api.open(player, id, List.of("recent"));
}
```

Use `registerMenuFolder(owner, customNamespace, folder)` or `registerMenuFile(...)` to choose a namespace other than your plugin's lowercase name. If two sources claim the same namespace, XaliMenu falls back to folder paths, and `menuId(owner, name)` always returns the active ID.

## Custom actions (`Action`)

Actions run on the player's Folia region thread. Use `ctx.runLater(...)` and `ctx.console(...)` for delayed or global work, and call `ctx.abort()` if your action could not take what later actions depend on.

**Kotlin:**

```kotlin
class RewardAction(private val points: String) : Action {
    override fun run(ctx: MenuContext) {
        val amount = ctx.parse(points).toIntOrNull() ?: ctx.abort()
        MyPlugin.givePoints(ctx.player, amount)
    }
}

XaliMenuApi.get().registerAction(plugin, "myplugin:reward") { settings ->
    RewardAction(settings.string("points", "1"))
}
```

**Java:**

```java
XaliMenuApi.get().registerAction(plugin, "myplugin:reward", settings -> {
    String points = settings.getString("points", "1");
    return ctx -> {
        try {
            int amount = Integer.parseInt(ctx.parse(points));
            MyPlugin.givePoints(ctx.getPlayer(), amount);
        } catch (NumberFormatException e) {
            ctx.abort();
        }
    };
});
```

Menu file usage: `{ type = "myplugin:reward", points = "5" }`.

## Custom conditions (`Condition`)

Conditions run on the player's region thread on every refresh and click, so they must be fast and side-effect-free.

**Kotlin:**

```kotlin
XaliMenuApi.get().registerCondition(plugin, "myplugin:has-rank") { settings ->
    val rank = settings.requireString("rank")
    Condition { ctx -> MyPlugin.hasRank(ctx.player, ctx.parse(rank)) }
}
```

**Java:**

```java
XaliMenuApi.get().registerCondition(plugin, "myplugin:has-rank", settings -> {
    String rank = settings.requireString("rank");
    return ctx -> MyPlugin.hasRank(ctx.getPlayer(), ctx.parse(rank));
});
```

## Custom catalogs (`Catalog`)

A `Catalog` returns a list of `Map<String, String>` entries for paged menus. Pass sample value and setting maps so the web editor can offer `{value}` chips, preview templates, and render typed setting fields.

**Kotlin:**

```kotlin
XaliMenuApi.get().registerCatalog(
    plugin,
    "myplugin:homes",
    mapOf("name" to "home1", "world" to "world"),
    mapOf("world" to "world_nether"),
) { settings ->
    val filterWorld = settings.string("world")
    Catalog { ctx ->
        val world = filterWorld?.let(ctx::parse)
        MyPlugin.homes(ctx.player, world).map { mapOf("name" to it.name, "world" to it.world) }
    }
}
```

**Java:**

```java
XaliMenuApi.get().registerCatalog(
    plugin,
    "myplugin:homes",
    Map.of("name", "home1", "world", "world"),
    Map.of("world", "world_nether"),
    settings -> {
        String filterWorld = settings.getString("world");
        return ctx -> MyPlugin.homes(ctx.getPlayer(), filterWorld == null ? null : ctx.parse(filterWorld));
    }
);
```

## Custom activators (`ActivatorSource`)

`registerActivator` returns an `ActivatorSource`. Call `fire(player, values)` from any thread when your event occurs; `fire` matches filters on the calling thread and dispatches gates/menu opening onto the player's region thread.

**Kotlin:**

```kotlin
val emotes = XaliMenuApi.get().registerActivator(plugin, "myplugin:emote") { settings ->
    val wanted = settings.requireString("name")
    ActivatorFilter { values -> values["emote"] == wanted }
}

// Inside your event listener:
if (emotes.fire(player, mapOf("emote" to "wave"))) {
    event.isCancelled = true
}
```

**Java:**

```java
ActivatorSource emotes = XaliMenuApi.get().registerActivator(plugin, "myplugin:emote", settings -> {
    String wanted = settings.requireString("name");
    return values -> wanted.equals(values.get("emote"));
});

if (emotes.fire(player, Map.of("emote", "wave"))) {
    event.setCancelled(true);
}
```

## Custom item properties (`ItemProperty`) and item sources (`ItemSource`)

An `ItemProperty` mutates an `ItemStack` after XaliMenu applies built-in properties. Implement `ValidatedItemProperty` to report non-fatal load-time warnings to `/xmenu validate`.

```kotlin
// Menu usage: "myplugin:tag" { key = "quest", value = "intro" }
XaliMenuApi.get().registerItemProperty(
    plugin,
    "myplugin:tag",
    mapOf("key" to "quest", "value" to "intro"),
) { settings ->
    val key = settings.requireString("key")
    val value = settings.requireString("value")
    ItemProperty { item, ctx -> applyTag(item, ctx.parse(key), ctx.parse(value)) }
}
```

An `ItemSource` resolves `<prefix>:<id>` in `material` (may be called from any thread):

```kotlin
XaliMenuApi.get().registerItemSource(plugin, object : ItemSource {
    override val prefix = "myitems"
    override fun item(id: String): ItemStack? = MyItems.create(id)
})
```

## Custom tab completers (`Completer`)

Referenced in a menu's `complete` map as `@myplugin:kits`:

```kotlin
XaliMenuApi.get().registerCompleter(plugin, "myplugin:kits") { sender ->
    MyPlugin.visibleKits(sender)
}
```

## Variables API (`Variables`)

Access XaliMenu's variable store via `XaliMenuApi.get().variables`:

```kotlin
val vars = XaliMenuApi.get().variables
val scope = Scope.Player(player.uniqueId) // or Scope.Global

if (vars.isAvailable("points")) {
    val current = vars[scope, "points"]?.number ?: BigDecimal.ZERO
    vars.set(scope, "points", current.add(BigDecimal.TEN).toPlainString())
    vars.change(scope, "points") { it.add(BigDecimal.ONE) }
}
```

Reading is in-memory and thread-safe; writes are persisted asynchronously. For `network` variables, `isAvailable(name)` returns `false` until the shared database connects.

## Plugin-managed extensions

Plugins can also bundle their XaliMenu integration into a `MenuExtension` and register it with `XaliMenuApi.registerExtension(this, MyExtension())` so it participates in `/xmenu extensions`, `requiredPlugins` waiting/retiring, and `/xmenu extensions reload`. See [Extensions](Extensions#plugin-registered-extensions).
