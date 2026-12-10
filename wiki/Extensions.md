# Extensions

An **extension** connects a third-party plugin to XaliMenu without modifying that plugin or creating a separate Bukkit plugin. Extensions can be installed as standalone jars in `plugins/XaliMenu/extensions/` (similar to PlaceholderAPI expansions) or registered programmatically via `XaliMenuApi.registerExtension`.

> [!WARNING]
> Extension jars run with the same privileges as server plugins. XaliMenu never downloads extensions automatically; install only jars from trusted sources.

## How extension jars work

- Place `<name>.jar` in `plugins/XaliMenu/extensions/`. Extension jars have **no `plugin.yml`** and are not loaded by Paper's plugin manager.
- Extensions load at startup (before Brigadier command registration, so shipped menu commands register normally) and on `/xmenu extensions reload`. `/xmenu reload` does **not** reload extension jars.
- **Discovery**: XaliMenu scans classes extending `MenuExtension` (requiring a public no-arg constructor or a Kotlin `object`). One jar may contain multiple extensions. If a jar shades helper libraries, list only extension class names in `META-INF/services/net.xalitoria.menu.MenuExtension` (one per line) to skip scanning shaded classes.
- **Classloading**: Classes resolve parent-first from XaliMenu (API, Kotlin runtime, Paper/Bukkit), then the extension jar, then enabled server plugins. Never shade `net.xalitoria.menu:api`, Paper/Folia, the target plugin, or `kotlin-stdlib`.
- **Unloading grace period**: On unload or reload, the old classloader remains open for 5 minutes so players with open menus can finish clicking without errors.

## Third-party class isolation

XaliMenu instantiates your `MenuExtension` subclass **before** checking `requiredPlugins` so it can read `identifier`, `author`, `version`, and `requiredPlugins` even when the target plugin is absent.

> [!IMPORTANT]
> Never reference classes from a required third-party plugin in your `MenuExtension` subclass's fields, constructor, or method signatures. Keep all imports of the target plugin inside separate helper/bridge classes loaded only inside `register(context)` after XaliMenu verifies every plugin in `requiredPlugins` is enabled. Otherwise XaliMenu marks the extension `failed: it uses ..., which is not there`.

## `MenuExtension` lifecycle

| Member | Required | Description |
|---|---|---|
| `identifier` | Yes | Unique lowercase prefix (`a-z`, `0-9`, `_`, `-`, `.`) for registered names (`<identifier>:<name>`) and data folder (`plugins/XaliMenu/extensions/<identifier>`). |
| `author`, `version` | Yes | Shown in `/xmenu extensions`. |
| `description` | No | Shown in `/xmenu extensions info <id>`. |
| `requiredPlugins` | No | Plugin names that must be enabled before `register` runs. Waits for them, retires automatically if one disables, and re-registers if it re-enables. |
| `canRegister()` | No | Additional readiness check (e.g. target plugin version or config flag) called after `requiredPlugins` are present. Returning `false` marks the extension `skipped` until `/xmenu extensions reload`. |
| `register(context)` | Yes | Registers actions, conditions, catalogs, activators, item sources, item properties, completers, menus, and Bukkit listeners via `context`. Runs on the global thread. Partial registrations roll back on exception. |
| `onMenusReload()` | No | Called after XaliMenu reloads menus while the extension is registered. |
| `unregister()` | No | Stops custom resources started by the extension (tasks, sockets). Everything registered via `context` is cleaned up automatically. |

## `ExtensionContext` capabilities

Every registration method on `ExtensionContext` automatically prepends `<identifier>:` (except `registerItemSource`, which keeps `ItemSource.prefix`):

- `api` — running `XaliMenuApi` instance
- `plugin` — `XaliMenu` for jar extensions, or the owning plugin for plugin-registered extensions
- `logger` — logger tagged with the extension's identifier
- `dataFolder` — `plugins/XaliMenu/extensions/<identifier>` (jar) or the owning plugin's data folder
- `registerAction`, `registerCondition`, `registerCatalog` (with editor values/settings overloads), `registerActivator`, `registerItemSource`, `registerItemProperty` (with settings overload), `registerCompleter`
- `registerMenuFolder`, `registerMenuFile`, `menuId(name)`
- `registerListener(listener)` — registers a Bukkit `Listener` and unregisters it automatically when the extension retires

## Kotlin example

