package app.lumi

import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.novels.BookSize
import app.lumi.novels.ShelfPlaces
import app.lumi.novels.onShelf
import app.lumi.novels.spineOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ShelfTest {
    private fun card(id: Long, unread: Int = 5, fresh: Int = 0, begun: Boolean = true, read: Long = id, total: Int = 500) =
        SeriesCard(Series(id = id, sourceId = 9, url = "$id", title = "Novel $id", novel = true, lastReadAt = read), unread, fresh, total, begun)

    @Test fun whatIsBeingReadStandsInFront() {
        val shelf = listOf(card(1), card(2, begun = false), card(3, unread = 0), card(4, fresh = 2, read = 0), card(5, begun = false, read = 99)).onShelf()
        assertEquals(listOf(1L, 4L, 5L, 2L, 3L), shelf.map { it.series.id })
        assertEquals(listOf(7L), listOf(card(7, unread = 0)).onShelf().map { it.series.id })
    }

    @Test fun booksNeverOverlapOrJump() {
        for (n in listOf(1, 2, 5, 30)) for (width in listOf(320f, 411f, 700f)) {
            val sizes = (1..n).map { BookSize(card(it.toLong(), total = it * 100), 360f) }
            var before: ShelfPlaces? = null
            var at = 0f
            while (at <= n - 1) {
                val now = ShelfPlaces(sizes, at, width)
                for (i in 1 until n) assertEquals(now.lefts[i - 1] + now.widths[i - 1] + 4, now.lefts[i], .01f)
                val front = at.toInt()
                if (at - front < .01f) assertTrue("the open book is on screen", now.lefts[front] >= 17.9f && now.lefts[front] + now.widths[front] <= width)
                before?.let { b -> for (i in 0 until n) assertTrue("moves smoothly at $at", abs(b.lefts[i] - now.lefts[i]) < 14f) }
                before = now
                at += .05f
            }
        }
    }

    @Test fun aSpineTakesTheColourOfItsCover() {
        val red = 0xFFB03020.toInt()
        val grey = 0xFFE8E8E8.toInt()
        val found = spineOf(IntArray(100) { if (it < 40) red else grey })!!
        assertTrue(found.red > .6f && found.blue < .2f)
        assertTrue(spineOf(IntArray(100) { 0xFF101010.toInt() })!!.red < .1f)
    }
}
