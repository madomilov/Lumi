package app.lumi.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.lumi.data.LumiSettings
import app.lumi.data.Series
import app.lumi.lumi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** A nightly backup that couldn't save waits until the next night instead of looping every fifteen minutes. */
@RunWith(AndroidJUnit4::class)
class BackupWorkerScheduleTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val parts get() = context.lumi
    private var before: LumiSettings? = null

    @After fun tidy() {
        runBlocking {
            WorkManager.getInstance(context).cancelUniqueWork("backup").result.get()
            before?.let { saved -> parts.settings.updateData { saved } }
        }
    }

    @Test fun failedRunSchedulesForNextNight() = runBlocking {
        before = parts.settings.data.first()
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork("backup").result.get()

        // A missing backup folder makes save() fail without touching the library or Documents/Lumi.
        val stale = ZonedDateTime.now().minusDays(2).toInstant().toEpochMilli()
        parts.settings.updateData {
            it.copy(
                dailyBackup = true,
                lastBackupAt = stale,
                backupFolder = "content://app.lumi.missing/tree/0",
                backupProblem = null,
            )
        }
        delay(300)

        val now = System.currentTimeMillis()
        val expected = nextBackup(ZonedDateTime.now(), stale, catchUp = false).toInstant().toEpochMilli()
        val work = PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS)
            .setNextScheduleTimeOverride(now)
            .build()
        wm.enqueueUniquePeriodicWork("backup", ExistingPeriodicWorkPolicy.UPDATE, work).result.get()

        delay(1_500)
        val info = wm.getWorkInfosForUniqueWork("backup").get().single()
        wm.cancelUniqueWork("backup").result.get()

        val nextRun = info.nextScheduleTimeMillis
        assertTrue(
            "expected next backup near $expected, got $nextRun (now=$now)",
            nextRun >= expected - 5_000L,
        )
    }

    @Test fun openingLumiAfterAFailedOneStillWaitsForTheNight() = runBlocking {
        before = parts.settings.data.first()
        val wm = WorkManager.getInstance(context)
        val stale = ZonedDateTime.now().minusDays(2).toInstant().toEpochMilli()
        parts.settings.updateData { it.copy(dailyBackup = true, lastBackupAt = stale, backupFolder = "content://app.lumi.missing/tree/0", backupProblem = "It failed last night.") }
        wm.cancelUniqueWork("backup").result.get()
        // An empty library wouldn't even try.
        val id = parts.database.series().insert(Series(sourceId = 9086, url = "/night", title = "Night", inLibrary = true, novel = true))
        // What Lumi does at every start.
        val start = BackupWorker.start(parts)
        try {
            delay(1_500)
            val expected = nextBackup(ZonedDateTime.now(), stale, catchUp = false).toInstant().toEpochMilli()
            assertTrue(wm.getWorkInfosForUniqueWork("backup").get().single().nextScheduleTimeMillis >= expected - 5_000L)
            assertTrue("it didn't try again", parts.settings.data.first().backupProblem == "It failed last night.")
        } finally {
            start.cancel()
            parts.database.series().delete(id)
        }
    }
}
