# Extensions

An **extension** connects another plugin to XaliMenu without editing that plugin or writing a whole separate Paper plugin. You can drop standalone extension jars into `plugins/XaliMenu/extensions/` (just like PlaceholderAPI expansions) or register a `MenuExtension` straight from a plugin with `XaliMenuApi.get().registerExtension(...)`.

> [!WARNING]
> Extension jars run with the same server access as full plugins. XaliMenu never downloads extensions automatically — only install jars from sources you trust.

## How Extension Jars Work

- Place `<name>.jar` inside `plugins/XaliMenu/extensions/`. Extension jars have **no `plugin.yml` or `paper-plugin.yml`** and are loaded by XaliMenu instead of Paper's plugin manager.
- Extensions load on startup (before menu commands register, so shipped commands work right away) and on `/xmenu extensions reload`. Running `/xmenu reload` does **not** reload extension jars.
- **Discovery**: XaliMenu automatically finds every class extending `MenuExtension` that has either a public zero-argument constructor (`public MyExtension() {}`) or a Kotlin `object`. One jar can hold several extensions. If your jar bundles small helper libraries, add a standard Java service text file at `META-INF/services/net.xalitoria.menu.MenuExtension` listing one extension class name per line so XaliMenu skips scanning unrelated classes.
- **Class loading**: XaliMenu uses a **parent-first classloader** — meaning Java checks XaliMenu, Kotlin, and Paper classes first, then your extension jar, then enabled server plugins. Never pack (shade) `net.xalitoria.menu:api`, Paper/Folia, the target plugin, or `kotlin-stdlib` into your extension jar.
- **Safe reload grace period**: When an extension unloads or reloads, its old classloader stays open for 5 minutes so players with open menus can finish clicking without errors.

## Third-Party Class Isolation

XaliMenu creates an instance of your `MenuExtension` class **before** checking `requiredPlugins` so it can read `identifier`, `author`, `version`, and `requiredPlugins` even when the target plugin is missing.

> [!IMPORTANT]
> Never reference classes from a required third-party plugin in your `MenuExtension` class's fields, constructor, or method signatures. Keep every target-plugin import inside a separate helper or bridge class (like `TownyBridge`) loaded only inside `register(context)` after XaliMenu confirms every plugin in `requiredPlugins` is enabled. Otherwise XaliMenu marks the extension `failed: it uses ..., which is not there`.

## `MenuExtension` Lifecycle

| Member | Required | Description |
|---|---|---|
| `identifier` | Yes | Unique lowercase prefix (`a-z`, `0-9`, `_`, `-`, `.`) used for names (`<identifier>:<name>`) and data folder (`plugins/XaliMenu/extensions/<identifier>`). |
| `author`, `version` | Yes | Displayed in `/xmenu extensions`. |
| `description` | No | Displayed in `/xmenu extensions info <id>`. |
| `requiredPlugins` | No | Plugin names that must be enabled before `register` runs. Waits for them, stops running automatically if one disables, and starts again if it re-enables. |
| `canRegister()` | No | Extra readiness check (for example plugin version or config toggle) called after `requiredPlugins` are enabled. Returning `false` marks the extension `skipped` until `/xmenu extensions reload`. |
| `register(context)` | Yes | Registers actions, conditions, catalogs, activators, item sources, item properties, completers, menus, and Bukkit listeners via `context`. Runs on the global thread. Partial registrations roll back if an error is thrown. |
| `onMenusReload()` | No | Called after XaliMenu reloads menus while the extension is registered. |
| `unregister()` | No | Stops any extra resources you started (like tasks or sockets). Everything registered through `context` cleans up automatically. |

## `ExtensionContext` Capabilities

Every registration method on `ExtensionContext` prefixes `<identifier>:` automatically (except `registerItemSource`, which keeps `ItemSource.prefix`):

