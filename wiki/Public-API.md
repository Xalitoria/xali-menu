# Public API

`net.xalitoria.menu:api` lets Paper and Folia plugins open menus, ship their own menu folders, read and write variables, and register custom actions, conditions, catalogs, activators, item sources, item properties, tab completers, and managed extensions.

> [!NOTE]
> `net.xalitoria.menu:api` is licensed under **MPL-2.0**, so open-source or private plugins can compile against it without changing their own license. It is already included inside `xali-menu-<version>-paper.jar`.

## Dependency Setup

Add `net.xalitoria.menu:api:0.15.1` as `compileOnly` (Gradle) or `provided` (Maven). **Never pack (shade) `net.xalitoria.menu:api` inside your own plugin jar** — XaliMenu already provides it on the server, and shipping a second copy causes runtime class errors.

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

Every public method in `net.xalitoria.menu` uses **only plain Java, Bukkit, Adventure, and `net.xalitoria.menu` types**:

- No Kotlin-only types (such as Kotlin lambdas or Kotlin `Duration`) are exposed in public methods.
- Interfaces avoid Kotlin/Java default method bodies and use plain overloads and `Runnable`/`UnaryOperator` instead.
- Automated tests check these rules so Java plugins and Kotlin plugins using different Kotlin versions never crash with class-mismatch errors (`LinkageError`).

## Lifecycle and Naming

Register custom types and menu folders during `onEnable`. XaliMenu loads all menus after every plugin finishes enabling, and automatically cleans up everything your plugin registered when it disables.

- Custom type names use lowercase `plugin:name` format (`a-z`, `0-9`, `_`, `-`, `.`).
- `Settings` offers Kotlin-style getters (`string`, `int`, `long`, `double`, `boolean`, `strings`, `section`, `sections`, `requireString`) and JavaBean getters (`getString`, `getInt`, `getLong`, `getDouble`, `getBoolean`, `getStrings`, `getSection`, `getSections`, `requireString`).
- **`Settings` returns raw `.conf` text.** Always call `ctx.parse(...)` (or `ctx.component(...)`) when running your code on any string that might contain placeholders or `{name}` values.
- Call `api.unregisterAll(plugin)` to remove all registrations for `plugin`, or `api.reloadMenus()` to reload menus after writing files to disk.

## Registering Plugin Menu Folders

Keep default menus in your plugin's own data folder instead of writing into `plugins/XaliMenu/menus/`. Write files only when missing (never overwrite admin edits on startup).

First, register your menu folder during `onEnable()`. Then open menus later (for example inside a command or listener, after XaliMenu has finished loading menus) using `menuId(...)`:

**Kotlin:**

```kotlin
// 1. In onEnable(): register your plugin's menu folder
fun registerMenus(plugin: Plugin) {
    val api = XaliMenuApi.get()
    api.registerMenuFolder(plugin, plugin.dataFolder.resolve("menus"))
}

// 2. Later (for example inside a command): look up the active ID and open it
fun openHistory(plugin: Plugin, player: Player) {
    val api = XaliMenuApi.get()
    val id = api.menuId(plugin, "history") ?: return
    api.open(player, id, listOf("recent"))
}
```

**Java:**

```java
// 1. In onEnable(): register your plugin's menu folder
public void registerMenus(Plugin plugin) {
    XaliMenuApi api = XaliMenuApi.get();
    api.registerMenuFolder(plugin, new File(plugin.getDataFolder(), "menus"));
}

// 2. Later (for example inside a command): look up the active ID and open it
public void openHistory(Plugin plugin, Player player) {
    XaliMenuApi api = XaliMenuApi.get();
    String id = api.menuId(plugin, "history");
    if (id == null) return;
    api.open(player, id, List.of("recent"));
}
```

Use `registerMenuFolder(owner, customNamespace, folder)` or `registerMenuFile(...)` to choose a custom namespace. If two sources claim the same namespace, XaliMenu falls back to folder paths and `menuId(owner, name)` returns the active ID.

> [!NOTE]
> In the examples below, `MyPlugin.*` and `MyItems.*` represent helper methods inside **your own plugin** — replace them with your plugin's real methods.

## Custom Actions (`Action`)

Actions run on the viewer's Folia region thread. Use `ctx.runLater(...)` for delayed work, `ctx.console(...)` for global commands, and `ctx.abort()` if your action fails and should stop later actions in the list.

**Kotlin:**

```kotlin
class RewardAction(private val points: String) : Action {
    override fun run(ctx: MenuContext) {
        val amount = ctx.parse(points).toIntOrNull() ?: ctx.abort()
        MyPlugin.givePoints(ctx.player, amount) // Your plugin's helper method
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
            MyPlugin.givePoints(ctx.getPlayer(), amount); // Your plugin's helper method
        } catch (NumberFormatException e) {
            ctx.abort();
        }
    };
});
```

