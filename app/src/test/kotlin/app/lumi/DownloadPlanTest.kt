package app.lumi

import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.LumiSettings
import app.lumi.data.Series
import app.lumi.data.ahead
import app.lumi.downloads.Connection
import app.lumi.downloads.line
import app.lumi.ui.Screen
import app.lumi.updates.alertFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadPlanTest {
    private fun chapter(n: Int, number: Float = n.toFloat(), progress: Float = 0f, name: String = "Chapter $n", state: DownloadState = DownloadState.None) =
        Chapter(id = n.toLong(), seriesId = 1, url = "$n/$number", name = name, number = number, position = n, progress = progress, download = state)

    private val ten = (1..10).map { chapter(it) }
    private val series = Series(id = 7, sourceId = 1, url = "a", title = "Salt Oath")

    @Test fun theNextFiveFromTheStart() {
        val plan = ahead(ten, null, 5)
        assertNull(plan.current)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), plan.next.map { it.id })
    }

    @Test fun aHalfReadChapterComesOnTop() {
        val plan = ahead(listOf(chapter(4, progress = .5f)) + ten.drop(4), 4, 5)
        assertEquals(4L, plan.current?.id)
        assertEquals(listOf(5L, 6L, 7L, 8L, 9L), plan.next.map { it.id })
    }

    @Test fun skippedChaptersDontCount() = assertEquals(listOf(8L, 9L, 10L), ahead(ten, 8, 5).next.map { it.id })

    @Test fun twoVersionsOfAChapterCountOnce() {
        val plan = ahead(listOf(chapter(1), chapter(2), chapter(3, number = 2f), chapter(4)), null, 5)
        assertEquals(listOf(1L, 2L, 4L), plan.next.map { it.id })
    }

    @Test fun nothingLeftToRead() = assertEquals(emptyList<Chapter>(), ahead(emptyList(), 10, 5).all)

    @Test fun whatTheDownloadsPageSays() {
        val s = LumiSettings()
        fun five(ready: Int, rest: DownloadState = DownloadState.Queued) = (1..5).map { chapter(it, state = if (it <= ready) DownloadState.Done else rest) }
        assertEquals("All 5 ready", line(five(5), true, s, Connection.WiFi, null))
        assertEquals("The last 2 are ready", line(five(5).take(2), true, s, Connection.None, null))
        assertEquals("The last chapter is ready", line(five(5).take(1), true, s, Connection.None, null))
        assertEquals("2 of 5 ready", line(five(2), true, s, Connection.WiFi, null))
        assertEquals("Paused, 2 of 5 ready", line(five(2), true, s.copy(downloadsPaused = true), Connection.WiFi, null))
        assertEquals("Waiting for Wi-Fi, 2 of 5 ready", line(five(2), true, s, Connection.Metered, null))
        assertEquals("2 of 5 ready", line(five(2), true, s.copy(wifiOnly = false), Connection.Metered, null))
        assertEquals("Waiting for internet, 2 of 5 ready", line(five(2, DownloadState.Failed), true, s, Connection.None, "The site has a problem."))
        assertEquals("2 of 5 ready. The rest didn't load", line(five(2, DownloadState.Failed), true, s, Connection.WiFi, null))
        assertEquals("Its source is off, so nothing new will load", line(five(2), false, s, Connection.WiFi, null))
    }

    @Test fun whatAlertsSay() {
        fun text(vararg c: Chapter) = alertFor(series, c.toList(), c.size).text
        assertEquals("Chapter 57 is out: The gate", text(chapter(57, name = "Chapter 57: The gate")))
        assertEquals("Chapter 57 is out", text(chapter(57)))
        assertEquals("Chapters 56 and 57 are out", text(chapter(57), chapter(56)))
        assertEquals("Chapters 55 to 57 are out", text(chapter(55), chapter(56), chapter(57)))
        assertEquals("Chapter 57 is out", text(chapter(57), chapter(58, number = 57f, name = "Chapter 57")))
        assertEquals("2 new chapters", text(chapter(57, number = -1f, name = "Bonus"), chapter(58, number = -1f, name = "Bonus 2")))
        assertEquals("Bonus is out", text(chapter(57, number = -1f, name = "Bonus")))
    }

    @Test fun alertsOpenTheNewChapterOnlyWhenCaughtUp() {
        val new = listOf(chapter(57))
        assertEquals(Screen.Reader(57), alertFor(series, new, unread = 1).opens)
        assertEquals(Screen.Series(7), alertFor(series, new, unread = 4).opens)
        // Two translations of the new one, and an older one that isn't read yet.
        assertEquals(Screen.Series(7), alertFor(series, new + chapter(58, number = 57f), unread = 2).opens)
    }
}
