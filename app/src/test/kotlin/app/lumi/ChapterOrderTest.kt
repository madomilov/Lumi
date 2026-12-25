package app.lumi

import app.lumi.data.Chapter
import app.lumi.data.after
import app.lumi.data.before
import app.lumi.data.daysBetween
import app.lumi.data.nextUp
import app.lumi.data.rhythm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterOrderTest {
    private val day = 24 * 3_600_000L

    private fun chapter(id: Long, number: Float, read: Boolean = false, day: Long = 0, progress: Float = 0f) =
        Chapter(id = id, seriesId = 1, url = "$id", name = "Chapter $number", number = number, read = read, uploadedAt = day * this.day, progress = progress)

    @Test fun `next skips another version of the same chapter`() {
        val all = listOf(chapter(1, 1f), chapter(2, 2f), chapter(3, 2f), chapter(4, 3f))
        assertEquals(4L, all.after(all[1])?.id)
        assertEquals(1L, all.before(all[2])?.id)
        assertNull(all.after(all[3]))
        assertNull(all.before(all[0]))
    }

    @Test fun `chapters without a number still follow each other`() {
        val all = listOf(chapter(1, -1f), chapter(2, -1f))
        assertEquals(2L, all.after(all[0])?.id)
    }

    @Test fun `continue goes on from the furthest place`() {
        assertEquals(3L, listOf(chapter(1, 1f), chapter(2, 2f, read = true), chapter(3, 3f)).nextUp()?.id)
        assertEquals(2L, listOf(chapter(1, 1f), chapter(2, 2f, progress = .4f), chapter(3, 3f)).nextUp()?.id)
        assertNull(listOf(chapter(1, 1f, read = true)).nextUp())
    }

    @Test fun `release rhythm is the usual gap, not the average`() {
        val weekly = listOf(100L, 107, 114, 121, 180, 187, 194).mapIndexed { i, d -> chapter(i + 1L, i + 1f, day = d) }
        assertEquals(7, weekly.daysBetween())
        assertEquals("New chapter about every 7 days", weekly.rhythm())
    }

    @Test fun `no rhythm without enough dates`() {
        assertNull(List(10) { chapter(it + 1L, it + 1f) }.daysBetween())
        // Everything uploaded on the same day says nothing.
        assertNull(List(10) { chapter(it + 1L, it + 1f, day = 50) }.daysBetween())
    }
}