```kotlin
import net.xalitoria.menu.Action
import net.xalitoria.menu.ActivatorFilter
import net.xalitoria.menu.Condition
import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.MenuExtension

object TownyExtension : MenuExtension() {
    override val identifier = "towny"
    override val author = "YourName"
    override val version = "1.0.0"
    override val description = "Towny conditions, actions, and activators"
    override val requiredPlugins = listOf("Towny")

    override fun register(context: ExtensionContext) {
        // TownyBridge is a separate class so Towny types load only when Towny is enabled.
        context.registerCondition("resident") { s ->
            val town = s.string("town")
            Condition { ctx -> TownyBridge.inTown(ctx.player, town?.let(ctx::parse)) }
        }
        context.registerAction("spawn") { s ->
            val town = s.requireString("town")
            Action { ctx -> TownyBridge.spawn(ctx.player, ctx.parse(town)) }
        }
        val entered = context.registerActivator("enter") { s ->
            val wanted = s.string("town")
            ActivatorFilter { values -> wanted == null || values["town"] == wanted }
        }
        context.registerListener(TownyBridge.listener(entered))
    }
}
```

## Java example

```java
import java.util.List;
import net.xalitoria.menu.ExtensionContext;
import net.xalitoria.menu.MenuExtension;

public final class TownyExtension extends MenuExtension {
    @Override public String getIdentifier() { return "towny"; }
    @Override public String getAuthor() { return "YourName"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public List<String> getRequiredPlugins() { return List.of("Towny"); }

    @Override
    public void register(ExtensionContext context) {
        context.registerCondition("resident", settings -> {
            String town = settings.getString("town");
            return ctx -> TownyBridge.inTown(ctx.getPlayer(), town == null ? null : ctx.parse(town));
        });
        context.registerAction("spawn", settings -> {
            String town = settings.requireString("town");
            return ctx -> TownyBridge.spawn(ctx.getPlayer(), ctx.parse(town));
        });
    }
}
```

## Bundling default menus

Extract bundled `.conf` files from jar resources into `context.dataFolder.resolve("menus")` only when missing, then register the folder:

```kotlin
override fun register(context: ExtensionContext) {
    val menusDir = context.dataFolder.resolve("menus").apply { mkdirs() }
    for (file in listOf("towns.conf", "residents.conf")) {
        val target = menusDir.resolve(file)
        if (!target.exists()) {
            javaClass.getResourceAsStream("/menus/$file")?.use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
        }
    }
    context.registerMenuFolder(menusDir) // registers towny:towns and towny:residents
}
```

Use `context.menuId("towns")` at runtime to resolve the active ID even if another source claims the same namespace.

## Gradle setup for an extension jar

**File:** `build.gradle.kts`
```kotlin
plugins {
    kotlin("jvm") version "2.4.21"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    compileOnly("net.xalitoria.menu:api:0.15.0")
    compileOnly("com.palmergames.bukkit.towny:towny:0.100.4.0")
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        // Use XaliMenu's Kotlin runtime instead of bundling kotlin-stdlib.
        freeCompilerArgs.add("-Xno-param-assertions")
    }
}
```

Build a plain thin jar and copy it into `plugins/XaliMenu/extensions/`:

```console
user $ ./gradlew jar
```

## Plugin-registered extensions

A Paper/Folia plugin can register a `MenuExtension` directly:

```kotlin
val api = XaliMenuApi.get()
api.registerExtension(this, MyPluginExtension(this))
```

Plugin-registered extensions appear in `/xmenu extensions`, respect `requiredPlugins`, support `/xmenu extensions reload`, re-register cleanly on plugin reload, and clean up automatically on `PluginDisableEvent`. `context.plugin` and `context.dataFolder` point to the registering plugin. Manage them with `api.unregisterExtension(this, "myid")`, `api.unregisterAll(this)`, and `api.reloadMenus()`.

## Testing and official extensions

- **Class isolation test**: Instantiate your `MenuExtension` subclass under a classloader that hides the target plugin's package to verify `NoClassDefFoundError` cannot occur when that plugin is absent.
- **In-game checks**: Run `/xmenu extensions`, `/xmenu extensions info <id>`, and `/xmenu extensions reload` after replacing a jar.
- **Reference repository**: See [`xali-menu-ext`](https://github.com/Xalitoria/xali-menu-ext) for production extensions (including `essentials` and `kits` for EssentialsX with shipped warps, homes, kits, preview, and kit editor menus).
