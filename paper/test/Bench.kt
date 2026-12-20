import com.sun.management.ThreadMXBean
import mc.xalitoria.menu.paper.action.Actions
import mc.xalitoria.menu.paper.condition.Conditions
import mc.xalitoria.menu.paper.runtime.Context
import mc.xalitoria.menu.paper.runtime.Host
import mc.xalitoria.menu.paper.runtime.Placeholders
import net.xalitoria.menu.Action
import net.xalitoria.menu.model.Check
import net.xalitoria.menu.model.Clicks
import net.xalitoria.menu.model.Gate
import net.xalitoria.menu.model.Handler
import net.xalitoria.menu.model.Item
import net.xalitoria.menu.model.Menu
import org.bukkit.entity.Player
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * A small benchmark harness with no dependencies, used by `Benchmarks` and `Workloads`. Off unless `XALI_BENCH` is set:
 * `1` or `all` runs everything, anything else is a case-insensitive regex that the name of a benchmark must contain.
 * `XALI_BENCH_QUICK` shortens the rounds, and `XALI_BENCH_OUT` is a file that the tables are also appended to
 * (Gradle keeps what a test prints in the JUnit XML only).
 */
object Bench {
    private val spec: String? = System.getenv("XALI_BENCH")
    val enabled = spec != null
    val quick = System.getenv("XALI_BENCH_QUICK") != null
    private val filter = spec?.takeIf { it != "1" && it != "all" }?.let { Regex(it, RegexOption.IGNORE_CASE) }
    private val outFile: String? = System.getenv("XALI_BENCH_OUT")

    private val roundNanos = (if (quick) 100L else 200L) * 1_000_000
    private val rounds = if (quick) 7 else 15
    private val warmup = if (quick) 4 else 8
    private val loadWarmupMs = if (quick) 600L else 1500L
    private val loadRoundMs = if (quick) 500L else 1000L
    private val loadRounds = if (quick) 3 else 5

    private val mx: ThreadMXBean = (ManagementFactory.getThreadMXBean() as ThreadMXBean).also {
        if (it.isThreadAllocatedMemorySupported && !it.isThreadAllocatedMemoryEnabled) it.isThreadAllocatedMemoryEnabled = true
    }
    private val lines = ArrayList<String>()

    /** Written via opaque stores so C2 cannot dead-store-eliminate results without adding full volatile barriers per op. */
    private val microSink = AtomicReference<Any?>()

    fun selected(name: String): Boolean = filter?.containsMatchIn(name) ?: true

    fun section(title: String, header: String) {
        lines.add("")
        lines.add("=== $title ===")
        lines.add(header)
    }

    /** Prints what was recorded since the last flush, and appends it to `XALI_BENCH_OUT`. */
    fun flush() {
        if (lines.isEmpty()) return
        val text = lines.joinToString("\n", postfix = "\n")
        lines.clear()
        print(text)
        System.out.flush()
        outFile?.let { File(it).appendText(text) }
    }

    /** Median and best of the rounds, in ns/op, and the bytes the calling thread allocated per op. */
    fun micro(name: String, rounds: Int = this.rounds, warmup: Int = this.warmup, block: () -> Any?) {
        if (!selected(name)) return
        // On a thread of its own, like the workers of [scale], so the numbers of the two can be read together.
        val failure = AtomicReference<Throwable>()
        val thread = Thread({
            try {
                measure(name, rounds, warmup, block)
            } catch (e: Throwable) {
                failure.set(e)
            }
        }, "bench-micro")
        thread.start()
        thread.join()
        failure.get()?.let { throw IllegalStateException("benchmark $name failed", it) }
    }

