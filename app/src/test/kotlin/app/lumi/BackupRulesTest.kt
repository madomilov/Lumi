package app.lumi

import app.lumi.backup.Backups
import app.lumi.backup.nextBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BackupRulesTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 7, day, hour, minute, 0, 0, zone)
    private fun file(day: Int, time: String) = "Lumi 2026-07-%02d $time.zip".format(day).let { it to it }

    @Test fun nextNight() {
        assertEquals(at(11, 3), nextBackup(at(10, 15), at(10, 3, 5).toInstant().toEpochMilli()))
        assertEquals(at(10, 3), nextBackup(at(10, 1), at(9, 3, 5).toInstant().toEpochMilli()))
        assertEquals("never backed up: tonight", at(11, 3), nextBackup(at(10, 15), 0))
    }

    @Test fun aMissedNightRunsRightAway() = assertEquals(at(10, 15), nextBackup(at(10, 15), at(8, 3, 5).toInstant().toEpochMilli()))

    @Test fun afterARunItWaitsForTheNextNightEvenWhenOld() =
        assertEquals(at(11, 3), nextBackup(at(10, 15), at(8, 3, 5).toInstant().toEpochMilli(), catchUp = false))

    @Test fun rightAfterABackupItWaitsForTheNextNight() = assertEquals(at(11, 3), nextBackup(at(10, 3, 6), at(10, 3, 5).toInstant().toEpochMilli()))

    @Test fun keepsTheNewestOfEachDayForSevenDays() {
        val files = (9 downTo 1).flatMap { listOf(file(it, "21.00.00"), file(it, "03.00.00")) }
        val gone = Backups.tooMany(files)
        assertEquals((9 downTo 3).map { file(it, "21.00.00").first }, files.map { it.first } - gone.toSet())
    }

    @Test fun keepsEverythingWhileThereAreFew() = assertTrue(Backups.tooMany(listOf(file(2, "03.00.00"), file(1, "03.00.00"))).isEmpty())

    @Test fun daysInWords() {
        val now = at(10, 15).toInstant().toEpochMilli()
        fun day(t: ZonedDateTime) = Backups.day(t.toInstant().toEpochMilli(), now, zone)
        assertEquals("Today, 03:12", day(at(10, 3, 12)))
        assertEquals("Yesterday, 03:12", day(at(9, 3, 12)))
        assertEquals("1 July, 03:12", day(at(1, 3, 12)))
        assertEquals("1 July 2025, 03:12", day(at(1, 3, 12).withYear(2025)))
    }

    /** The night the clock goes back, or a flight to the west. */
    @Test fun theOneThatWasJustSavedStays() {
        val files = listOf(file(2, "02.50.00"), file(2, "02.10.00"), file(1, "03.00.00"))
        val gone = Backups.tooMany(files, just = file(2, "02.10.00").first)
        assertTrue("$gone", file(2, "02.10.00").second !in gone)
    }

    @Test fun theNewestOfThatNightStaysTheNextDayToo() {
        val (old, new) = listOf(file(2, "02.50.00"), file(2, "02.10.00"))
        val left = listOf(old, new).filter { it.second !in Backups.tooMany(listOf(old, new), just = new.first) }
        val next = file(3, "03.00.00")
        assertTrue(new.second !in Backups.tooMany(listOf(next) + left, just = next.first))
    }
}
