import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.clearTextCache
import mc.xalitoria.menu.paper.runtime.hasMatchingArg
import mc.xalitoria.menu.paper.runtime.layoutPage
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import java.util.Random
import java.util.SplittableRandom
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test

/**
 * Workloads that behave like a server: inputs that change on every call, many players at once, a shared cache that can fill up,
 * a reload while menus are drawn, and text nobody should send. See [Bench] for how to switch them on:
 * `XALI_BENCH=1 scripts/xali test menu -f Workloads` (or `XALI_BENCH='refresh|paging'` for some).
 */
class Workloads {
    private val player = Fixtures.dummyPlayer
    private val host = Fixtures.noopHost

    private val staticLines = [
        "&7Click to browse this category", "&8&m                    ", "&7Left-click: &fOpen", "&7Right-click: &fPreview",
        "&7Shift-click: &fQuick buy", "&8Tier &7I &8» &7Common", "&7&oA sturdy tool for the long road", "&aClick to confirm",
        "&cClick to cancel", "&7This item is &asellable", "&7Cooldown: &f5 minutes", "&8» &7Requires rank &fMember",
    ]
    private val argLines = [
        "&7Seller: &f{name}", "&7Price: &e{price} coins", "&7Page &f{page}", "&8ID: {id}",
        "&7Buy for &e{price}", "&7Listed by &f{name}", "&7Bids: &f{bids}", "&7Item #{index}",
    ]
    private val papiLines = [
        "&7Online: &a%server_online%", "&7Balance: &e%vault_eco_balance%", "&7Rank: &f%vault_rank%",
        "&7Playtime: &f%playtime_total%", "&7Ping: &f%player_ping%", "&7TPS: &f%server_tps%",
    ]
    private val mixedLines = [
        "&7{name} has &e%vault_eco_balance% &7coins", "&7Page {page} of %server_online% online", "&7{name}: %vault_rank%",
    ]

    /** A title, a name and 29 lore lines (31 total): 12 static, 8 with an argument, 6 with PlaceholderAPI, 3 with both. */
    private val mixedMenu = ["&8Shop &7Page {page}", "&a{name}'s shop"] + (staticLines + argLines + papiLines + mixedLines).shuffled(Random(7))
    private val staticMenu = ["&8Shop", "&aThe shop"] + List(28) { staticLines[it % staticLines.size] + " " + (it / staticLines.size) }
    private val dynamicMenu = ["&8Shop &7Page {page}", "&a{name}'s shop"] + List(28) {
        if (it % 2 == 0) argLines[(it / 2) % argLines.size] else papiLines[(it / 2) % papiLines.size]
    }

    private val names = ["Alex", "Steve", "Notch", "Herobrine", "Dinnerbone", "jeb_", "Technoblade", "xX_Slayer_Xx"]

    /** What the menu of one player knows when it is drawn: the values change from one draw to the next. */
    private fun context(random: SplittableRandom) = Context(
        player,
        "shop",
        mapOf(
            "name" to names[random.nextInt(names.size)],
            "price" to random.nextInt(1_000_000).toString(),
            "page" to (1 + random.nextInt(20)).toString(),
            "id" to random.nextInt(100_000).toString(),
            "bids" to random.nextInt(50).toString(),
            "index" to (1 + random.nextInt(500)).toString(),
        ),
        host,
    )

