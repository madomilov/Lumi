package app.lumi.updates

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.Series
import app.lumi.lumi
import app.lumi.ui.Screen
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Alerts posted across consecutive checks stay grouped and keep their summary up to date. */
@RunWith(AndroidJUnit4::class)
class AlertsGroupingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val alerts get() = context.lumi.alerts
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    private val seriesA = Series(id = 9001L, sourceId = 99L, url = "/a", title = "Series Alpha")
    private val seriesB = Series(id = 9002L, sourceId = 99L, url = "/b", title = "Series Beta")
    private val seriesC = Series(id = 9003L, sourceId = 99L, url = "/c", title = "Series Gamma")

    @After fun tidy() {
        manager.cancel(seriesA.id.toInt())
        manager.cancel(seriesB.id.toInt())
        manager.cancel(seriesC.id.toInt())
        manager.cancel(-1)
    }

    @Test fun singleAlertAfterGroupedBatchStaysInGroup() = runBlocking {
        assumeTrue("Notifications are blocked on this device", alerts.allowed)

        alerts.show(
            listOf(
                Alert(seriesA, "Chapter 10 is out", Screen.Reader(1)),
                Alert(seriesB, "Chapter 5 is out", Screen.Reader(2)),
            ),
        )
        delay(200)
        val groupBefore = manager.activeNotifications.find { it.id == seriesA.id.toInt() }?.notification?.group
        assertNotNull("first batch should group alerts", groupBefore)

        alerts.show(listOf(Alert(seriesA, "Chapter 11 is out", Screen.Series(seriesA.id))))
        delay(200)

        val afterA = manager.activeNotifications.find { it.id == seriesA.id.toInt() }
        assertNotNull(afterA)
        assertEquals(groupBefore, afterA!!.notification.group)
    }

    @Test fun newSeriesJoinsExistingGroupAndUpdatesSummary() = runBlocking {
        assumeTrue("Notifications are blocked on this device", alerts.allowed)

        alerts.show(
            listOf(
                Alert(seriesA, "Chapter 10 is out", Screen.Reader(1)),
                Alert(seriesB, "Chapter 5 is out", Screen.Reader(2)),
            ),
        )
        delay(200)
        alerts.show(listOf(Alert(seriesC, "Chapter 1 is out", Screen.Reader(3))))
        delay(200)

        val afterC = manager.activeNotifications.find { it.id == seriesC.id.toInt() }
        val summary = manager.activeNotifications.find { it.id == -1 }
        assertNotNull(afterC)
        assertNotNull(summary)
        assertEquals("chapters", afterC!!.notification.group)
        assertEquals("New chapters in 3 series", summary!!.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertTrue(summary.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().contains("Series Gamma"))
    }
}
