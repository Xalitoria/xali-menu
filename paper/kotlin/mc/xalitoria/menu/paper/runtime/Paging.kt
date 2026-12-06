package mc.xalitoria.menu.paper.runtime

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
        "page" to (page + 1).toString(),
        "pages" to pages.toString(),
        "total" to total.toString(),
        "page_next" to (minOf(page + 1, pages - 1) + 1).toString(),
        "page_prev" to (maxOf(page - 1, 0) + 1).toString(),
    )
}

private class SortKey(val element: Map<String, String>, val raw: String, val num: java.math.BigDecimal?)

/**
 * [elements] ordered by the value called [field]: as numbers where both are numbers, otherwise as text without regard to
 * case, and an element without the value after those that have it. Elements that compare equal keep their order.
 */
fun sortElements(elements: List<Map<String, String>>, field: String?, descending: Boolean): List<Map<String, String>> {
    if (field == null || elements.size <= 1) return elements
    val present = ArrayList<SortKey>(elements.size)
    var missing: ArrayList<Map<String, String>>? = null
    for (el in elements) {
        val raw = el[field]
        if (raw != null) {
            present.add(SortKey(el, raw, raw.toBigDecimalOrNull()))
        } else {
            (missing ?: ArrayList<Map<String, String>>().also { missing = it }).add(el)
        }
    }
    if (present.size > 1) {
        present.sortWith { a, b ->
            // Keep numbers and non-numbers partitioned so mixed lists satisfy strict weak ordering (TimSort transitivity).
            val cmp = when {
                a.num != null && b.num != null -> a.num.compareTo(b.num)
                a.num != null -> -1
                b.num != null -> 1
                else -> a.raw.compareTo(b.raw, ignoreCase = true)
            }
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
    val sorted = sortElements(filtered, sort, descending)
    val state = PageState(sorted.size, slots.size, requested)
    if (sorted.isEmpty() || slots.isEmpty()) return PageLayout(state, emptyList(), sorted.isEmpty())
    val from = state.from
    val count = minOf(slots.size, sorted.size - from)
    val placed = ArrayList<Pair<Int, Map<String, String>>>(count)
    for (i in 0 until count) {
        val idx = from + i
        val element = sorted[idx] + ("index" to (idx + 1).toString())
        placed.add(slots[i] to element)
    }
    return PageLayout(state, placed, false)
}
