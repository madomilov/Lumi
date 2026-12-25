package app.lumi

import app.lumi.data.Chapter
import app.lumi.data.ago
import app.lumi.data.nextUp
import app.lumi.data.title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class WordsTest {
    private fun chapter(name: String, number: Float) = Chapter(seriesId = 1, url = name, name = name, number = number)

    @Test fun titlesLoseTheirNumber() {
        assertEquals("Cold noodles", chapter("Chapter 56: Cold noodles", 56f).title)
        assertEquals("Cold noodles", chapter("Ch. 056 - Cold noodles", 56f).title)
        assertEquals("Cold noodles", chapter("Vol.3 Ch.56 Cold noodles", 56f).title)
        assertEquals("The end", chapter("Episode 10.5 – The end", 10.5f).title)
        assertEquals("Chapter 56", chapter("Chapter 56", 56f).title)
        assertEquals("Chapter 56", chapter("56", 56f).title)
    }

    @Test fun titlesKeepEverythingElse() {
        assertEquals("Prologue", chapter("Prologue", -1f).title)
        assertEquals("7 days left", chapter("Chapter 3: 7 days left", 3f).title)
        assertEquals("Chapter 56.5: Extra", chapter("Chapter 56.5: Extra", 56f).title)
        assertEquals("The 3 bridges", chapter("The 3 bridges", 3f).title)
    }

    @Test fun datesReadNaturally() {
        val zone = ZoneId.of("Europe/Madrid")
        val now = ZonedDateTime.of(2026, 12, 25, 0, 30, 0, 0, zone)
        fun at(z: ZonedDateTime) = ago(z.toInstant().toEpochMilli(), now.toInstant().toEpochMilli(), zone)
        assertEquals("Today", at(now.minusMinutes(5)))
        assertEquals("Yesterday", at(now.minusHours(1)))
        assertEquals("13 days ago", at(now.minusDays(13)))
        assertEquals("2 weeks ago", at(now.minusDays(14)))
        assertEquals("2 months ago", at(now.minusDays(61)))
        assertEquals("", ago(0))
    }

    @Test fun continuePicksTheRightChapter() {
        val all = (1..5).map { chapter("Chapter $it", it.toFloat()).copy(id = it.toLong(), position = it - 1) }
        assertEquals(1L, all.nextUp()?.id)
        assertEquals("after the last one read", 4L, all.map { it.copy(read = it.id <= 3) }.nextUp()?.id)
        assertEquals("the one that's half read", 3L, all.map { it.copy(read = it.id < 3, progress = if (it.id == 3L) .4f else 0f) }.nextUp()?.id)
        assertEquals("not the gap someone skipped", 5L, all.map { it.copy(read = it.id == 4L) }.nextUp()?.id)
        assertEquals("the gap, when it's all that's left", 1L, all.map { it.copy(read = it.id == 5L) }.nextUp()?.id)
        assertNull(all.map { it.copy(read = true) }.nextUp())
    }
}