    private fun measure(name: String, rounds: Int, warmup: Int, block: () -> Any?) {
        // Prime once outside calibration so cold classloading or an initial cache fill does not freeze `perRound` at 1.
        microSink.setOpaque(block())
        var n = 1L
        var perOp: Double
        while (true) {
            val t = System.nanoTime()
            var i = 0L
            while (i < n) {
                microSink.setOpaque(block())
                i++
            }
            val elapsed = System.nanoTime() - t
            perOp = maxOf(1L, elapsed).toDouble() / n
            if (elapsed > roundNanos / 10 || n >= 1L shl 28) break
            n *= 2
        }
        var perRound = maxOf(1L, (roundNanos / perOp).toLong()).coerceAtMost(1L shl 28)
        for (round in 0 until warmup) {
            val t = System.nanoTime()
            var i = 0L
            while (i < perRound) {
                microSink.setOpaque(block())
                i++
            }
            val elapsed = System.nanoTime() - t
            // Re-adapt during warmup so JIT tier-up from interpreter to C2 still fills each measurement round.
            if (elapsed > 0L) {
                val target = ((perRound.toDouble() * roundNanos) / elapsed).toLong()
                perRound = target.coerceIn(1L, 1L shl 28)
            }
        }
        val samples = DoubleArray(rounds)
        val bytesBefore = mx.currentThreadAllocatedBytes
        for (round in 0 until rounds) {
            val t = System.nanoTime()
            var i = 0L
            while (i < perRound) {
                microSink.setOpaque(block())
                i++
            }
            samples[round] = (System.nanoTime() - t).toDouble() / perRound
        }
        val bytes = (mx.currentThreadAllocatedBytes - bytesBefore).toDouble() / (perRound * rounds)
        samples.sort()
        lines.add("%-52s %14.1f %14.1f %12.0f".format(name, samples[rounds / 2], samples[0], bytes))
    }

    /**
     * Runs `setup(worker)` once on each of `threads` worker threads, which gives each its own state and the operation it
     * repeats, and reports operations per second over all of them, the time one thread takes per op, and bytes allocated per op.
     * [background], if given, loops on one more thread that is not counted. [prepare] runs before the workers start.
     */
    fun scale(
        name: String,
        threads: IntArray,
        background: (() -> Any?)? = null,
        prepare: () -> Unit = {},
        setup: (Int) -> () -> Any?,
    ) {
        if (!selected(name)) return
        var base = 0.0
        var baseThreads = 0
        for (count in threads) {
            require(count > 0) { "thread count must be positive, got $count" }
            prepare()
            val [rate, bytes] = load(count, background, setup)
            if (base == 0.0 && rate > 0.0) {
                base = rate
                baseThreads = count
            }
            val usPerOp = if (rate > 0.0) 1e6 * count / rate else Double.POSITIVE_INFINITY
            val speedup = if (base > 0.0) rate / base else 0.0
            val efficiency = if (baseThreads > 0) speedup / (count.toDouble() / baseThreads) * 100 else 0.0
            lines.add(
                "%-46s %3d  %13.0f  %12.2f  %10.0f  %6.2fx  %4.0f%%".format(
                    name, count, rate, usPerOp, bytes, speedup, efficiency,
                ),
            )
        }
    }

