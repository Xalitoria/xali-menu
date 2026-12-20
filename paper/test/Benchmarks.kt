import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.clearTextCache
import mc.xalitoria.menu.paper.runtime.hasMatchingArg
import mc.xalitoria.menu.paper.runtime.layoutPage
import java.util.function.UnaryOperator
import kotlin.test.Test

/**
 * Micro-benchmarks of the server-free hot paths, one fixed input each (see [Bench] for how to switch them on):
 * `XALI_BENCH=1 scripts/xali test menu -f Benchmarks`. The workloads that vary their input are in `Workloads`.
 */
class Benchmarks {
    @Test
    fun `run benchmarks`() {
        if (!Bench.enabled) return
        Fixtures.withStubbedPlaceholders { run() }
    }

    private fun run() {
        val player = Fixtures.dummyPlayer
        val host = Fixtures.noopHost
        val none = Context(player, "m", emptyMap(), host)
        val args = Context(player, "m", mapOf("name" to "Alex", "page" to "2", "price" to "100"), host)
        val escape = UnaryOperator<String> { it }

        Bench.section("XaliMenu micro-benchmarks", Bench.microHeader())

        // --- Context.parse ---
        Bench.micro("parse: plain text, no values") { none.parse("&7Click to buy this item for a lot of coins") }
        Bench.micro("parse: 1 arg") { args.parse("&7Hello {name}, welcome") }
        Bench.micro("parse: 3 args + escape") { args.parse("{name} buys page {page} for {price} coins", escape) }
        Bench.micro("parse: unknown braces (no match)") { args.parse("&7{#a0a>}Gradient {unknown}{#fff<} text", escape) }
        Bench.micro("parse: PAPI + arg") { args.parse("&7Online: %server_online% for {name}", escape) }
        Bench.micro("parse: {player_name} + arg") { args.parse("{player_name} -> {name}", escape) }
        Bench.micro("parseEscapingAll: PAPI + args") { args.parseEscapingAll("{name} %server_online% {price}") { it } }

        // --- hasMatchingArg ---
        val values = mapOf("name" to "Alex", "page" to "2")
        Bench.micro("hasMatchingArg: hit") { hasMatchingArg("Hello {name}", values) }
        Bench.micro("hasMatchingArg: miss, long text") { hasMatchingArg("&7{#a0a>}A rather long lore line with {other} and {more} braces{#fff<} and nothing", values) }

        // --- Context.component (text -> Adventure Component) ---
        clearTextCache()
        Bench.micro("component: static, cached") { none.component("&aStatic title &7of the menu") }
        Bench.micro("component: static, cold cache") {
            clearTextCache()
            none.component("&aStatic title &7of the menu")
        }
        Bench.micro("component: dynamic (1 arg, steady)") { args.component("&aHello &7{name}") }
        var seq = 0L
        Bench.micro("component: dynamic (1 arg, unique)") {
            Context(player, "m", mapOf("name" to "u${seq++}"), host).component("&aHello &7{name}")
        }
        Bench.micro("component: dynamic (PAPI, steady)") { none.component("&aOnline: %server_online%") }

        // --- Paging ---
        for (count in intArrayOf(100, 1_000, 10_000)) {
            val list = Fixtures.elements(count)
            val slots = (10..43).toList()
            Bench.micro("layoutPage: $count elems, no sort") { layoutPage(list, slots, null, false, 2, null) }
            Bench.micro("layoutPage: $count elems, sort numeric") { layoutPage(list, slots, "price", true, 2, null) }
            Bench.micro("layoutPage: $count elems, sort text") { layoutPage(list, slots, "name", false, 2, null) }
            Bench.micro("layoutPage: $count elems, filter + sort") {
                layoutPage(list, slots, "price", false, 0) { it.getValue("price").length > 2 }
            }
        }

        // --- Conditions ---
        val regex = Conditions.Regex("{name}", "^[A-Za-z]+$")
        Bench.micro("condition: Regex (cached pattern)") { regex.test(args) }

        // --- HOCON format ---
        val format = Registry.format
        for (items in intArrayOf(10, 100, 500)) {
            val menu = Fixtures.bigMenu(items)
            val text = format.encode(menu)
            Bench.micro("format: encode $items items") { format.encode(menu) }
            Bench.micro("format: decode $items items (${text.length / 1024} KiB)") { format.decode(text) }
        }

        Bench.flush()
    }
}
