# Public API

`net.xalitoria.menu:api` lets Paper and Folia plugins open menus, ship their own menu folders, read and write variables, and register custom actions, conditions, catalogs, activators, item sources, item properties, tab completers, and managed extensions.

## Dependency Setup

Add `net.xalitoria.menu:api:0.15.1` as `compileOnly` (Gradle) or `provided` (Maven). **Never shade `net.xalitoria.menu:api` into your plugin jar.**

### Gradle (Kotlin DSL)

**File:** `build.gradle.kts`
```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.menu:api:0.15.1")
}
```

### Gradle (Groovy DSL)

**File:** `build.gradle`
```groovy
repositories {
    maven { url = uri("https://maven.xali.host/releases") }
}

dependencies {
    compileOnly "net.xalitoria.menu:api:0.15.1"
}
```

### Maven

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
        <version>0.15.1</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

### Plugin Descriptor

Declare `XaliMenu` with `join-classpath: true` in `paper-plugin.yml` (use `required: false` if XaliMenu is optional):

**File:** `paper-plugin.yml`
```yaml
dependencies:
  server:
    XaliMenu:
      load: BEFORE
      required: false
      join-classpath: true
```

### Optional Dependency Guard

When `XaliMenu` is optional (`required: false`), check that it is enabled before loading any hook class that imports `net.xalitoria.menu.*`:

**Kotlin:**

```kotlin
override fun onEnable() {
    if (server.pluginManager.isPluginEnabled("XaliMenu")) {
        XaliMenuHook(this).register()
    }
}
```

**Java:**

```java
@Override
public void onEnable() {
    if (getServer().getPluginManager().isPluginEnabled("XaliMenu")) {
        new XaliMenuHook(this).register();
    }
}
```

## API Design Rules

Every public addon signature in `net.xalitoria.menu` uses **only JDK, Bukkit, Adventure, and `net.xalitoria.menu` types**:

- No Kotlin stdlib types (`Function1`, `KClass`, `Duration`, `DefaultConstructorMarker`) cross the API boundary.
- Interfaces have no default method bodies; Java-friendly overloads and `Runnable`/`UnaryOperator` are used instead.
- Automated tests enforce these rules so both Java plugins and Kotlin plugins with separate Kotlin runtimes can call the API without `LinkageError`.

## Lifecycle and Naming

Register custom types and menu folders during `onEnable`. XaliMenu loads menus after every plugin enables and automatically unregisters everything owned by your plugin when it disables.

- Custom type names use lowercase `plugin:name` format (`a-z`, `0-9`, `_`, `-`, `.`).
- `Settings` exposes Kotlin-style getters (`string`, `int`, `long`, `double`, `boolean`, `strings`, `section`, `sections`, `requireString`) and JavaBean getters (`getString`, `getInt`, `getLong`, `getDouble`, `getBoolean`, `getStrings`, `getSection`, `getSections`, `requireString`).
- **`Settings` returns raw `.conf` text.** Always call `ctx.parse(...)` (or `ctx.component(...)`) at runtime on any string that may hold placeholders or `{name}` values.
- Call `api.unregisterAll(plugin)` to remove all registrations for `plugin`, or `api.reloadMenus()` to reload menus after writing files to disk.

## Registering Plugin Menu Folders

Keep default menus in your plugin's own data folder instead of writing into `plugins/XaliMenu/menus/`. Write files only when missing (never overwrite admin edits on startup), register the folder in `onEnable`, and look up the active ID with `menuId`:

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

Use `registerMenuFolder(owner, customNamespace, folder)` or `registerMenuFile(...)` to choose a custom namespace. If two sources claim the same namespace, XaliMenu falls back to folder paths and `menuId(owner, name)` returns the active ID.

## Custom Actions (`Action`)

Actions run on the viewer's Folia region thread. Use `ctx.runLater(...)` for delayed work, `ctx.console(...)` for global commands, and `ctx.abort()` if your action failed to take something later actions depend on.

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

