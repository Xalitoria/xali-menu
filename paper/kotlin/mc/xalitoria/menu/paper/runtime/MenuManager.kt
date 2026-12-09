package mc.xalitoria.menu.paper.runtime

import com.typesafe.config.ConfigFactory
import com.xalitoria.util.message.*
import com.xalitoria.util.message.verbatim
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import kotlinx.coroutines.launch
import mc.xalitoria.menu.paper.XaliMenu
import mc.xalitoria.menu.paper.XaliMenu.Companion.debug
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.action.Flow
import mc.xalitoria.menu.paper.action.Social
import mc.xalitoria.menu.paper.bedrock.BedrockPlanner
import mc.xalitoria.menu.paper.bedrock.Presentation
import mc.xalitoria.menu.paper.format.MenuFormat
import mc.xalitoria.menu.paper.util.batched
import net.xalitoria.menu.Action
import net.xalitoria.menu.ActivatorFilter
import net.xalitoria.menu.Settings
import net.xalitoria.menu.model.Activator
import net.xalitoria.menu.model.BedrockField
import net.xalitoria.menu.model.BedrockMenu
import net.xalitoria.menu.model.DialogBodyElement
import net.xalitoria.menu.model.DialogButton
import net.xalitoria.menu.model.DialogInputField
import net.xalitoria.menu.model.DialogMenu
import net.xalitoria.menu.model.Gate
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** A menu that has been read from its file, with its items sorted into the slots they claim. */
class LoadedMenu(val name: String, val menu: Menu, val usesVariables: Boolean = false, val warnings: List<String> = []) {
    /** Per slot, the items claiming it with the lowest priority number first, equal ones by name (a file has no order). */
    val bySlot: Map<Int, List<Pair<String, Item>>> = slotted(menu.placed())

    /** The same for the items drawn in the player's own inventory, by the slot of that inventory. */
    val inventoryBySlot: Map<Int, List<Pair<String, Item>>> = slottedInventory(menu).filterKeys { it in Menu.INVENTORY_SLOTS }

    /** Precomputed slot list for paged menus so `layout()` never rebuilds it on every draw/page-turn. */
    val pagedSlots: List<Int> = menu.pages?.listed().orEmpty()

    /** Precomputed slot->template map for paged menus. */
    val pagedTemplates: Map<Int, Item> = menu.pages?.templates().orEmpty()

    /** Precomputed slotted maps for each animation frame so `play()` never re-sorts items every frame. */
    val animationFrames: List<Map<Int, List<Pair<String, Item>>>> = menu.animation?.frames?.map { slotted(it.items) }.orEmpty()

    /** Items whose rendered stack may depend on page values (`{page}`, `{total}`, PAPI placeholders, or custom item properties). */
    val pageDependentItems: Set<Item> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Item, Boolean>()).apply {
        menu.pages?.let { pages ->
            fun record(item: Item) {
                if (itemDependsOnPage(item)) add(item)
            }
            for (list in bySlot.values) for (pair in list) record(pair.second)
            for (list in inventoryBySlot.values) for (pair in list) record(pair.second)
            for (frame in animationFrames) for (list in frame.values) for (pair in list) record(pair.second)
            pages.item?.let(::record)
            pages.empty?.let(::record)
            for (template in pagedTemplates.values) record(template)
        }
    }

    companion object {
        private fun textDependsOnPage(text: String): Boolean {
            if ('%' in text) return true
            var i = text.indexOf('{')
            while (i >= 0) {
                if (text.regionMatches(i, "{page", 0, 5, ignoreCase = true) ||
                    text.regionMatches(i, "{total}", 0, 7, ignoreCase = true)
                ) return true
                i = text.indexOf('{', i + 1)
            }
            return false
        }

        internal fun itemDependsOnPage(item: Item): Boolean {
            if (item.properties.isNotEmpty()) return true
            if (textDependsOnPage(item.material)) return true
            if (item.name?.let(::textDependsOnPage) == true) return true
            if (item.itemName?.let(::textDependsOnPage) == true) return true
            if (item.skull?.let(::textDependsOnPage) == true) return true
            if (item.lore.any(::textDependsOnPage)) return true
            val book = item.book
            if (book != null && (textDependsOnPage(book.title) || textDependsOnPage(book.author) || book.pages.any(::textDependsOnPage))) return true
            if (item.amount.fixed == null && textDependsOnPage(item.amount.text)) return true
            if (item.unbreakable.fixed == null && textDependsOnPage(item.unbreakable.text)) return true
            if (item.hideTooltip.fixed == null && textDependsOnPage(item.hideTooltip.text)) return true
            if (item.damage?.let { it.fixed == null && textDependsOnPage(it.text) } == true) return true
            if (item.glow?.let { it.fixed == null && textDependsOnPage(it.text) } == true) return true
            if (item.maxStackSize?.let { it.fixed == null && textDependsOnPage(it.text) } == true) return true
            if (item.model?.let { it.fixed == null && textDependsOnPage(it.text) } == true) return true
            return false
        }
    }
}

/** [items] sorted into the slots they claim: per slot, lowest priority number first, equal ones by name (a file has no order). */
fun slotted(items: Map<String, Item>): Map<Int, List<Pair<String, Item>>> = items.entries
    .flatMap { entry -> entry.value.claimed().map { it to (entry.key to entry.value) } }
    .groupBy({ it.first }, { it.second })
    .mapValues { entry -> entry.value.sortedWith(compareBy({ it.second.priority }, { it.first })) }

/** The items [menu] draws in the player's own inventory, sorted into the slots of that inventory by their `inventory-slots`, like [slotted] does for the menu's. */
fun slottedInventory(menu: Menu): Map<Int, List<Pair<String, Item>>> = menu.items.entries
    .flatMap { entry -> entry.value.inventorySlots.distinct().map { it to (entry.key to entry.value) } }
    .groupBy({ it.first }, { it.second })
    .mapValues { entry -> entry.value.sortedWith(compareBy({ it.second.priority }, { it.first })) }

