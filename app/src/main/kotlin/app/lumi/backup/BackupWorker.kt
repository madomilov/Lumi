package app.lumi.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lumi.AppParts
import app.lumi.lumi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Backs up every night. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val parts = applicationContext.lumi
        parts.backups.save()
        if (parts.settings.data.first().dailyBackup) schedule(parts, catchUp = false)
        return Result.success()
    }

    companion object {
        private const val WORK = "backup"

        /** Follows the switch in Settings. */
        fun start(parts: AppParts) = parts.scope.launch {
            parts.settings.data.map { it.dailyBackup }.distinctUntilChanged().collect { on ->
                // One that failed isn't one that was missed. It waits for the next night.
                if (on) schedule(parts, catchUp = parts.settings.data.first().backupProblem == null) else WorkManager.getInstance(parts.app).cancelUniqueWork(WORK)
            }
        }

        private suspend fun schedule(parts: AppParts, catchUp: Boolean) {
            val next = nextBackup(ZonedDateTime.now(), parts.settings.data.first().lastBackupAt, catchUp = catchUp)
            // The next time is set by hand each day. Otherwise one late backup would make every later one late too.
            val work = PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS).setNextScheduleTimeOverride(next.toInstant().toEpochMilli()).build()
            WorkManager.getInstance(parts.app).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, work)
        }
    }
}

/** Three at night, or now if the phone was off last night. */
internal fun nextBackup(now: ZonedDateTime, last: Long, zone: ZoneId = now.zone, catchUp: Boolean = true): ZonedDateTime {
    val today = now.with(LocalTime.of(3, 0))
    val due = if (today.isAfter(now)) today.minusDays(1) else today
    val missed = catchUp && last > 0 && Instant.ofEpochMilli(last).atZone(zone).isBefore(due)
    return if (missed) now else due.plusDays(1)
}