- `api` — active `XaliMenuApi` instance
- `plugin` — `XaliMenu` for jar extensions, or the owning plugin for plugin-registered extensions
- `logger` — logger tagged with the extension's identifier
- `dataFolder` — `plugins/XaliMenu/extensions/<identifier>` (jar) or the owning plugin's data folder
- `registerAction`, `registerCondition`, `registerCatalog` (with editor value/setting overloads), `registerActivator`, `registerItemSource`, `registerItemProperty` (with setting overload), `registerCompleter`
- `registerMenuFolder`, `registerMenuFile`, `menuId(name)`
- `registerListener(listener)` — registers a Bukkit `Listener` and unregisters it automatically when the extension stops

## Writing an Extension

Keep all Towny imports inside a separate file (`TownyBridge.kt` or `TownyBridge.java`) so `TownyExtension` loads cleanly even when Towny is not installed:

### Kotlin

**File:** `src/main/kotlin/com/example/towny/TownyExtension.kt`
```kotlin
package com.example.towny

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
        // Put TownyBridge in its own file (TownyBridge.kt) so Towny classes load only when Towny is enabled.
        // Example helpers in TownyBridge:
        //   fun inTown(player: Player, town: String?): Boolean
        //   fun spawn(player: Player, town: String)
        //   fun listener(entered: ActivatorSource): Listener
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

### Java

**File:** `src/main/java/com/example/towny/TownyExtension.java`
```java
package com.example.towny;

import java.util.List;
import net.xalitoria.menu.ActivatorSource;
import net.xalitoria.menu.ExtensionContext;
import net.xalitoria.menu.MenuExtension;