/** Whether the file of a menu names a variable placeholder (`%xmenu_var_coins%`), so that the menu has something to show when one changes. */
internal fun showsVariables(file: java.nio.file.Path): Boolean = try {
    showsVariables(java.nio.file.Files.readString(file))
} catch (e: java.io.IOException) {
    false
}

/** Whether raw menu [text] references an `%xmenu_var*_%` placeholder. */
internal fun showsVariables(text: String): Boolean = VARIABLE_PLACEHOLDER.containsMatchIn(text)

private val VARIABLE_WINDOW = 100.milliseconds

private val VARIABLE_PLACEHOLDER = Regex("%xmenu_var(p|t|pt)?_", RegexOption.IGNORE_CASE)

/** The menus of `menus/`, and the players who have one open. */
class MenuManager(private val plugin: XaliMenu) {
    /** What is known of a menu file before it is fully read: the commands that open it. */
    private class Labels(val commands: List<String>, val register: Boolean)

    @Volatile
    private var loaded: Map<String, LoadedMenu> = emptyMap()

    @Volatile
    private var labelsOf: Map<String, Labels> = emptyMap()

    @Volatile
    private var labelsMap: Map<String, String> = emptyMap()

    @Volatile
    private var registeredMap: Map<String, String> = emptyMap()

    @Volatile
    private var interceptedMap: Map<String, String> = emptyMap()

    private val reloadLock = Any()

    /** Why the menu files that could not be read were left out, by menu name, as of the last load. */
    @Volatile
    var failures: Map<String, String> = emptyMap()
        private set

    /** Whether [load] has run since the plugin enabled. */
    @Volatile
    var isLoaded = false
        private set
    private val views = ConcurrentHashMap<UUID, MenuView>()

    /** Per-player click timestamp (ns), shared across inventory menus and Bedrock forms so switching views cannot bypass `click-cooldown`. */
    private val lastClick = ConcurrentHashMap<UUID, Long>()

    /** Per-player monotonic menu-transition counter, so a deferred Bedrock form or action picker cannot open after a newer menu, close, or transfer. */
    private val openTokens = ConcurrentHashMap<UUID, AtomicLong>()

    /** Checks and updates the per-player `click-cooldown` across both inventory clicks and Bedrock form submissions. */
    fun allowClick(player: Player): Boolean {
        val now = System.nanoTime()
        val cooldownNs = plugin.config.data.clickCooldown * 1_000_000
        val prev = lastClick[player.uniqueId]
        if (prev != null && cooldownNs > 0 && now - prev < cooldownNs) return false
        lastClick[player.uniqueId] = now
        return true
    }

    /** Advances [player]'s menu-transition token and returns the new value, invalidating any earlier deferred Bedrock opens. */
    fun nextOpenToken(player: Player): Long = openTokens.computeIfAbsent(player.uniqueId) { AtomicLong(0) }.incrementAndGet()

    /** Whether [token] is still the latest menu transition for [player]. */
    fun isCurrentToken(player: Player, token: Long): Boolean = openTokens[player.uniqueId]?.get() == token

    /** What the players can do to open the loaded menus: their `open-with`. */
    @Volatile
    var activators: ActivatorIndex = ActivatorIndex.EMPTY
        private set

    val names: List<String> get() = loaded.keys.sorted()

    val menus: Collection<LoadedMenu> get() = loaded.values

    /**
     * The menu that [name] names: its id (`shop:food`, or just `food` in the root of `menus/`), or a bare name that only one
     * namespace has. See [MenuNames.resolve].
     */
    fun menu(name: String): LoadedMenu? = MenuNames.resolve(loaded.keys, name)?.let { loaded[it] }

    /** Where the menus are read from: the menus folder, and what plugins registered. */
    val sources = MenuSources({ plugin.dataPath.resolve("menus") }, { plugin.dataPath.parent }, plugin.registry.menuRegistrations)

    /** The file each menu id comes from, as of the last [scan]. */
    @Volatile
    private var sourceOf: Map<String, MenuSource> = emptyMap()

    fun source(name: String): MenuSource? = MenuNames.resolve(sourceOf.keys, name)?.let { sourceOf[it] }

    fun view(player: Player): MenuView? = views[player.uniqueId]

    /**
     * Redraws the open menus that show variables when one of them changes, so an item marked `update` shows the new value at once and not at
     * the next `refresh` (or never, for a menu with none). The changes are gathered for a moment, so a burst is one redraw; a personal
     * variable redraws that player's menu only. Each redraw runs on the player's own thread.
     */
    internal fun watchVariables(changes: kotlinx.coroutines.flow.Flow<mc.xalitoria.menu.paper.variable.Key>, scope: kotlinx.coroutines.CoroutineScope): kotlinx.coroutines.Job =
        scope.launch {
            changes.batched(VARIABLE_WINDOW).collect { keys ->
                val global = keys.any { it.owner == mc.xalitoria.menu.paper.variable.VariableStore.GLOBAL }
                val owners = keys.mapTo(HashSet()) { it.owner }
                for (entry in views) {
                    if (loaded[entry.value.name]?.usesVariables != true) continue
                    if (global || entry.key.toString() in owners) entry.value.variablesChanged()
                }
            }
        }

    private fun rebuildLabelMaps(found: Map<String, Labels>) {
        labelsOf = found
        val allLabels = LinkedHashMap<String, String>()
        val reg = LinkedHashMap<String, String>()
        val intercept = LinkedHashMap<String, String>()
        for (entry in found) {
            for (cmd in entry.value.commands) {
                allLabels[cmd.lowercase()] = entry.key
            }
        }
        for (entry in allLabels) {
            val info = found[entry.value]
            if (info != null && info.register && ' ' !in entry.key) reg[entry.key] = entry.value
            else intercept[entry.key] = entry.value
        }
        labelsMap = allLabels
        registeredMap = reg
        interceptedMap = intercept
    }