## Custom Conditions (`Condition`)

Conditions run on the viewer's region thread on every refresh and click. Keep them fast and side-effect-free.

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

## Custom Catalogs (`Catalog`)

A `Catalog` returns a list of `Map<String, String>` rows for paged menus. Pass example placeholder and setting maps so the web editor can offer `{value}` suggestions, live previews, and labeled setting fields.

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

## Custom Activators (`ActivatorSource`)

`registerActivator` returns an `ActivatorSource`. Call `fire(player, values)` from any thread; it runs filters immediately and dispatches gates and menu opening onto the player's region thread.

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

## Custom Item Properties (`ItemProperty`) and Item Sources (`ItemSource`)

An `ItemProperty` modifies an `ItemStack` after built-in properties apply. Implement `ValidatedItemProperty` to report non-fatal warnings in `/xmenu validate`.

**Kotlin:**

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

**Java:**

```java
// Menu usage: "myplugin:tag" { key = "quest", value = "intro" }
XaliMenuApi.get().registerItemProperty(
    plugin,
    "myplugin:tag",
    Map.of("key", "quest", "value", "intro"),
    settings -> {
        String key = settings.requireString("key");
        String value = settings.requireString("value");
        return (item, ctx) -> applyTag(item, ctx.parse(key), ctx.parse(value));
    }
);
```

An `ItemSource` resolves `<prefix>:<id>` in `material` (may be called from any thread):

**Kotlin:**

```kotlin
XaliMenuApi.get().registerItemSource(plugin, object : ItemSource {
    override val prefix = "myitems"
    override fun item(id: String): ItemStack? = MyItems.create(id)
})
```

**Java:**

```java
XaliMenuApi.get().registerItemSource(plugin, new ItemSource() {
    @Override
    public String getPrefix() {
        return "myitems";
    }

    @Override
    public ItemStack item(String id) {
        return MyItems.create(id);
    }
});
```

## Custom Tab Completers (`Completer`)

Used inside a menu's `complete` block as `@myplugin:kits`:

**Kotlin:**

```kotlin
XaliMenuApi.get().registerCompleter(plugin, "myplugin:kits") { sender ->
    MyPlugin.visibleKits(sender)
}
```

**Java:**

```java
XaliMenuApi.get().registerCompleter(plugin, "myplugin:kits", sender ->
    MyPlugin.visibleKits(sender)
);
```

## Variables API (`Variables`)

Read and update global or per-player variables through `XaliMenuApi.get().variables`:

**Kotlin:**

```kotlin
val vars = XaliMenuApi.get().variables
val scope = Scope.Player(player.uniqueId) // or Scope.Global

if (vars.isAvailable("points")) {
    val current = vars[scope, "points"]?.number ?: BigDecimal.ZERO
    vars.set(scope, "points", current.add(BigDecimal.TEN).toPlainString())
    vars.change(scope, "points") { it.add(BigDecimal.ONE) }
}
```

**Java:**

```java
Variables vars = XaliMenuApi.get().getVariables();
Scope scope = new Scope.Player(player.getUniqueId()); // or Scope.Global.INSTANCE

if (vars.isAvailable("points")) {
    Variable existing = vars.get(scope, "points");
    BigDecimal current = existing != null && existing.getNumber() != null
        ? existing.getNumber()
        : BigDecimal.ZERO;
    vars.set(scope, "points", current.add(BigDecimal.TEN).toPlainString());
    vars.change(scope, "points", value -> value.add(BigDecimal.ONE));
}
```

Reads come from memory and are thread-safe; writes persist in the background. For `network` variables, `isAvailable(name)` returns `false` until the shared database connects.

## Plugin-Managed Extensions

Plugins can also package their integration as a `MenuExtension` and register it with `XaliMenuApi.get().registerExtension(this, MyExtension())` so it joins `/xmenu extensions`, `requiredPlugins` tracking, and `/xmenu extensions reload`. See [Extensions](Extensions#plugin-registered-extensions).
