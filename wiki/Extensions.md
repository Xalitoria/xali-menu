# XaliMenu Extensions

Extension jars in `plugins/XaliMenu/extensions/` integrate third-party plugins with XaliMenu without requiring a separate Bukkit plugin. Compile against `menu/api` and the target plugin as `compileOnly`, without shading either or the Kotlin runtime.

Keep classes of required third-party plugins out of the `MenuExtension` subclass's fields, constructor, and method signatures so class loading succeeds even when the target plugin is absent.

## Kotlin example

```kotlin
import net.xalitoria.menu.Action
import net.xalitoria.menu.Condition
import net.xalitoria.menu.ExtensionContext
import net.xalitoria.menu.MenuExtension

object TownyExtension : MenuExtension() {
    override val identifier = "towny"
    override val author = "me"
    override val version = "1.0.0"
    override val requiredPlugins = listOf("Towny")

    override fun register(context: ExtensionContext) {
        context.registerCondition("resident") { s ->
            Condition { ctx -> TownyBridge.inTown(ctx.player, s.string("town")?.let(ctx::parse)) }
        }
        context.registerAction("spawn") { s ->
            val town = s.requireString("town")
            Action { ctx -> TownyBridge.spawn(ctx.player, ctx.parse(town)) }
        }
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
    @Override public String getAuthor() { return "me"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public List<String> getRequiredPlugins() { return List.of("Towny"); }

    @Override
    public void register(ExtensionContext context) {
        context.registerCondition("resident", settings ->
            ctx -> TownyBridge.inTown(ctx.getPlayer(), settings.getString("town")));
    }
}
```