    /**
     * Reads only the commands of every menu file. Commands must be registered when the server starts, before the
     * plugins that add actions and conditions have all enabled, which a full read needs.
     */
    fun scan() = synchronized(reloadLock) {
        val found = LinkedHashMap<String, Labels>()
        val all = sources.all()
        sourceOf = all.associateBy { it.id }
        for (source in all) {
            var text: String? = null
            try {
                text = java.nio.file.Files.readString(source.file)
                val config = ConfigFactory.parseString(text, MenuFormat.SAFE_PARSE)
                found[source.id] = Labels(
                    if (config.hasPath("commands")) config.getStringList("commands") else emptyList(),
                    !config.hasPath("register") || config.getBoolean("register"),
                )
            } catch (e: Exception) {
                logMenuError(source.id, e, text)
            }
        }
        sources.problems.forEach { plugin.logger warn it.verbatim() }
        rebuildLabelMaps(found)
    }

    /** Logs a formatted menu load/parse error without a stack trace unless debug mode is enabled. */
    private fun logMenuError(name: String, error: Throwable, text: String?): String {
        val formatted = MenuFormat.formatError("Menu '$name'", error, text)
        val details = formatted.details
        if (plugin.config.data.debug) {
            plugin.logger.log(java.util.logging.Level.SEVERE, details, (error as? com.xalitoria.util.config.ConfigLoadException)?.cause ?: error)
        } else {
            plugin.logger.severe(details)
        }
        return MenuFormat.formatError(null, error, text).summary
    }

    /** Reads every .conf file of the menus folder again. A file that cannot be read is reported and left out; the rest still load. */
    fun load(): Int = synchronized(reloadLock) {
        val all = sources.all()
        sourceOf = all.associateBy { it.id }
        sources.problems.forEach { plugin.logger warn it.verbatim() }
        val format = MenuFormat(plugin.registry.module, plugin.registry.externalNames, plugin.registry.activatorNames, plugin.registry.propertyNames)
        val found = LinkedHashMap<String, LoadedMenu>()
        val failed = LinkedHashMap<String, String>()
        val labels = LinkedHashMap<String, Labels>()
        for (source in all) {
            val name = source.id
            val text = try {
                java.nio.file.Files.readString(source.file)
            } catch (e: Exception) {
                failed[name] = logMenuError(name, e, null)
                continue
            }
            try {
                val read = format.decodeChecked(text)
                found[name] = LoadedMenu(name, read.menu, showsVariables(text), read.warnings.map { it.toString() })
                labels[name] = Labels(read.menu.commands, read.menu.register)
            } catch (e: Exception) {
                failed[name] = logMenuError(name, e, text)
                // Preserve command label discovery if the HOCON itself was syntactically readable.
                runCatching {
                    val config = ConfigFactory.parseString(text, MenuFormat.SAFE_PARSE)
                    labels[name] = Labels(
                        if (config.hasPath("commands")) config.getStringList("commands") else emptyList(),
                        !config.hasPath("register") || config.getBoolean("register"),
                    )
                }
            }
        }
        rebuildLabelMaps(labels)
        clearTextCache()
        plugin.items.clearCache()
        failures = failed
        loaded = found
        activators = ActivatorIndex(found.mapValues { it.value.menu.openWith }, ::filterOf)
        isLoaded = true
        found.values.forEach(::check)
        plugin.extensions.notifyMenusReloaded()
        found.size
    }

    /** What reading the file of one menu again came to. */
    sealed interface Reread {
        /** The menu is in place; [problems] are what [problemsOf] finds in it. */
        data class Done(val problems: List<String>) : Reread

        /** No menu file matched the requested name. */
        data object NoFile : Reread

        /** Reading or decoding the menu file failed with [reason]. */
        data class Failed(val reason: String) : Reread
    }

    /**
     * Reads the file of the menu [name] again and puts it in place of the one loaded, leaving the other menus alone. A file
     * that cannot be read leaves the menu as it was. Commands are registered at startup, so a changed `commands` needs a restart.
     */
    fun reload(name: String): Reread = synchronized(reloadLock) {
        val all = sources.all()
        val source = MenuNames.resolve(all.map { it.id }, name)?.let { id -> all.first { it.id == id } } ?: return@synchronized Reread.NoFile
        val key = source.id
        var text: String? = null
        val entry = try {
            text = java.nio.file.Files.readString(source.file)
            val read = MenuFormat(plugin.registry.module, plugin.registry.externalNames, plugin.registry.activatorNames, plugin.registry.propertyNames).decodeChecked(text)
            LoadedMenu(key, read.menu, showsVariables(text), read.warnings.map { it.toString() })
        } catch (e: Exception) {
            val summary = logMenuError(key, e, text)
            failures += key to summary
            return@synchronized Reread.Failed(summary)
        }
        sourceOf = all.associateBy { it.id }
        clearTextCache()
        plugin.items.clearCache()
        failures -= key
        val menus = loaded + (key to entry)
        loaded = menus
        activators = ActivatorIndex(menus.mapValues { it.value.menu.openWith }, ::filterOf)
        val updatedLabels = LinkedHashMap(labelsOf)
        updatedLabels[key] = Labels(entry.menu.commands, entry.menu.register)
        rebuildLabelMaps(updatedLabels)
        Reread.Done(problemsOf(entry).also { found -> found.forEach { plugin.logger warn ("Menu '$key': $it").verbatim() } })
    }

    /** Notes in the console what is wrong with [entry], which would otherwise only show when a player opens it. */
    private fun check(entry: LoadedMenu) = problemsOf(entry).forEach { plugin.logger warn ("Menu '${entry.name}': $it").verbatim() }

