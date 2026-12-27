package app.lumi.library

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

/** The four corners of a panel, in dp, from the top left of its row. A panel may reach a little past its row. */
class Quad(val topLeft: Offset, val topRight: Offset, val bottomRight: Offset, val bottomLeft: Offset) {
    private val xs = listOf(topLeft.x, topRight.x, bottomRight.x, bottomLeft.x)
    private val ys = listOf(topLeft.y, topRight.y, bottomRight.y, bottomLeft.y)
    val x = xs.min()
    val y = ys.min()
    val width = xs.max() - x
    val height = ys.max() - y
    private val from = Offset(x, y)

    /** The same corners, from the top left of the panel itself. */
    val local: List<Offset> get() = listOf(topLeft - from, topRight - from, bottomRight - from, bottomLeft - from)
}

/**
 * One row of the page.
 *
 * @param skew how much lower the bottom edge is on the left than in the middle
 * @param lean how far the cuts between panels lean
 * @param cut where the one cut in a row of two is, from 0 to 1
 */
class RowSpec(val height: Float, val panels: Int, val skew: Float, val lean: Float = 0f, val cut: Float? = null)

/** Cuts a page into panels: every row starts along the slanted line where the last one ended. */
fun cutPage(width: Float, rows: List<RowSpec>, gutter: Float = 7f): List<List<Quad>> {
    var left = 0f
    var right = 0f
    return rows.map { row ->
        val lowLeft = row.height + row.skew
        val lowRight = row.height - row.skew
        fun top(x: Float) = left + (right - left) * x / width
        fun low(x: Float) = lowLeft + (lowRight - lowLeft) * x / width
        // Each cut has a place at the top of the row and one at the bottom.
        val cuts = buildList {
            add(0f to 0f)
            for (i in 1 until row.panels) {
                val at = width * (row.cut ?: (i.toFloat() / row.panels))
                val lean = if (i % 2 == 1) row.lean else -row.lean
                add(at + lean to at - lean)
            }
            add(width to width)
        }
        val quads = List(row.panels) { i ->
            val (a, b) = cuts[i] to cuts[i + 1]
            val l = if (i > 0) gutter / 2 else 0f
            val r = if (i < row.panels - 1) gutter / 2 else 0f
            Quad(
                Offset(a.first + l, top(a.first)), Offset(b.first - r, top(b.first)),
                Offset(b.second - r, low(b.second) - gutter), Offset(a.second + l, low(a.second) - gutter),
            )
        }
        left = lowLeft - row.height
        right = lowRight - row.height
        quads
    }
}

/** How a panel shows its series. */
enum class PanelKind { Hero, Pair, Wide, Ink }

class PanelSpec<T>(val item: T, val kind: PanelKind, val quad: Quad, val bubbleLeft: Boolean = false)

class PageRow<T>(val height: Float, val panels: List<PanelSpec<T>>)

/** The whole library: the panels with something to read, and the ones that are caught up. [lit] is empty when everything is read. */
class LibraryPage<T>(val lit: List<PageRow<T>>, val ink: List<PageRow<T>>) {
    /** How far the last row of [lit] hangs below its own height. */
    var overhang = 0f
        internal set
}

/**
 * @param items most recently read first
 * @param tall height of the space above the tab bar
 */
