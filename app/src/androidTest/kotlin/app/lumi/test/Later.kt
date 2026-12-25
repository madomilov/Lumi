package app.lumi.test

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import app.lumi.backup.BackupWorker
import app.lumi.updates.CheckWorker
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Not a test. Runs one of Lumi's background jobs in ten seconds, when this process is long gone:
 * -e later check, or -e later backup.
 */
class Later {
    private val which = InstrumentationRegistry.getArguments().getString("later")

    @Test fun schedule() {
        assumeTrue(which != null)
        val worker: Class<out CoroutineWorker> = if (which == "backup") BackupWorker::class.java else CheckWorker::class.java
        val work = OneTimeWorkRequest.Builder(worker).setInitialDelay(10, TimeUnit.SECONDS).build()
        WorkManager.getInstance(InstrumentationRegistry.getInstrumentation().targetContext).enqueue(work).result.get()
    }
}