    /** What is wrong with [entry] that does not depend on who opens it. */
    fun problemsOf(entry: LoadedMenu): List<String> {
        val problems = entry.warnings.toMutableList()
        val definition = entry.menu
        MenuArgs.problems(definition.args).forEach { problems += it }
        MenuArgs.unknown(definition.args, definition.complete).forEach { problems += "complete gives words for '$it', which isn't one of the args" }
        val isDialogType = definition.type.equals("dialog", ignoreCase = true)
        if (definition.type != "chest" && !isDialogType) {
            val resolvedType = runCatching { InventoryType.valueOf(definition.type.uppercase()) }.getOrNull()
            if (resolvedType == null) {
                problems += "inventory type '${definition.type}' doesn't exist"
            } else if (!MenuClicks.isSafeContainerType(resolvedType.name)) {
                problems += "inventory type '${definition.type}' has vanilla slot/recipe logic; prefer chest, hopper, dispenser, dropper, shulker_box or barrel"
            }
        }
        if (definition.type == "chest" && (definition.size !in 9..54 || definition.size % 9 != 0)) {
            problems += "size ${definition.size} isn't 9, 18, ... 54"
        }
        definition.matrix?.let { matrix ->
            if (matrix.cells.size * 9 > definition.size && definition.type == "chest") {
                problems += "matrix.cells has ${matrix.cells.size} rows, more than the menu"
            }
        }
        for ((key, value) in definition.placed()) {
            if (value.claimed().isEmpty() && value.inventorySlots.isEmpty()) problems += "item '$key' has no slot, so it is never shown"
            value.inventorySlots.filter { it !in Menu.INVENTORY_SLOTS }.forEach { problems += "item '$key' has inventory slot $it, outside the inventory (0 to 35)" }
            if (definition.type == "chest") {
                value.claimed().filter { it !in 0 until definition.size }.forEach { problems += "item '$key' is in slot $it, outside the menu" }
            }
            plugin.items.validate(value).forEach { problems += "item '$key': $it" }
            acceptProblems(definition, value).forEach { problems += "item '$key' $it" }
        }
        definition.pages?.let { pages ->
            val listed = pages.listed()
            if (listed.isEmpty()) problems += "pages has no slots (set slots, layout, or matrix), so no elements can be shown"
            listed.filter { definition.type == "chest" && it !in 0 until definition.size }.forEach { problems += "pages has slot $it, outside the menu" }
            val rows = maxOf(pages.layout.size, pages.matrix?.cells?.size ?: 0)
            if (rows * 9 > definition.size && definition.type == "chest") problems += "pages.${if (pages.matrix != null) "matrix.cells" else "layout"} has $rows rows, more than the menu"
            pages.matrix?.let { matrix ->
                val used = matrix.cells.flatMap { it.toList() }.map { it.toString() }.toSet()
                matrix.templates.keys.filter { it !in used }.forEach { problems += "matrix.templates has '$it', which stands in no cell of matrix.cells" }
            }
            val templates = pages.matrix?.templates?.map { [char, item] -> "matrix.templates.$char" to item }.orEmpty()
            (listOfNotNull(pages.item?.let { "item" to it }) + templates + listOfNotNull(pages.empty?.let { "empty" to it })).forEach { [label, item] ->
                if (label != "empty" && (item.claimed().isNotEmpty())) problems += "the slot of pages.$label is not used; its place comes from where the elements go"
                plugin.items.validate(item).forEach { problems += "pages.$label: $it" }
                acceptProblems(definition, item).forEach { problems += "pages.$label $it" }
            }
        }
        definition.openWith.forEachIndexed { number, activator ->
            val label = "open-with ${number + 1}"
            activatorProblems(activator).forEach { problems += "$label: $it" }
            if (MenuArgs.bind(definition.args, activator.args) == null) {
                problems += "$label: gives ${activator.args.size} words, but the menu's args are ${definition.args}"
            }
        }
        definition.animation?.frames?.forEachIndexed { number, frame ->
            for ([key, item] in frame.items) {
                if (item.claimed().isEmpty()) problems += "frame ${number + 1}: item '$key' has no slot, so it is never shown"
                if (definition.type == "chest") item.claimed().filter { it !in 0 until definition.size }.forEach { problems += "frame ${number + 1}: item '$key' is in slot $it, outside the menu" }
                plugin.items.validate(item).forEach { problems += "frame ${number + 1}: item '$key': $it" }
                acceptProblems(definition, item).forEach { problems += "frame ${number + 1}: item '$key' $it" }
            }
        }
        bedrockProblems(entry).forEach { problems += it }
        dialogProblems(entry).forEach { problems += it }
        allActionsOf(definition).filterIsInstance<Actions.Open>().filter { !hasPlaceholder(it.menu) && menu(it.menu) == null }.forEach {
            problems += "opens the menu '${it.menu}', which doesn't exist"
        }
        return problems
    }

    /** Validates the `bedrock` section of [entry], if present. */
    private fun bedrockProblems(entry: LoadedMenu): List<String> = buildList {
        val cfg = entry.menu.bedrock ?: return@buildList
        cfg.menu?.takeIf { it.isNotBlank() }?.let { target ->
            if (target.equals(entry.name, ignoreCase = true)) add("bedrock.menu points to '${entry.name}' itself")
            else if (menu(target) == null) add("bedrock.menu points to '$target', which doesn't exist")
        }
        if (cfg.mode == BedrockMenu.Mode.MODAL) {
            if (cfg.confirm == null) add("bedrock.mode is MODAL, which needs a confirm button")
            if (cfg.cancel == null) add("bedrock.mode is MODAL, which needs a cancel button")
        }
        if (cfg.mode == BedrockMenu.Mode.CUSTOM && cfg.fields.isEmpty()) {
            add("bedrock.mode is CUSTOM, which has no fields")
        }
        val seenIds = HashSet<String>()
        for (field in cfg.fields) {
            val id = when (field) {
                is BedrockField.Input -> field.id
                is BedrockField.Toggle -> field.id
                is BedrockField.Dropdown -> field.id
                is BedrockField.Slider -> field.id
                is BedrockField.StepSlider -> field.id
                is BedrockField.Label -> null
            }
            if (id != null && !seenIds.add(id)) add("bedrock.fields has duplicate id '$id'")
        }
    }

