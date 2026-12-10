# Public API

`net.xalitoria.menu:api` lets Paper and Folia plugins open menus, ship menu folders, read and write variables, and register custom actions, conditions, catalogs, activators, item sources, item properties, tab completers, and managed extensions.

## Gradle and Maven setup

Repository: `https://maven.xali.host/releases`  
Artifact: `net.xalitoria.menu:api:0.14.0`

**Gradle (Kotlin DSL):**

**File:** `build.gradle.kts`
```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.menu:api:0.14.0")
}
```

**Maven:**

**File:** `pom.xml`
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

Declare `XaliMenu` with `join-classpath: true` in `paper-plugin.yml` (set `required: false` if optional). **Never shade `net.xalitoria.menu:api` into your plugin jar.**

**File:** `paper-plugin.yml`
```yaml
dependencies:
  server:
    XaliMenu:
      load: BEFORE
      required: false
      join-classpath: true
```

## API design rules

All public addon-facing signatures in `net.xalitoria.menu` use **JDK, Bukkit, Adventure, and `net.xalitoria.menu` types only**:

- No Kotlin stdlib types (`Function1`, `KClass`, `Duration`, `DefaultConstructorMarker`) cross the API boundary.
- Interfaces contain no default method bodies (`DefaultImpls`); Java-friendly overloads and `Runnable`/`UnaryOperator` are used instead.
- Both constraints are enforced automatically in CI (`api/test/AddonSurface.kt`), so Java plugins and Kotlin plugins using isolated runtimes call the API without `LinkageError`.
- Call `XaliMenuApi.get()` only after confirming `XaliMenu` is enabled, and keep XaliMenu imports in a dedicated hook class when `XaliMenu` is a soft dependency.

## Core lifecycle and naming

Register types and menu folders in `onEnable`. XaliMenu loads all menus after every plugin has enabled and automatically unregisters everything owned by your plugin when it disables.

- Custom type names use lowercase `plugin:name` format (`a-z`, `0-9`, `_`, `-`, `.`).
- `Settings` uses idiomatic names in Kotlin (`string`, `int`, `long`, `double`, `boolean`, `strings`, `section`, `sections`, `requireString`) and JavaBean names in Java (`getString`, `getInt`, `getLong`, `getDouble`, `getBoolean`, `getStrings`, `getSection`, `getSections`, `requireString`).
- **`Settings` returns raw text from the `.conf` file.** Call `ctx.parse(...)` (or `ctx.component(...)`) at runtime on any string that may contain placeholders or `{name}` arguments.
- `api.unregisterAll(plugin)` removes all registrations owned by `plugin`; `api.reloadMenus()` re-reads menus after writing or resetting files on disk.

## Registering plugin menu folders

Store default menus in your plugin's own data folder rather than writing into `plugins/XaliMenu/menus/`. Write missing files only (never overwrite admin edits on startup), register the folder in `onEnable`, and resolve the active ID with `menuId`:

**Kotlin:**

```kotlin
val api = XaliMenuApi.get()
val namespace = api.registerMenuFolder(plugin, plugin.dataFolder.resolve("menus"))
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

Use `registerMenuFolder(owner, customNamespace, folder)` or `registerMenuFile(...)` to pick a namespace other than your plugin's lowercase name. When two sources claim the same namespace, XaliMenu falls back to folder paths and `menuId(owner, name)` returns the active ID.

## Custom actions (`Action`)

Actions execute on the viewer's Folia region thread. Use `ctx.runLater(...)` and `ctx.console(...)` for delayed or global work, and call `ctx.abort()` if your action could not take what later actions depend on.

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

Menu usage:

```hocon
actions = [{ type = "myplugin:reward", points = "5" }]
```

## Custom conditions (`Condition`)

Conditions run on the viewer's region thread on every refresh and click; keep them fast and side-effect-free.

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

Menu usage:

```hocon
require = [{ condition = { type = "myplugin:has-rank", rank = "vip" } }]
```

## Custom catalogs (`Catalog`)

A `Catalog` returns a list of `Map<String, String>` entries for paged menus. Supply sample value and setting maps so the web editor can offer `{value}` chips, preview templates, and typed setting fields.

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

`registerActivator` returns an `ActivatorSource`. Call `fire(player, values)` from any thread; `fire` evaluates filters on the calling thread and dispatches gates and menu opening onto the player's region thread.

**Kotlin:**

```kotlin
val emotes = XaliMenuApi.get().registerActivator(plugin, "myplugin:emote") { settings ->
    val wanted = settings.requireString("name")
    ActivatorFilter { values -> values["emote"] == wanted }
}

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

An `ItemProperty` mutates an `ItemStack` after built-in properties apply. Implement `ValidatedItemProperty` to emit non-fatal warnings in `/xmenu validate`.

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

Access variables through `XaliMenuApi.get().variables`:

```kotlin
val vars = XaliMenuApi.get().variables
val scope = Scope.Player(player.uniqueId) // or Scope.Global

if (vars.isAvailable("points")) {
    val current = vars[scope, "points"]?.number ?: BigDecimal.ZERO
    vars.set(scope, "points", current.add(BigDecimal.TEN).toPlainString())
    vars.change(scope, "points") { it.add(BigDecimal.ONE) }
}
```

Reads are in-memory and thread-safe; writes persist asynchronously. For `network` variables, `isAvailable(name)` returns `false` until the shared database connects.

## Plugin-managed extensions

Plugins can also package their integration as a `MenuExtension` and register it with `XaliMenuApi.registerExtension(this, MyExtension())` so it participates in `/xmenu extensions`, `requiredPlugins` lifecycle handling, and `/xmenu extensions reload`. See [Extensions](Extensions#plugin-registered-extensions).
