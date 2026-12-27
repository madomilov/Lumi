package app.lumi.updates

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lumi.AppParts
import app.lumi.lumi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Looks for new chapters while Lumi is closed, tells the user, and gets the downloads going. */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val parts = applicationContext.lumi
        parts.checker.check { result ->
            if (parts.settings.data.first().alerts) {
                val new = result.found.filter { it.series.alerts }.map { f -> alertFor(f.series, f.chapters, parts.database.chapters().unread(f.series.id), result.library) }
                // The user asked to be told, so its own switch doesn't matter here.
                parts.alerts.show(result.ready.map { readyAlert(it.series, it.unread, result.library) } + new)
            }
        }
        // Done here and not left to the running app, because Android may end it as soon as this is over.
        parts.downloads.retry()
        parts.downloads.plan()
        return Result.success()
    }

    companion object {
        private const val WORK = "check"

        /** Keeps the background check at the interval from Settings. */
        fun start(parts: AppParts) = parts.scope.launch {
            parts.settings.data.map { it.checkEveryHours }.distinctUntilChanged().collect { hours ->
                val work = PeriodicWorkRequestBuilder<CheckWorker>(hours.toLong(), TimeUnit.HOURS)
                    .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build()
                WorkManager.getInstance(parts.app).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, work)
            }
        }
    }
}