    /** Validates the `dialog` section of [entry], if present. */
    private fun dialogProblems(entry: LoadedMenu): List<String> = buildList {
        val definition = entry.menu
        val cfg = definition.dialog
        if (cfg == null) {
            if (definition.type.equals("dialog", ignoreCase = true) && definition.items.isEmpty() && definition.pages == null) {
                add("type is 'dialog' with neither a dialog section nor items")
            }
            return@buildList
        }
        cfg.fallbackMenu?.takeIf { it.isNotBlank() }?.let { target ->
            if (target.equals(entry.name, ignoreCase = true)) add("dialog.fallback-menu points to '${entry.name}' itself")
            else if (menu(target) == null) add("dialog.fallback-menu points to '$target', which doesn't exist")
        }
        if (cfg.fallback == DialogMenu.FallbackMode.MENU && cfg.fallbackMenu.isNullOrBlank()) {
            add("dialog.fallback is MENU, which needs fallback-menu")
        }
        val effectiveKind = cfg.effectiveKind(definition.items.isNotEmpty() || definition.pages != null)
        if (effectiveKind == DialogMenu.Kind.DIALOG_LIST) {
            if (cfg.dialogs.isEmpty()) add("dialog.kind is DIALOG_LIST, which needs at least one menu in dialogs")
            for (child in cfg.dialogs) {
                if (child.equals(entry.name, ignoreCase = true)) add("dialog.dialogs lists '${entry.name}' itself")
                else if (menu(child) == null) add("dialog.dialogs lists '$child', which doesn't exist")
            }
        }
        if (effectiveKind == DialogMenu.Kind.MULTI_ACTION && cfg.buttons.isEmpty() && definition.items.isEmpty() && definition.pages == null) {
            add("dialog.kind is MULTI_ACTION, which needs buttons or menu items")
        }
        val seenIds = HashSet<String>()
        for (field in cfg.inputs) {
            if (!seenIds.add(field.id)) add("dialog.inputs has duplicate id '${field.id}'")
            if (field is DialogInputField.SingleOption) {
                val seenOpts = HashSet<String>()
                for (opt in field.options) {
                    if (!seenOpts.add(opt.id)) add("dialog.inputs '${field.id}' has duplicate option id '${opt.id}'")
                }
            }
        }
        cfg.body.forEachIndexed { index, element ->
            if (element is DialogBodyElement.Item) {
                plugin.items.validate(element.item).forEach { add("dialog.body[${index}].item: $it") }
            }
        }
        fun checkButton(label: String, button: DialogButton?) {
            if (button == null) return
            button.material?.takeIf { it.isNotBlank() && !hasPlaceholder(it) }?.let { mat ->
                if (ItemFactory.material(mat) == null) add("$label: material '$mat' isn't an item")
            }
            val click = button.click
            if (click != null && click.action == net.xalitoria.menu.model.DialogStaticAction.ActionKind.SHOW_DIALOG &&
                !hasPlaceholder(click.value) && menu(click.value) == null
            ) {
                add("$label: click.value opens '${click.value}', which doesn't exist")
            }
        }
        checkButton("dialog.action", cfg.action)
        checkButton("dialog.confirm", cfg.confirm)
        checkButton("dialog.cancel", cfg.cancel)
        checkButton("dialog.exit", cfg.exit)
        cfg.buttons.forEachIndexed { i, btn -> checkButton("dialog.buttons[$i]", btn) }
    }

    /** Every action reachable in [definition], walking nested actions (`delay`, `chance`, `all`, `random`, `run-for`, `input`) and gates' `deny` lists. */
    private fun allActionsOf(definition: Menu): List<Action> = buildList {
        fun visit(action: Action) {
            add(action)
            when (action) {
                is Actions.Delay -> visit(action.action)
                is Actions.Chance -> visit(action.action)
                is Flow.All -> action.actions.forEach(::visit)
                is Flow.Pick -> action.actions.forEach(::visit)
                is Flow.RunFor -> action.actions.forEach(::visit)
                is Social.Input -> {
                    action.then.forEach(::visit)
                    action.onCancel.forEach(::visit)
                }
            }
        }
        fun visitGate(gate: Gate?) {
            if (gate != null) {
                gate.pass.forEach(::visit)
                gate.deny.forEach(::visit)
                gate.require.forEach {
                    it.pass.forEach(::visit)
                    it.deny.forEach(::visit)
                }
            }
        }
        fun visitItem(item: Item) {
            visitGate(item.view)
            val clicks = item.click
            listOfNotNull(clicks.any, clicks.left, clicks.right, clicks.shiftLeft, clicks.shiftRight, clicks.middle).forEach { handler ->
                visitGate(handler.require)
                handler.actions.forEach(::visit)
            }
            item.accept?.let { accept ->
                accept.then.forEach(::visit)
                accept.reject.forEach(::visit)
            }
        }
        visitGate(definition.open)
        definition.onOpen.forEach(::visit)
        definition.onClose.forEach(::visit)
        definition.openWith.forEach { visitGate(it.require) }
        definition.items.values.forEach(::visitItem)
        definition.pages?.let { pages ->
            pages.item?.let(::visitItem)
            pages.matrix?.templates?.values?.forEach(::visitItem)
            pages.empty?.let(::visitItem)
        }
        definition.animation?.let { anim ->
            anim.onStart.forEach(::visit)
            anim.onEnd.forEach(::visit)
            anim.frames.forEach { frame ->
                visitGate(frame.require)
                frame.onStart.forEach(::visit)
                frame.onEnd.forEach(::visit)
                frame.items.values.forEach(::visitItem)
            }
        }
        definition.bedrock?.let { cfg ->
            cfg.buttons.forEach { button ->
                visitGate(button.view)
                visitGate(button.require)
                button.actions.forEach(::visit)
            }
            cfg.confirm?.let { c -> visitGate(c.require); c.actions.forEach(::visit) }
            cfg.cancel?.let { c -> visitGate(c.require); c.actions.forEach(::visit) }
            cfg.onSubmit.forEach(::visit)
            cfg.onClose.forEach(::visit)
        }
        definition.dialog?.let { cfg ->
            fun visitButton(button: DialogButton?) {
                if (button == null) return
                visitGate(button.view)
                visitGate(button.require)
                button.actions.forEach(::visit)
            }
            cfg.body.forEach { el ->
                when (el) {
                    is DialogBodyElement.Text -> visitGate(el.view)
                    is DialogBodyElement.Item -> {
                        visitGate(el.view)
                        visitItem(el.item)
                    }
                }
            }
            cfg.inputs.forEach { visitGate(it.view) }
            visitButton(cfg.action)
            visitButton(cfg.confirm)
            visitButton(cfg.cancel)
            visitButton(cfg.exit)
            cfg.buttons.forEach(::visitButton)
        }
    }