Menu usage (inside a menu's `items` block):

```hocon
items {
    claim {
        material = "emerald"
        slot = 13
        name = "&aClaim 5 Points"
        click.any.actions = [{ type = "myplugin:reward", points = "5" }]
    }
}
```

## Custom Conditions (`Condition`)

Conditions run on the viewer's region thread (`open` checks run on open, `view` checks run on open/refresh/click, and `click` `require` checks run on click). Keep conditions fast and **read-only** — never change items, save files, or send chat messages inside a condition.

**Kotlin:**

```kotlin
XaliMenuApi.get().registerCondition(plugin, "myplugin:has-rank") { settings ->
    val rank = settings.requireString("rank")
    Condition { ctx -> MyPlugin.hasRank(ctx.player, ctx.parse(rank)) } // Your plugin's check
}
```

**Java:**

```java
XaliMenuApi.get().registerCondition(plugin, "myplugin:has-rank", settings -> {
    String rank = settings.requireString("rank");
    return ctx -> MyPlugin.hasRank(ctx.getPlayer(), ctx.parse(rank)); // Your plugin's check
});
```

Menu usage (inside a menu's `items` block):

```hocon
items {
    vip-reward {
        material = "diamond"
        slot = 13
        name = "&bVIP Reward"
        view.require = [{ condition = { type = "myplugin:has-rank", rank = "vip" } }]
    }
}
```

## Custom Catalogs (`Catalog`)

A `Catalog` returns a list of `Map<String, String>` rows for paged menus. Pass example placeholder and setting maps so the web editor can offer `{value}` suggestions, live previews, and labeled setting fields.

In both examples below, `MyPlugin.homes(player, world)` is your own plugin's method returning a list of `Home` objects with `name` and `world` fields:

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
        MyPlugin.homes(ctx.player, world).map { home ->
            mapOf("name" to home.name, "world" to home.world)
        }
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
        return ctx -> {
            String world = filterWorld == null ? null : ctx.parse(filterWorld);
            return MyPlugin.homes(ctx.getPlayer(), world).stream()
                .map(home -> Map.of("name", home.getName(), "world", home.getWorld()))
                .toList();
        };
    }
);
```

## Custom Activators (`ActivatorSource`)

`registerActivator` returns an `ActivatorSource`. Call `fire(player, values)` from any thread — XaliMenu checks your filter immediately, then checks menu requirements and opens matching menus on the player's region thread.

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
// Menu usage inside an item: "myplugin:tag" { key = "quest", value = "intro" }
XaliMenuApi.get().registerItemProperty(
    plugin,
    "myplugin:tag",
    mapOf("key" to "quest", "value" to "intro"),
) { settings ->
    val key = settings.requireString("key")
    val value = settings.requireString("value")
    ItemProperty { item, ctx -> MyItems.applyTag(item, ctx.parse(key), ctx.parse(value)) }
}
```

**Java:**

```java
// Menu usage inside an item: "myplugin:tag" { key = "quest", value = "intro" }
XaliMenuApi.get().registerItemProperty(
    plugin,
    "myplugin:tag",
    Map.of("key", "quest", "value", "intro"),
    settings -> {
        String key = settings.requireString("key");
        String value = settings.requireString("value");
        return (item, ctx) -> MyItems.applyTag(item, ctx.parse(key), ctx.parse(value));
    }
);
```

An `ItemSource` resolves `<prefix>:<id>` in `material` (may be called from any thread):

**Kotlin:**

```kotlin
XaliMenuApi.get().registerItemSource(plugin, object : ItemSource {
    override val prefix = "myitems"
    override fun item(id: String): ItemStack? = MyItems.create(id) // Your plugin's item builder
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
        return MyItems.create(id); // Your plugin's item builder
    }
});
```

## Custom Tab Completers (`Completer`)

Used inside a menu's `complete` block as `@myplugin:kits`:

**Kotlin:**

```kotlin
XaliMenuApi.get().registerCompleter(plugin, "myplugin:kits") { sender ->
    MyPlugin.visibleKits(sender) // Your plugin's list of kit names
}
```

**Java:**

```java
XaliMenuApi.get().registerCompleter(plugin, "myplugin:kits", sender ->
    MyPlugin.visibleKits(sender) // Your plugin's list of kit names
);
```

## Variables API (`Variables`)

Read and update global or per-player variables through `XaliMenuApi.get().variables`.

- Use **`change(...)`** for safe numeric math (like adding points): it updates the number atomically without losing concurrent edits. Always check its `Boolean` return value (`false` if the store is not ready or the current value is not a number). Because `change` may retry your lambda if another thread updates the same variable, only compute the new number inside it — never send messages or give items inside the callback.
- Use **`set(...)`** for storing fixed text or replacing a value directly.

**Kotlin:**

```kotlin
val vars = XaliMenuApi.get().variables
val scope = Scope.Player(player.uniqueId) // or Scope.Global

// Safe numeric increment: adds 10 without losing concurrent updates
val added = vars.change(scope, "points") { current -> current.add(BigDecimal.TEN) }
if (added) {
    val updated = vars[scope, "points"]?.number ?: BigDecimal.ZERO
    player.sendMessage("Points: $updated")
}

// Setting a fixed text value directly
if (vars.isAvailable("rank_title")) {
    vars.set(scope, "rank_title", "Champion")
}
```

**Java:**

```java
Variables vars = XaliMenuApi.get().getVariables();
Scope scope = new Scope.Player(player.getUniqueId()); // or Scope.Global.INSTANCE

// Safe numeric increment: adds 10 without losing concurrent updates
boolean added = vars.change(scope, "points", current -> current.add(BigDecimal.TEN));
if (added) {
    Variable saved = vars.get(scope, "points");
    BigDecimal updated = saved != null && saved.getNumber() != null
        ? saved.getNumber()
        : BigDecimal.ZERO;
    player.sendMessage("Points: " + updated.toPlainString());
}

// Setting a fixed text value directly
if (vars.isAvailable("rank_title")) {
    vars.set(scope, "rank_title", "Champion");
}
```

Reads come from memory and are thread-safe; writes save in the background. For `network` variables, `isAvailable(name)` returns `false` until the shared database finishes connecting on startup.

## Plugin-Managed Extensions

Plugins can also package their integration as a `MenuExtension` and register it with `XaliMenuApi.get().registerExtension(this, MyExtension())` so it joins `/xmenu extensions`, `requiredPlugins` tracking, and `/xmenu extensions reload`. See [Extensions](Extensions#plugin-registered-extensions).
