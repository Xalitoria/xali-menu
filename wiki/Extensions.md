# Extensions

An **extension** integrates a third-party plugin with XaliMenu without modifying that plugin and without requiring a separate Bukkit plugin. Extensions can be shipped either as standalone jars dropped into `plugins/XaliMenu/extensions/` (similar to PlaceholderAPI expansions) or registered programmatically by a plugin via `XaliMenuApi.registerExtension`.

> [!WARNING]
> An extension jar executes with the same privileges as a server plugin. XaliMenu never downloads extension jars automatically—install only jars from sources you trust.

## How extension jars work

- Drop `<name>.jar` into `plugins/XaliMenu/extensions/`. It has **no `plugin.yml`** and is not loaded by Paper's plugin manager.
- XaliMenu loads extensions at startup (before Brigadier command registration, so shipped menu commands register cleanly) and whenever an admin runs `/xmenu extensions reload`. `/xmenu reload` does **not** reload extension jars.
- **Discovery**: XaliMenu scans every class in the jar extending `MenuExtension` (a class with a public no-arg constructor or a Kotlin `object`). One jar may contain multiple extensions. If your jar shades helper libraries, list only your extension class names in `META-INF/services/net.xalitoria.menu.MenuExtension` (one per line) so XaliMenu skips scanning shaded classes.
- **Classloading**: Classes resolve parent-first from XaliMenu (API, Kotlin runtime, Paper/Bukkit), then the extension jar, then enabled server plugins. Never shade `net.xalitoria.menu:api`, Paper/Folia, the target plugin, or the Kotlin stdlib into an extension jar.
- **Unloading grace period**: When an extension is unloaded or reloaded, its classloader stays open for 5 minutes so players with currently open menus can finish their clicks without errors.

## Third-party class isolation (critical)

XaliMenu instantiates your `MenuExtension` subclass **before** checking `requiredPlugins` so it can read `identifier`, `author`, `version`, and `requiredPlugins` even when the target plugin is not installed.

> [!IMPORTANT]
> **Never reference classes of a required third-party plugin in your `MenuExtension` subclass's fields, constructor, or method signatures.** Place all code that imports the target plugin in separate helper/bridge classes that are only loaded inside `register(context)` after XaliMenu confirms every plugin in `requiredPlugins` is enabled. Otherwise, XaliMenu marks the extension `failed: it uses ..., which is not there`.

## `MenuExtension` lifecycle

| Member | Required | Description |
|---|---|---|
| `identifier` | Yes | Lowercase prefix (`a-z`, `0-9`, `_`, `-`, `.`) for everything the extension registers (`<identifier>:<name>`) and its data folder (`plugins/XaliMenu/extensions/<identifier>`). Must be unique. |
| `author`, `version` | Yes | Displayed by `/xmenu extensions`. |
| `description` | No | Short summary displayed by `/xmenu extensions info <id>`. |
| `requiredPlugins` | No | Plugin names that must be enabled before `register` runs. The extension waits for them, retires automatically if one disables, and re-registers if it re-enables. |
| `canRegister()` | No | Extra readiness check (e.g. target plugin version or config flag) called after `requiredPlugins` are present. Returning `false` marks the extension `skipped` until `/xmenu extensions reload`. |
| `register(context)` | Yes | Registers actions, conditions, catalogs, activators, item sources, item properties, completers, menus, and Bukkit listeners via `context`. Runs on the global thread. If it throws, partial registrations roll back automatically. |
| `onMenusReload()` | No | Called after XaliMenu finishes reloading menus while the extension is registered. |
| `unregister()` | No | Stops custom resources you started yourself (tasks, sockets). Everything registered through `context` is cleaned up automatically. |

## `ExtensionContext` capabilities

Every registration method on `ExtensionContext` prefixes `<identifier>:` automatically (except `registerItemSource`, which keeps its own `ItemSource.prefix`):

- `api` — the running `XaliMenuApi` instance (for opening menus and reading/writing variables)
- `plugin` — `XaliMenu` for jar extensions, or the owning plugin for plugin-registered extensions
- `logger` — a logger tagged with the extension's identifier
- `dataFolder` — `plugins/XaliMenu/extensions/<identifier>` (jar) or the owning plugin's data folder (not created until needed)
- `registerAction`, `registerCondition`, `registerCatalog` (including editor values/settings overloads), `registerActivator`, `registerItemSource`, `registerItemProperty` (with settings overload), `registerCompleter`
- `registerMenuFolder`, `registerMenuFile`, `menuId(name)`
- `registerListener(listener)` — registers a Bukkit `Listener` and automatically unregisters it when the extension retires

## Kotlin example

```kotlin
import net.xalitoria.menu.Action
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
        // TownyBridge is a separate class so Towny types are never loaded when Towny is absent.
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
            net.xalitoria.menu.ActivatorFilter { values -> wanted == null || values["town"] == wanted }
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

Extensions can ship default `.conf` menus inside their jar resources, extract missing files into `context.dataFolder.resolve("menus")` on first load without overwriting admin edits, and register the folder:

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

Use `context.menuId("towns")` at runtime to resolve the active menu ID even if another source claimed the same namespace.

## Gradle setup for an extension jar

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
    compileOnly("net.xalitoria.menu:api:0.14.0")
    compileOnly("com.palmergames.bukkit.towny:towny:0.100.4.0") // target plugin
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        // Share XaliMenu's Kotlin runtime instead of bundling kotlin-stdlib.
        freeCompilerArgs.add("-Xno-param-assertions")
    }
}
```

Build a plain jar (`./gradlew jar`) with no shaded dependencies and drop it into `plugins/XaliMenu/extensions/`.

## Plugin-registered extensions

A regular Paper/Folia plugin can also hook a `MenuExtension` into XaliMenu's managed extension lifecycle:

```kotlin
val api = XaliMenuApi.get()
api.registerExtension(this, MyPluginExtension(this))
```

Plugin-registered extensions appear in `/xmenu extensions`, respect `requiredPlugins` waiting and retiring, support `/xmenu extensions reload`, re-register idempotently on internal plugin reload, and automatically clean up on `PluginDisableEvent`. Their `context.plugin` and `context.dataFolder` point to the registering plugin. Manage them at runtime with `api.unregisterExtension(this, "myid")`, `api.unregisterAll(this)`, and `api.reloadMenus()`.

## Testing and official extensions

- **Unit test class isolation**: Write a test that instantiates your `MenuExtension` subclass with a classloader that hides the target plugin's package to verify `NoClassDefFoundError` cannot occur when the target plugin is absent.
- **In-game inspection**: Run `/xmenu extensions` and `/xmenu extensions info <id>` to verify state, required plugins, and registered types; use `/xmenu extensions reload` after swapping a jar.
- **Official examples**: See [`xali-menu-ext`](https://github.com/Xalitoria/xali-menu-ext) for production Kotlin/Java extensions (including `essentials` and `kits` for EssentialsX with shipped warps, homes, kits, preview, and kit editor menus).