    /** What is wrong with [item] taking items from the player, in [definition]: nothing when it takes none. */
    private fun acceptProblems(definition: Menu, item: Item): List<String> = buildList {
        val accept = item.accept ?: return@buildList
        if (definition.items.values.any { it.inventorySlots.isNotEmpty() }) add("accepts items, which can't work in a menu that draws in the player's inventory")
        accept.material?.let { if (!hasPlaceholder(it) && ItemFactory.material(it) == null) add("accepts '$it', which isn't an item") }
    }

    /** What the plugin that added the activator [activator] makes of its keys, null if there is no such plugin or it refuses them. */
    private fun filterOf(activator: Activator.Addon): ActivatorFilter? = try {
        plugin.registry.activator(activator.name)?.create(Settings(ConfigFactory.parseString(activator.values, MenuFormat.JSON_PARSE).root().unwrapped()))
    } catch (e: RuntimeException) {
        null
    }

    /** What is wrong with [activator] that does not depend on who triggers it. */
    private fun activatorProblems(activator: Activator): List<String> = buildList {
        when (activator) {
            is Activator.HeldItem -> {
                if (activator.material == null && activator.name == null && activator.model == null) add("an item activator without material, name or model fires for every click with anything in hand")
                activator.material?.let { if (!hasPlaceholder(it) && ItemFactory.material(it) == null) add("material '$it' isn't a known item") }
            }
            is Activator.Block -> {
                if (activator.types.isEmpty() && activator.at == null) add("a block activator without types or at fires for every block")
                activator.types.filterNot { it.startsWith("#") }.filter { Material.matchMaterial(key(it))?.isBlock != true }.forEach { add("'$it' isn't a block") }
                activator.types.filter { it.startsWith("#") && NamespacedKey.fromString(key(it.removePrefix("#"))) == null }.forEach { add("'$it' isn't a tag") }
            }
            is Activator.Entity -> {
                if (activator.types.isEmpty() && activator.name == null) add("an entity activator without types or name fires for every entity")
                activator.types.filter { entityType(it) == null }.forEach { add("'$it' isn't an entity type") }
            }
            is Activator.Npc -> if (!Bukkit.getPluginManager().isPluginEnabled("FancyNpcs")) add("an npc activator needs FancyNpcs, which isn't installed")
            is Activator.RegionEnter, is Activator.RegionLeave ->
                if (!Bukkit.getPluginManager().isPluginEnabled("WorldGuard")) add("a region activator needs WorldGuard, which isn't installed")
            is Activator.Chat -> {
                if (activator.text.isEmpty()) add("a chat activator with empty text")
                else if (activator.match == net.xalitoria.menu.model.TextMatch.REGEX) {
                    runCatching { Regex(activator.text) }.onFailure { add("chat activator regex '${activator.text}' is invalid: ${it.message}") }
                }
            }
            is Activator.Addon -> {
                val type = plugin.registry.activator(activator.name)
                if (type == null) add("the activator '${activator.name}' isn't added by any plugin that is installed")
                else try {
                    type.create(Settings(ConfigFactory.parseString(activator.values, MenuFormat.JSON_PARSE).root().unwrapped()))
                } catch (e: RuntimeException) {
                    add("the activator '${activator.name}' refuses its keys: ${e.message}")
                }
            }
            is Activator.Join, is Activator.SwapHands -> Unit
        }
    }

    private fun entityType(spec: String) = NamespacedKey.fromString(key(spec))?.let { RegistryAccess.registryAccess().getRegistry(RegistryKey.ENTITY_TYPE).get(it) }

    /**
     * Opens [name] for [player] on the next tick of the player's region. [args] are the words after the command; a menu
     * that names arguments needs at least that many.
     */
    fun open(player: Player, name: String, args: List<String> = emptyList()) {
        val target = menu(name)
        if (target == null) {
            player fail plugin.messageConfig.data.commands.menu.unknown(plugin.filler, name)
            return
        }
        player.scheduler.run(plugin, { open(player, target, args) }, null)
    }