    /** What `ItemFactory` does for a title, a name and the lore: a component per line, not italic unless the file says so. */
    private fun render(ctx: Context, menu: List<String>): List<Component> {
        val out = ArrayList<Component>(menu.size)
        for (line in menu) out.add(ctx.component(line).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
        return out
    }

    private fun refresh(menu: List<String>): (Int) -> () -> Any? = { worker ->
        val random = SplittableRandom(worker.toLong())
        val op: () -> Any? = { render(context(random), menu) }
        op
    }

    @Test
    fun `run workloads`() {
        if (!Bench.enabled) return
        Fixtures.withStubbedPlaceholders { run() }
    }

    private fun run() {
        val threads = if (Bench.quick) intArrayOf(1, 8, 32) else intArrayOf(1, 4, 16, 32)
        Bench.section("Menu refresh: one draw of a ~30-line menu, new values each time", Bench.loadHeader())
        clearTextCache()
        Bench.scale("refresh: mixed lines", threads, setup = refresh(mixedMenu))
        Bench.scale("refresh: static lines only", threads, setup = refresh(staticMenu))
        Bench.scale("refresh: dynamic lines only", threads, setup = refresh(dynamicMenu))

        // What the machine itself can do, to read the rows above against: no allocation at all, and nothing but allocation.
        Bench.scale("control: pure compute, no allocation", threads) { worker ->
            val state = AtomicLong(worker.toLong())
            val op: () -> Any? = {
                var y = state.getOpaque()
                for (i in 0 until 150_000) y = y * 6364136223846793005L + 1442695040888963407L
                state.setOpaque(y)
                Unit
            }
            op
        }
        Bench.scale("control: allocation only, ~450 KB per op", threads) { _ ->
            val op: () -> Any? = {
                val list = ArrayList<String>()
                for (i in 0 until 4_000) list.add(StringBuilder().append("line ").append(i).append(" of the menu").toString())
                list
            }
            op
        }

        // The same draw while another thread decodes a menu file over and over, as a reload does.
        val reloadText = Registry.format.encode(Fixtures.bigMenu(100))
        Bench.scale(
            "refresh: mixed lines + reload looping",
            intArrayOf(16),
            background = { Registry.format.decode(reloadText) },
            setup = refresh(mixedMenu),
        )

        // Two-generation static text cache: uniform random over K distinct lines, plus skewed hot-set + large cold tail.
        Bench.section("Static text cache: random lines out of K that never change", Bench.loadHeader())
        val shared = Context(player, "m", emptyMap(), host)
        for (distinct in intArrayOf(512, 4_000, 5_000, 20_000)) {
            val texts = List(distinct) { "&7Static line number $it of a menu, with a few words in it" }
            Bench.scale("cache churn: $distinct distinct", intArrayOf(1, 16), prepare = ::clearTextCache) { worker ->
                val random = SplittableRandom(worker.toLong())
                val op: () -> Any? = { shared.component(texts[random.nextInt(distinct)]) }
                op
            }
        }
        run {
            val texts = List(20_000) { "&7Static line number $it of a menu, with a few words in it" }
            Bench.scale("cache churn: 20000 distinct (90% hot 256)", intArrayOf(1, 16), prepare = ::clearTextCache) { worker ->
                val random = SplittableRandom(worker.toLong())
                val op: () -> Any? = {
                    val idx = if (random.nextInt(10) < 9) random.nextInt(256) else random.nextInt(20_000)
                    shared.component(texts[idx])
                }
                op
            }
        }

        // A list that changes under the viewers (an auction house): a few rows change, then a page is laid out.
        Bench.section("Paging: a few rows change, then one page is laid out", Bench.loadHeader())
        val slots = (10..43).toList()
        for ([size, sort] in listOf(500 to "price", 5_000 to "price", 5_000 to "name", 20_000 to "price")) {
            Bench.scale("paging: $size rows, sort by $sort", intArrayOf(1, 16)) { worker ->
                val random = SplittableRandom(100L + worker)
                val rows = ArrayList(Fixtures.elements(size))
                val op: () -> Any? = {
                    repeat(5) {
                        val at = random.nextInt(rows.size)
                        rows[at] = rows[at] + ("price" to random.nextInt(1000).toString())
                    }
                    layoutPage(rows, slots, sort, random.nextBoolean(), random.nextInt(100), null)
                }
                op
            }
        }

        // Arguments are typed by players, and the text of a menu is written by an admin: neither should be able to hurt.
        Bench.section("Hostile input (ns/op)", Bench.microHeader())
        val args = Context(player, "m", mapOf("name" to "Alex"), host)
        val values = mapOf("name" to "Alex")
        for (length in intArrayOf(1_000, 10_000, 50_000)) {
            val nested = "{".repeat(length) + "x}"
            val flat = "{a}".repeat(length / 3)
            Bench.micro("hostile: hasMatchingArg, {×$length then }", rounds = 5, warmup = 2) { hasMatchingArg(nested, values) }
            Bench.micro("hostile: hasMatchingArg, {a}×${length / 3} (linear)", rounds = 5, warmup = 2) { hasMatchingArg(flat, values) }
            Bench.micro("hostile: parse, {×$length then }", rounds = 5, warmup = 2) { args.parse(nested) }
        }
        for (length in intArrayOf(64, 4_096, 65_536)) {
            val value = "100%{name}\n".repeat(length / 11 + 1)
            val typed = Context(player, "m", mapOf("name" to value), host)
            Bench.micro("hostile: {name} is $length chars of % { \\n") { typed.parse("&7Seller: &f{name}") }
        }

        Bench.flush()
    }
}
