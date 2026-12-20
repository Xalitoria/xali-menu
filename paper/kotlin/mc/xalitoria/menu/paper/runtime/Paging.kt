package mc.xalitoria.menu.paper.runtime

import java.math.BigDecimal
import java.util.Arrays

/** Which page is shown, of how many, for [total] elements listed [perPage] at a time. Pages are counted from 0 here. */
data class PageState(val total: Int, val perPage: Int, val requested: Int) {
    /** There is always one page, even if it is empty. */
    val pages: Int = if (perPage <= 0) 1 else maxOf(1, (total + perPage - 1) / perPage)

    /** [requested], or the nearest page there is: the list may have got shorter since it was asked for. */
    val page: Int = requested.coerceIn(0, pages - 1)

    /** The elements of the page are those from [from] on, as many as fit. */
    val from: Int get() = page * perPage

    /** The values of the page for text: pages are numbered from 1 there. */
    fun values(): Map<String, String> = mapOf(
        "page"      to (page + 1).toString(),
        "pages"     to pages.toString(),
        "total"     to total.toString(),
        "page_next" to (minOf(page + 1, pages - 1) + 1).toString(),
        "page_prev" to (maxOf(page - 1, 0) + 1).toString(),
    )
}

private const val KIND_TEXT: Byte = 0
private const val KIND_LONG: Byte = 1
private const val KIND_DECIMAL: Byte = 2

/**
 * Sort key with a zero-allocation `Long` fast path for plain integers (up to 18 significant digits), falling back to
 * [BigDecimal] only for decimals, scientific notation, or very large integers, and preserving [order] for stable ties.
 */
private class SortKey(
    var element: Map<String, String>,
    var raw: String,
    var order: Int,
    var kind: Byte = KIND_TEXT,
    var longVal: Long = 0L,
    var num: BigDecimal? = null,
) {
    fun set(element: Map<String, String>, raw: String, order: Int) {
        this.element = element
        this.raw = raw
        this.order = order
        this.num = null
        val len = raw.length
        if (len == 0) {
            this.kind = KIND_TEXT
            return
        }
        var i = 0
        val negative = when (raw[0]) {
            '-' -> {
                i = 1
                true
            }
            '+' -> {
                i = 1
                false
            }
            '.' -> {
                parseDecimal(raw)
                return
            }
            in '0'..'9' -> false
            else -> {
                this.kind = KIND_TEXT
                return
            }
        }
        if (i == len) {
            this.kind = KIND_TEXT
            return
        }
        var hadDigit = false
        while (i < len && raw[i] == '0') {
            hadDigit = true
            i++
        }
        var value = 0L
        var sigDigits = 0
        while (i < len) {
            val c = raw[i]
            if (c in '0'..'9') {
                hadDigit = true
                sigDigits++
                if (sigDigits > 18) {
                    parseDecimal(raw)
                    return
                }
                value = value * 10L + (c - '0')
                i++
            } else if (c == '.' || c == 'e' || c == 'E') {
                parseDecimal(raw)
                return
            } else {
                this.kind = KIND_TEXT
                return
            }
        }
        if (!hadDigit) {
            this.kind = KIND_TEXT
            return
        }
        this.kind = KIND_LONG
        this.longVal = if (negative) -value else value
    }

    fun copy(): SortKey = SortKey(element, raw, order, kind, longVal, num)

    fun copyFrom(other: SortKey) {
        element = other.element
        raw = other.raw
        order = other.order
        kind = other.kind
        longVal = other.longVal
        num = other.num
    }

    private fun parseDecimal(raw: String) {
        val parsed = raw.toBigDecimalOrNull()
        if (parsed != null) {
            this.kind = KIND_DECIMAL
            this.num = parsed
        } else {
            this.kind = KIND_TEXT
        }
    }
}

private fun compareValues(a: SortKey, b: SortKey): Int = when {
    a.kind == KIND_LONG && b.kind == KIND_LONG -> a.longVal.compareTo(b.longVal)
    a.kind == KIND_DECIMAL && b.kind == KIND_DECIMAL -> a.num!!.compareTo(b.num!!)
    a.kind == KIND_LONG && b.kind == KIND_DECIMAL -> BigDecimal.valueOf(a.longVal).compareTo(b.num!!)
    a.kind == KIND_DECIMAL && b.kind == KIND_LONG -> a.num!!.compareTo(BigDecimal.valueOf(b.longVal))
    a.kind != KIND_TEXT -> -1
    b.kind != KIND_TEXT -> 1
    else -> a.raw.compareTo(b.raw, ignoreCase = true)
}

private fun compareOrdered(a: SortKey, b: SortKey, descending: Boolean): Int {
    val raw = compareValues(a, b)
    val ordered = if (descending) -raw else raw
    return if (ordered != 0) ordered else a.order.compareTo(b.order)
}

/**
 * [elements] ordered by the value called [field]: as numbers where both are numbers, otherwise as text without regard to
 * case, and an element without the value after those that have it. Elements that compare equal keep their order.
 */