    private fun open(player: Player, target: LoadedMenu, args: List<String>, depth: Int = 0) {
        if (!player.isOnline || player.isDead) return
        val menu = target.menu
        val named = MenuArgs.bind(menu.args, args)
        if (named == null) {
            player fail plugin.messageConfig.data.commands.menu.usage(plugin.filler, menu.commands.firstOrNull() ?: target.name, menu.argsUsage ?: MenuArgs.usage(menu.args))
            return
        }
        val ctx = Context(player, target.name, named, plugin.actions)

        if (!menu.open.passes(ctx, run = true)) return

        val token = nextOpenToken(player)
        val profile = Clients.profile(player)
        when (val dialogRoute = DialogPlanner.plan(menu, profile, Clients.dialogs(player), plugin.bedrockForms.available)) {
            is DialogRoute.FallbackRedirect -> {
                if (depth < 4) {
                    val redirected = menu(dialogRoute.menu)
                    if (redirected != null) {
                        open(player, redirected, args, depth + 1)
                        return
                    }
                    plugin.logger.warning("Menu '${target.name}' redirects legacy Java players to '${dialogRoute.menu}', which doesn't exist")
                } else {
                    plugin.logger.warning("Menu '${target.name}' exceeded the fallback redirect limit")
                }
            }
            is DialogRoute.NativeDialog -> {
                val hadInventory = closeCurrentViews(player)
                plugin.bedrockForms.close(player)
                if (hadInventory) {
                    player.closeInventory()
                    // Closing an inventory runs on the current tick and would dismiss a dialog opened before it.
                    player.scheduler.runDelayed(plugin, {
                        if (!player.isOnline || player.isDead || !isCurrentToken(player, token)) return@runDelayed
                        if (views[player.uniqueId] != null || plugin.dialogFallbacks.session(player) != null) return@runDelayed
                        if (menu(target.name)?.menu != menu) return@runDelayed
                        plugin.dialogMenus.open(player, target, dialogRoute.dialog, ctx)
                    }, null, 1)
                } else {
                    plugin.dialogMenus.open(player, target, dialogRoute.dialog, ctx)
                }
                return
            }
            is DialogRoute.BedrockMapped -> {
                val hadInventory = closeCurrentViews(player)
                plugin.dialogMenus.close(player)
                if (hadInventory) {
                    player.closeInventory()
                    // Give Geyser a moment to close the chest screen before sending the form.
                    player.scheduler.runDelayed(plugin, {
                        if (!player.isOnline || !isCurrentToken(player, token)) return@runDelayed
                        if (views[player.uniqueId] != null || plugin.bedrockForms.session(player) != null) return@runDelayed
                        if (menu(target.name)?.menu != menu) return@runDelayed
                        plugin.bedrockForms.openMappedDialog(player, target, dialogRoute.dialog, ctx, dialogRoute.presentation)
                    }, null, 2)
                    return
                }
                if (plugin.bedrockForms.openMappedDialog(player, target, dialogRoute.dialog, ctx, dialogRoute.presentation)) return
            }
            is DialogRoute.AnvilPrompt -> {
                val hadInventory = closeCurrentViews(player)
                plugin.dialogMenus.close(player)
                plugin.bedrockForms.close(player)
                if (hadInventory) player.closeInventory()
                plugin.dialogFallbacks.openPrompt(player, target, dialogRoute.dialog, dialogRoute.field, ctx, Prompt.Channel.ANVIL)
                return
            }
            is DialogRoute.ChatPrompt -> {
                val hadInventory = closeCurrentViews(player)
                plugin.dialogMenus.close(player)
                plugin.bedrockForms.close(player)
                if (hadInventory) player.closeInventory()
                plugin.dialogFallbacks.openPrompt(player, target, dialogRoute.dialog, dialogRoute.field, ctx, Prompt.Channel.CHAT)
                return
            }
            is DialogRoute.SynthesizedInventory -> {
                closeCurrentViews(player)
                plugin.dialogMenus.close(player)
                plugin.bedrockForms.close(player)
                plugin.dialogFallbacks.openInventory(player, target, dialogRoute.dialog, ctx)
                return
            }
            DialogRoute.MenuInventory, null -> Unit
        }

        when (val presentation = BedrockPlanner.plan(menu, profile, plugin.config.data.bedrock)) {
            is Presentation.Redirect -> {
                if (depth < 4) {
                    val redirected = menu(presentation.menu)
                    if (redirected != null) {
                        open(player, redirected, args, depth + 1)
                        return
                    }
                    plugin.logger.warning("Menu '${target.name}' redirects Bedrock players to '${presentation.menu}', which doesn't exist")
                } else {
                    plugin.logger.warning("Menu '${target.name}' exceeded the Bedrock redirect limit")
                }
            }
            Presentation.SimpleForm, Presentation.ModalForm, Presentation.CustomForm -> {
                if (plugin.bedrockForms.available) {
                    val hadInventory = closeCurrentViews(player)
                    plugin.dialogMenus.close(player)
                    if (hadInventory) {
                        player.closeInventory()
                        // Give Geyser a moment to close the chest screen on Bedrock before sending the form (otherwise Bedrock drops it as USER_BUSY).
                        player.scheduler.runDelayed(plugin, {
                            if (!player.isOnline || !isCurrentToken(player, token)) return@runDelayed
                            if (views[player.uniqueId] != null || plugin.bedrockForms.session(player) != null) return@runDelayed
                            if (menu(target.name)?.menu != menu) return@runDelayed
                            plugin.bedrockForms.open(player, target, ctx, presentation)
                        }, null, 2)
                        return
                    }
                    if (plugin.bedrockForms.open(player, target, ctx, presentation)) return
                }
            }
            Presentation.Inventory -> Unit
        }

        plugin.dialogMenus.close(player)
        plugin.dialogFallbacks.close(player)
        plugin.bedrockForms.close(player)
        val view = MenuView(
            plugin, target.name, menu, ctx, target.bySlot, target.inventoryBySlot, profile,
            target.pagedSlots, target.pagedTemplates, target.animationFrames, target.pageDependentItems,
        )
        val title = view.openTitle()
        val inventory = if (menu.type == "chest" || menu.type.equals("dialog", ignoreCase = true)) {
            val rows = menu.size.coerceIn(9, 54) / 9 * 9
            Bukkit.createInventory(view, rows, title)
        } else {
            val type = runCatching { InventoryType.valueOf(menu.type.uppercase()) }.getOrDefault(InventoryType.CHEST)
            Bukkit.createInventory(view, type, title)
        }
        view.attach(inventory)
        val hadOverlay = plugin.screens.hasOverlay(player)
        val drawOverlay = target.inventoryBySlot.isNotEmpty() && BedrockPlanner.shouldDrawInventoryOverlay(menu, profile, plugin.config.data.bedrock)
        if (!drawOverlay) plugin.screens.end(player, resync = false)
        else if (!plugin.screens.available) plugin.screens.unavailable(target.name)
        else plugin.screens.expect(player, inventory.size)
        view.draw()

        // Registered first, so closing the menu this player had open is not taken for the end of this one.
        views.put(player.uniqueId, view)?.let { previous ->
            previous.closing = true
            previous.stopTasks()
        }
        if (player.openInventory(inventory) == null) {
            // Another plugin canceled it.
            views.remove(player.uniqueId, view)
            plugin.screens.end(player, resync = hadOverlay || drawOverlay)
            if (hadOverlay && !drawOverlay) {
                // `screens.end(..., resync = false)` above already removed the previous overlay, so resync explicitly.
                player.scheduler.runDelayed(plugin, { if (player.isOnline) player.updateInventory() }, null, 1)
            }
            return
        }
        menu.refresh?.let { view.startRefresh(ticks(it)) }
        view.startAnimation()
        debug("{0} opened {1} (protocol={2})", player.name, target.name, Clients.versionOf(player) ?: "native")
        plugin.actions.run(menu.onOpen, view.ctx)
    }