fun <T> layOutLibrary(items: List<T>, width: Float, tall: Float, unread: (T) -> Int, fresh: (T) -> Int, begun: (T) -> Boolean): LibraryPage<T> {
    if (items.isEmpty()) return LibraryPage(emptyList(), emptyList())
    val some = items.filter { unread(it) > 0 }
    val hero = some.find(begun) ?: some.firstOrNull()
    val rest = some.filter { it !== hero }.sortedByDescending { fresh(it) > 0 }
    val done = items.filter { unread(it) == 0 }

    val specs = mutableListOf<RowSpec>()
    val kinds = mutableListOf<List<Pair<T, PanelKind>>>()
    if (hero != null) {
        specs += RowSpec((tall * .58f).coerceIn(430f, 500f), 1, 22f)
        kinds += listOf(hero to PanelKind.Hero)
    }
    var i = 0
    var k = 0
    while (i < rest.size) {
        if (k % 2 == 0 && rest.size - i >= 2) {
            val odd = k % 4 != 0
            specs += RowSpec(262f, 2, if (odd) 14f else -14f, if (odd) -16f else 16f, if (odd) .46f else .54f)
            kinds += listOf(rest[i] to PanelKind.Pair, rest[i + 1] to PanelKind.Pair)
            i += 2
        } else {
            specs += RowSpec(206f, 1, if (k % 4 == 1) 12f else -12f)
            kinds += listOf(rest[i] to PanelKind.Wide)
            i++
        }
        k++
    }
    val lit = cutPage(width, specs).mapIndexed { r, quads ->
        PageRow(specs[r].height, quads.mapIndexed { p, q ->
            val (item, kind) = kinds[r][p]
            PanelSpec(item, kind, q, bubbleLeft = kind == PanelKind.Wide || r == 1 && p == 0)
        })
    }

    val inkSpecs = buildList {
        var left = done.size
        var q = 0
        while (left > 0) {
            val n = if (left == 4 || left == 2) 2 else minOf(3, left)
            left -= n
            add(RowSpec(if (n == 1) 150f else if (n == 2) 190f else 214f, n, if (left == 0) 0f else if (q % 2 == 1) -9f else 9f, if (q % 2 == 1) -9f else 9f))
            q++
        }
    }
    var next = 0
    val ink = cutPage(width, inkSpecs).mapIndexed { r, quads -> PageRow(inkSpecs[r].height, quads.map { PanelSpec(done[next++], PanelKind.Ink, it) }) }
    return LibraryPage(lit, ink).also { it.overhang = abs(specs.lastOrNull()?.skew ?: 0f) }
}

/** How far the cuts between the places at the end of the library lean. */
internal const val PLACE_LEAN = 13f

/** The panels at the end of the library, all from the same top left corner, and how high they are together. */
internal class PlaceLayout(val height: Float, val quads: List<Quad>)

/** Panels for [places] places. Two are side by side, four are two by two, and with three the first one is as tall as the other two together. */
internal fun layOutPlaces(places: Int, width: Float): PlaceLayout {
    val half = 214f
    fun pair(skew: Float, cut: Float = .52f) = RowSpec(half, 2, skew, PLACE_LEAN, cut)
    if (places == 3) return PlaceLayout(half * 2, threePlaces(width, half * 2))
    val rows = when (places) {
        0 -> emptyList()
        1 -> listOf(RowSpec(176f, 1, 0f))
        2 -> listOf(pair(0f))
        else -> listOf(pair(-9f), pair(0f, .48f))
    }
    var y = 0f
    val quads = cutPage(width, rows).flatMapIndexed { r, row -> row.map { it.down(y) }.also { y += rows[r].height } }
    return PlaceLayout(y, quads)
}

private fun Quad.down(y: Float) = Offset(0f, y).let { Quad(topLeft + it, topRight + it, bottomRight + it, bottomLeft + it) }

/** A tall panel on the left, and two on the right with a slanted cut between them. */
private fun threePlaces(width: Float, height: Float, gutter: Float = 7f): List<Quad> {
    val end = height - gutter
    fun cut(y: Float) = width / 2 + PLACE_LEAN - 2 * PLACE_LEAN * y / end
    fun left(y: Float) = Offset(cut(y) - gutter / 2, y)
    fun right(y: Float) = Offset(cut(y) + gutter / 2, y)
    val (high, low) = height / 2 - 9f to height / 2 + 9f
    return listOf(
        Quad(Offset(0f, 0f), left(0f), left(end), Offset(0f, end)),
        Quad(right(0f), Offset(width, 0f), Offset(width, low - gutter), right(high - gutter)),
        Quad(right(high), Offset(width, low), Offset(width, end), right(end)),
    )
}

/** Suggestions take the place of the panels with something to read, and are cut the same way. */
fun layOutIdeas(ideas: List<Idea>, width: Float, tall: Float): LibraryPage<Idea> = layOutLibrary(ideas, width, tall, { 1 }, { 0 }, { false })