    private fun load(count: Int, background: (() -> Any?)?, setup: (Int) -> () -> Any?): Pair<Double, Double> {
        val counts = AtomicLongArray(count * 16)
        val sinks = AtomicReferenceArray<Any?>(count * 16)
        val ids = LongArray(count)
        val stop = AtomicBoolean()
        val failure = AtomicReference<Throwable>()
        val ready = CountDownLatch(count)
        val pool = ArrayList<Thread>(count + if (background != null) 1 else 0)
        for (worker in 0 until count) {
            pool.add(
                Thread({
                    try {
                        val op = setup(worker)
                        ids[worker] = Thread.currentThread().threadId()
                        ready.countDown()
                        val slot = worker * 16
                        var done = 0L
                        while (!stop.get()) {
                            sinks.setOpaque(slot, op())
                            counts.setOpaque(slot, ++done)
                        }
                    } catch (e: Throwable) {
                        failure.compareAndSet(null, e)
                        ready.countDown()
                    }
                }, "bench-$worker").also {
                    it.isDaemon = true
                    it.start()
                },
            )
        }
        background?.let { loop ->
            val bgSink = AtomicReference<Any?>()
            pool.add(
                Thread({
                    try {
                        while (!stop.get()) bgSink.setOpaque(loop())
                    } catch (e: Throwable) {
                        failure.compareAndSet(null, e)
                    }
                }, "bench-background").also {
                    it.isDaemon = true
                    it.start()
                },
            )
        }
        ready.await()
        try {
            failure.get()?.let { throw IllegalStateException("a benchmark worker failed during setup", it) }
            Thread.sleep(loadWarmupMs)
            val rates = DoubleArray(loadRounds)
            val perOp = DoubleArray(loadRounds)
            for (round in 0 until loadRounds) {
                failure.get()?.let { throw IllegalStateException("a benchmark worker failed", it) }
                val t0 = System.nanoTime()
                val done0 = (0 until count).sumOf { counts.getOpaque(it * 16) }
                val bytes0 = mx.getThreadAllocatedBytes(ids).sumOf { it.coerceAtLeast(0L) }
                Thread.sleep(loadRoundMs)
                val t1 = System.nanoTime()
                val done1 = (0 until count).sumOf { counts.getOpaque(it * 16) }
                val bytes1 = mx.getThreadAllocatedBytes(ids).sumOf { it.coerceAtLeast(0L) }
                val ops = maxOf(0L, done1 - done0)
                rates[round] = ops / ((t1 - t0) / 1e9)
                perOp[round] = maxOf(0L, bytes1 - bytes0).toDouble() / maxOf(1L, ops)
            }
            failure.get()?.let { throw IllegalStateException("a benchmark worker failed", it) }
            rates.sort()
            perOp.sort()
            return rates[loadRounds / 2] to perOp[loadRounds / 2]
        } finally {
            stop.set(true)
            pool.forEach { it.join(5000) }
        }
    }

    fun loadHeader() = "%-46s %3s  %13s  %12s  %10s  %7s  %5s".format("name", "thr", "ops/s", "us/op/thread", "B/op", "speedup", "eff")

    fun microHeader() = "%-52s %14s %14s %12s".format("name", "median ns/op", "best ns/op", "B/op")
}

/** Inputs shared by the benchmarks. */
object Fixtures {
    val dummyPlayer: Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player

    val noopHost: Host = object : Host {
        override fun run(actions: List<Action>, ctx: Context) = Unit
        override fun runLater(player: Player, ticks: Long, task: () -> Unit) = Unit
        override fun console(command: String) = Unit
        override fun open(player: Player, menu: String, args: List<String>) = Unit
        override fun close(player: Player) = Unit
        override fun refresh(player: Player) = Unit
        override fun page(player: Player, relative: Boolean, value: Int) = Unit
    }

    fun elements(count: Int): List<Map<String, String>> =
        (0 until count).map { mapOf("name" to "Item-${(it * 7919) % count}", "price" to ((it * 31) % 1000).toString(), "owner" to "player$it") }

    fun bigMenu(items: Int): Menu = Menu(
        title = "&8Shop &7{page}",
        size = 54,
        commands = ["shop"],
        items = (0 until items).associate {
            "item$it" to Item(
                material = "diamond_pickaxe",
                slot = it % 54,
                name = "&aItem $it",
                lore = ["&7Line one {player}", "&7Line two"],
                enchants = mapOf("sharpness" to 2),
                view = Gate([Check(Conditions.Permission("shop.view.$it"))]),
                click = Clicks(left = Handler([Actions.Player("shop buy $it"), Actions.Close])),
            )
        },
    )

    /** Runs [block] with PlaceholderAPI and util's player placeholders replaced by plain string replacement, then puts them back. */
    fun <T> withStubbedPlaceholders(block: () -> T): T {
        val resolver = Placeholders.resolver
        val playerResolver = Placeholders.playerResolver
        Placeholders.resolver = { _, text ->
            text.replace("%server_online%", "142")
                .replace("%vault_eco_balance%", "1,204.50")
                .replace("%vault_rank%", "Member")
                .replace("%playtime_total%", "12h 30m")
                .replace("%player_ping%", "34")
                .replace("%server_tps%", "20.0")
        }
        Placeholders.playerResolver = { _, text -> text.replace("{player_name}", "Alex") }
        try {
            return block()
        } finally {
            Placeholders.resolver = resolver
            Placeholders.playerResolver = playerResolver
        }
    }
}