public final class TownyExtension extends MenuExtension {
    @Override public String getIdentifier() { return "towny"; }
    @Override public String getAuthor() { return "YourName"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public String getDescription() { return "Towny conditions, actions, and activators"; }
    @Override public List<String> getRequiredPlugins() { return List.of("Towny"); }

    @Override
    public void register(ExtensionContext context) {
        // Put TownyBridge in its own file (TownyBridge.java) so Towny classes load only when Towny is enabled.
        // Example static helpers in TownyBridge:
        //   static boolean inTown(Player player, String town)
        //   static void spawn(Player player, String town)
        //   static Listener listener(ActivatorSource entered)
        context.registerCondition("resident", settings -> {
            String town = settings.getString("town");
            return ctx -> TownyBridge.inTown(ctx.getPlayer(), town == null ? null : ctx.parse(town));
        });
        context.registerAction("spawn", settings -> {
            String town = settings.requireString("town");
            return ctx -> TownyBridge.spawn(ctx.getPlayer(), ctx.parse(town));
        });
        ActivatorSource entered = context.registerActivator("enter", settings -> {
            String wanted = settings.getString("town");
            return values -> wanted == null || wanted.equals(values.get("town"));
        });
        context.registerListener(TownyBridge.listener(entered));
    }
}
```

## Bundling Default Menus

Put your default `.conf` files in `src/main/resources/menus/` (for example `towns.conf` and `residents.conf`). Inside `register(context)`, copy each file into `context.dataFolder/menus` only when it does not already exist, then register the folder:

**Kotlin:**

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
    context.registerMenuFolder(menusDir) // Registers towny:towns and towny:residents
}
```

**Java:**

```java
// Add these imports at the top of TownyExtension.java:
// import java.io.File;
// import java.io.IOException;
// import java.io.InputStream;
// import java.nio.file.Files;
// import java.util.List;

@Override
public void register(ExtensionContext context) {
    File menusDir = new File(context.getDataFolder(), "menus");
    menusDir.mkdirs();
    for (String file : List.of("towns.conf", "residents.conf")) {
        File target = new File(menusDir, file);
        if (!target.exists()) {
            try (InputStream in = getClass().getResourceAsStream("/menus/" + file)) {
                if (in != null) {
                    Files.copy(in, target.toPath());
                }
            } catch (IOException e) {
                context.getLogger().warning("Could not write " + file + ": " + e.getMessage());
            }
        }
    }
    context.registerMenuFolder(menusDir); // Registers towny:towns and towny:residents
}
```

Use `context.menuId("towns")` at runtime to get the active ID even if another source claims the same namespace.

## Build Setup for an Extension Jar

Declare Paper, `net.xalitoria.menu:api`, and your target plugin as `compileOnly` (Maven `provided`). Running `./gradlew jar` (or `mvn package`) builds a **thin jar** — a small jar holding only your own classes and resources, without bundling `kotlin-stdlib` or API libraries.

### Gradle (Kotlin DSL)

**File:** `build.gradle.kts`
```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.xali.host/releases")
    maven("https://repo.glaremasters.me/repository/towny/") // Target plugin's Maven repo (Towny)
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")
    compileOnly("net.xalitoria.menu:api:0.15.1")
    compileOnly("com.palmergames.bukkit.towny:towny:0.100.4.0")
}

kotlin {
    jvmToolchain(25)
}
```

### Gradle (Groovy DSL)

**File:** `build.gradle`
```groovy
plugins {
    id 'java'
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

repositories {
    mavenCentral()
    maven { url = uri("https://repo.papermc.io/repository/maven-public/") }
    maven { url = uri("https://maven.xali.host/releases") }
    maven { url = uri("https://repo.glaremasters.me/repository/towny/") } // Target plugin's Maven repo (Towny)
}

dependencies {
    compileOnly "io.papermc.paper:paper-api:26.3.build.277-stable"
    compileOnly "net.xalitoria.menu:api:0.15.1"
    compileOnly "com.palmergames.bukkit.towny:towny:0.100.4.0"
}
```

### Maven

**File:** `pom.xml`
```xml
<repositories>
    <repository>
        <id>papermc</id>
        <url>https://repo.papermc.io/repository/maven-public/</url>
    </repository>
    <repository>
        <id>xalitoria</id>
        <url>https://maven.xali.host/releases</url>
    </repository>
    <!-- Target plugin's Maven repo (Towny) -->
    <repository>
        <id>glaremasters-towny</id>
        <url>https://repo.glaremasters.me/repository/towny/</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>io.papermc.paper</groupId>
        <artifactId>paper-api</artifactId>
        <version>26.3.build.277-stable</version>
        <scope>provided</scope>
    </dependency>
    <dependency>
        <groupId>net.xalitoria.menu</groupId>
        <artifactId>api</artifactId>
        <version>0.15.1</version>
        <scope>provided</scope>
    </dependency>
    <dependency>
        <groupId>com.palmergames.bukkit.towny</groupId>
        <artifactId>towny</artifactId>
        <version>0.100.4.0</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

### Building the Thin Jar

Build your jar with Gradle (it lands in `build/libs/<your-extension>.jar`, or `target/<your-extension>.jar` for Maven) and copy it into your server's `plugins/XaliMenu/extensions/` folder:

```bash
./gradlew jar
```

Then run `/xmenu extensions reload` (or start the server).

## Plugin-Registered Extensions

A Paper or Folia plugin can also register a `MenuExtension` directly:

**Kotlin:**

```kotlin
val api = XaliMenuApi.get()
api.registerExtension(this, MyPluginExtension(this))
```

**Java:**

```java
XaliMenuApi api = XaliMenuApi.get();
api.registerExtension(this, new MyPluginExtension(this));
```

Plugin-registered extensions show up in `/xmenu extensions`, wait for `requiredPlugins`, support `/xmenu extensions reload`, re-register cleanly on plugin reloads, and clean up automatically when your plugin disables. `context.plugin` and `context.dataFolder` point to your plugin. You can also manage them with `api.unregisterExtension(this, "myid")`, `api.unregisterAll(this)`, and `api.reloadMenus()`.

## Testing and Official Extensions

- **Missing-plugin check**: Drop your extension jar into `plugins/XaliMenu/extensions/` on a test server **without** the target plugin (for example without Towny), run `/xmenu extensions`, and make sure it shows `waiting for Towny` — not `failed: it uses ..., which is not there`.
- **In-game checks**: Run `/xmenu extensions`, `/xmenu extensions info <id>`, and `/xmenu extensions reload` after updating a jar.
- **Official extensions**: See [XaliMenu Extensions](https://wiki.xalitoria.com/xali-menu-ext/) for real-world examples (including `essentials` and `kits` for EssentialsX with shipped warps, homes, kits, preview, and kit editor menus).