    /** Marks any active inventory [MenuView] or fallback chest holder for [player] as closing and stops its tasks. @return whether an inventory was open */
    private fun closeCurrentViews(player: Player): Boolean {
        val hadView = views.remove(player.uniqueId)
        hadView?.closing = true
        hadView?.stopTasks()
        plugin.screens.end(player, resync = hadView != null)
        val hadFallback = plugin.dialogFallbacks.session(player) != null
        if (hadFallback) plugin.dialogFallbacks.left(player)
        return hadView != null || hadFallback
    }

    /**
     * Immediately marks any open menu as closing, cancels deferred Bedrock opens, closes any Bedrock form or dialog, and closes
     * the inventory window on the player's scheduler. Used before proxy transfers (`connect`) so in-flight clicks
     * cannot execute during handoff.
     */
    fun detachAndClose(player: Player) {
        nextOpenToken(player)
        val active = views.remove(player.uniqueId)
        active?.closing = true
        active?.stopTasks()
        plugin.screens.end(player, resync = false)
        plugin.dialogMenus.close(player)
        plugin.dialogFallbacks.close(player)
        plugin.bedrockForms.close(player)
        player.scheduler.run(plugin, {
            if (!player.isOnline || !player.isConnected) return@run
            if (active == null || player.openInventory.topInventory === active.inventory) {
                player.closeInventory()
            }
        }, null)
    }

    /** Whether [view] is still the player's active menu and matches the menu definition currently loaded. */
    fun isCurrent(view: MenuView): Boolean =
        !view.closing && views[view.player.uniqueId] === view && loaded[view.name]?.menu.let { it === view.menu || it == view.menu }

    /** The player closed [view], rather than it being replaced by another menu. */
    fun closed(player: Player, view: MenuView, runCloseActions: Boolean = true) {
        if (!views.remove(player.uniqueId, view)) return
        val wasClosing = view.closing
        view.closing = true
        view.stopTasks()
        plugin.screens.end(player, resync = runCloseActions && player.isOnline && player.isConnected)
        if (wasClosing || !runCloseActions || view.menu.onClose.isEmpty()) return
        if (!player.isOnline || !player.isConnected || player.isDead) return
        // Defer out of InventoryCloseEvent so commands/effects/addons in on-close never call openInventory synchronously inside close.
        player.scheduler.run(plugin, {
            if (!player.isOnline || !player.isConnected || player.isDead) return@run
            plugin.actions.run(view.menu.onClose, view.ctx)
        }, null)
    }

    /** The player left; there is nobody to run the close actions for. */
    fun left(player: Player) {
        val id = player.uniqueId
        lastClick.remove(id)
        openTokens.remove(id)
        views.remove(id)?.let {
            it.closing = true
            it.stopTasks()
        }
        plugin.dialogMenus.left(player)
        plugin.dialogFallbacks.left(player)
        plugin.bedrockForms.left(player)
        plugin.screens.end(player, resync = false)
    }

    /** Closes every open menu, for when the plugin goes away. */
    fun closeAll() {
        lastClick.clear()
        openTokens.clear()
        for (id in views.keys.toList()) {
            val view = views.remove(id) ?: continue
            view.closing = true
            view.stopTasks()
            // Clear display stacks before closing so even if off-region closeInventory throws on Folia shutdown, nothing remains in the window.
            runCatching { view.inventory.clear() }
            runCatching { view.player.closeInventory() }
            runCatching { plugin.screens.end(view.player, resync = false) }
        }
        plugin.dialogMenus.closeAll()
        plugin.dialogFallbacks.closeAll()
        plugin.bedrockForms.closeAll()
    }

    private fun ticks(duration: Duration): Long = (duration.inWholeMilliseconds / 50).coerceAtLeast(1)


    /**
     * The labels players can type to open menus, with the menu each opens. A label of one word is registered as a command
     * unless its menu says `register = false`; [intercepted] are the rest.
     */
    fun labels(): Map<String, String> = labelsMap

    fun registered(): Map<String, String> = registeredMap

    fun intercepted(): Map<String, String> = interceptedMap

    private class InterceptCache(
        val registered: Map<String, String>,
        val intercepted: Map<String, String>,
        val alreadyRegistered: Set<String>,
        val alreadySize: Int,
        val result: Map<String, String>,
    )

    @Volatile
    private var interceptCache: InterceptCache? = null

    /**
     * Commands [MenuListener] intercepts: [intercepted] plus any single-word command in [registered] that was not
     * registered with Brigadier at startup (such as a menu added by an extension after startup or via `/xmenu reload`).
     */
    fun commandsToIntercept(alreadyRegistered: Set<String>): Map<String, String> {
        val reg = registeredMap
        val intercept = interceptedMap
        val cached = interceptCache
        if (cached != null &&
            cached.registered === reg &&
            cached.intercepted === intercept &&
            cached.alreadySize == alreadyRegistered.size &&
            (cached.alreadyRegistered === alreadyRegistered || cached.alreadyRegistered == alreadyRegistered)
        ) {
            return cached.result
        }
        val extra = reg.filterKeys { it !in alreadyRegistered }
        val result = if (extra.isEmpty()) {
            intercept
        } else {
            LinkedHashMap<String, String>(intercept.size + extra.size).apply {
                putAll(extra)
                putAll(intercept)
            }
        }
        interceptCache = InterceptCache(reg, intercept, alreadyRegistered, alreadyRegistered.size, result)
        return result
    }
}