fun sortElements(elements: List<Map<String, String>>, field: String?, descending: Boolean): List<Map<String, String>> {
    if (field == null || elements.size <= 1) return elements
    val present = ArrayList<SortKey>(elements.size)
    var missing: ArrayList<Map<String, String>>? = null
    for (i in elements.indices) {
        val el = elements[i]
        val raw = el[field]
        if (raw != null) {
            present.add(SortKey(el, raw, i).also { it.set(el, raw, i) })
        } else {
            (missing ?: ArrayList<Map<String, String>>().also { missing = it }).add(el)
        }
    }
    if (present.size > 1) {
        present.sortWith { a, b ->
            // Keep numbers and non-numbers partitioned so mixed lists satisfy strict weak ordering (TimSort transitivity).
            val cmp = compareValues(a, b)
            if (descending) -cmp else cmp
        }
    }
    val out = ArrayList<Map<String, String>>(elements.size)
    for (entry in present) out.add(entry.element)
    missing?.let { out.addAll(it) }
    return out
}

/** Gives each element its place in the list, from 1, as `index`. */
fun numbered(elements: List<Map<String, String>>): List<Map<String, String>> =
    elements.mapIndexed { i, element -> element + ("index" to (i + 1).toString()) }

/** The elements of one page: the nth goes into the nth slot, and [state] says which page it is. */
class PageLayout(val state: PageState, val placed: List<Pair<Int, Map<String, String>>>, val empty: Boolean)

/**
 * Lays [listed] out over the [slots] of a paged menu: the ones [listable] turns away are dropped, then sorted,
 * and only the visible slice is numbered, so every page but the last is full. [requested] is the page asked for, from 0.
 */
fun layoutPage(
    listed: List<Map<String, String>>,
    slots: List<Int>,
    sort: String?,
    descending: Boolean,
    requested: Int,
    listable: ((Map<String, String>) -> Boolean)?,
): PageLayout {
    val filtered = if (listable == null) listed else listed.filter(listable)
    val state = PageState(filtered.size, slots.size, requested)
    if (filtered.isEmpty() || slots.isEmpty()) return PageLayout(state, [], filtered.isEmpty())
    val from = state.from
    val count = minOf(slots.size, filtered.size - from)
    if (sort == null || filtered.size <= 1) {
        val placed = ArrayList<Pair<Int, Map<String, String>>>(count)
        for (i in 0 until count) {
            val idx = from + i
            placed.add(slots[i] to (filtered[idx] + ("index" to (idx + 1).toString())))
        }
        return PageLayout(state, placed, false)
    }
    val to = from + count
    // When only a small prefix is needed (most page views on large catalogs), select the top `to` elements via a
    // stability-preserving max-heap in O(N log to) time and O(to) memory instead of sorting all N elements.
    if (to * 8 < filtered.size) {
        return layoutTopSlice(filtered, slots, sort, descending, state, from, count, to)
    }
    val sorted = sortElements(filtered, sort, descending)
    val placed = ArrayList<Pair<Int, Map<String, String>>>(count)
    for (i in 0 until count) {
        val idx = from + i
        placed.add(slots[i] to (sorted[idx] + ("index" to (idx + 1).toString())))
    }
    return PageLayout(state, placed, false)
}

private fun layoutTopSlice(
    filtered: List<Map<String, String>>,
    slots: List<Int>,
    field: String,
    descending: Boolean,
    state: PageState,
    from: Int,
    count: Int,
    to: Int,
): PageLayout {
    val heap = arrayOfNulls<SortKey>(to)
    var heapSize = 0
    var presentCount = 0
    var missing: ArrayList<Map<String, String>>? = null
    val probe = SortKey(emptyMap(), "", 0)

    for (i in filtered.indices) {
        val el = filtered[i]
        val raw = el[field]
        if (raw == null) {
            val list = missing ?: ArrayList<Map<String, String>>().also { missing = it }
            if (list.size < to) list.add(el)
            continue
        }
        presentCount++
        probe.set(el, raw, i)
        if (heapSize < to) {
            heap[heapSize] = probe.copy()
            var idx = heapSize++
            while (idx > 0) {
                val parent = (idx - 1) ushr 1
                if (compareOrdered(heap[idx]!!, heap[parent]!!, descending) <= 0) break
                val tmp = heap[idx]
                heap[idx] = heap[parent]
                heap[parent] = tmp
                idx = parent
            }
        } else if (compareOrdered(probe, heap[0]!!, descending) < 0) {
            heap[0]!!.copyFrom(probe)
            var idx = 0
            val half = heapSize ushr 1
            while (idx < half) {
                var child = (idx shl 1) + 1
                val right = child + 1
                if (right < heapSize && compareOrdered(heap[right]!!, heap[child]!!, descending) > 0) child = right
                if (compareOrdered(heap[child]!!, heap[idx]!!, descending) <= 0) break
                val tmp = heap[idx]
                heap[idx] = heap[child]
                heap[child] = tmp
                idx = child
            }
        }
    }

    if (from < presentCount && heapSize > 1) {
        Arrays.sort(heap, 0, heapSize) { a, b -> compareOrdered(a!!, b!!, descending) }
    }
    val placed = ArrayList<Pair<Int, Map<String, String>>>(count)
    for (i in 0 until count) {
        val idx = from + i
        val element = if (idx < presentCount) heap[idx]!!.element else missing!![idx - presentCount]
        placed.add(slots[i] to (element + ("index" to (idx + 1).toString())))
    }
    return PageLayout(state, placed, false)
}
