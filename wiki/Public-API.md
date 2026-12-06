# XaliMenu Public API

`menu/api` (`net.xalitoria.menu:api`) exposes only JDK, Bukkit, and Adventure types with no Kotlin types or default interface bodies. Always resolve `XaliMenuApi` after verifying `XaliMenu` is enabled.

## Opening a menu & registering a plugin menu folder

```kotlin
val api = XaliMenuApi.get()
val namespace = api.registerMenuFolder(plugin, plugin.dataFolder.resolve("menus"))
val id = api.menuId(plugin, "main") ?: "$namespace:main"
api.open(player, id)
```

## Custom actions (`Action`)

```kotlin
class Reward(private val points: Int) : Action {
    override fun run(ctx: MenuContext) {
        MyPlugin.give(ctx.player, points)
    }
}

XaliMenuApi.get().registerAction(plugin, "myplugin:reward") { settings ->
    Reward(settings.int("points", 1))
}
```

## Custom catalogs (`Catalog`)

```kotlin
class Homes : Catalog {
    override fun elements(ctx: MenuContext): List<Map<String, String>> =
        MyPlugin.homes(ctx.player).map { mapOf("name" to it.name, "world" to it.world) }
}

XaliMenuApi.get().registerCatalog(
    plugin,
    "myplugin:homes",
    mapOf("name" to "home1", "world" to "world"),
    mapOf("world" to "world_nether"),
) { Homes() }
```

## Custom activators (`ActivatorSource`)

```kotlin
val emotes = XaliMenuApi.get().registerActivator(plugin, "myplugin:emote") { settings ->
    val wanted = settings.requireString("name")
    ActivatorFilter { values -> values["emote"] == wanted }
}

if (emotes.fire(player, mapOf("emote" to "wave"))) {
    event.isCancelled = true
}
```

## Custom item properties (`ItemProperty`)

Menu file usage:

```hocon
items.tools {
    material = chest
    slot = 0
    "essentials:kit-preview" { kit = "tools" }
}
```

Registration:

```kotlin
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
