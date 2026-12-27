package app.lumi.updates

import app.lumi.novels.coverPicture
import app.lumi.lumi
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.lumi.MainActivity
import app.lumi.R
import app.lumi.data.Chapter
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.data.count
import app.lumi.data.numberText
import app.lumi.data.once
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.ui.Screen
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap

/** What an alert says and opens. [library] is how often the library had been replaced when it was found. */
class Alert(val series: Series, val text: String, val opens: Screen, val library: Int = Alerts.libraries)

/**
 * @param unread how many chapters of the series aren't read, with the new ones
 */
fun alertFor(series: Series, chapters: List<Chapter>, unread: Int, library: Int = Alerts.libraries): Alert {
    val some = chapters.sortedBy { it.position }.once()
    val one = some.singleOrNull()
    val text = when {
        one != null -> {
            val name = one.title.takeIf { t -> one.numberText?.let { t != "Chapter $it" } ?: false }
            one.short.replaceFirstChar { it.uppercase() } + " is out" + if (name != null) ": $name" else ""
        }
        some.first().numberText != null && some.last().numberText != null -> "Chapters ${some.first().numberText} ${if (some.size == 2) "and" else "to"} ${some.last().numberText} are out"
        else -> count(some.size, "new chapter")
    }
    // Someone who's behind would skip chapters, and be spoiled, if this opened the new one.
    return Alert(series, text, if (unread <= some.size) Screen.Reader(some.first().id) else Screen.Series(series.id), library)
}

/** What to tell the user after a check. Quiet about a series that's far behind, whose new chapters come much later. [card] is how a series stands now. */
suspend fun UpdateChecker.Result.alerts(card: suspend (Long) -> SeriesCard?): List<Alert> {
    val new = found.filter { it.series.alerts }.mapNotNull { f ->
        card(f.series.id)?.takeIf { !it.farBehind }?.let { alertFor(f.series, f.chapters, it.unread, library) }
    }
    // The user asked to be told about these, so the series' own switch doesn't matter.
    return ready.map { readyAlert(it.series, it.unread, library) } + new
}

/** The one alert a marinating series gives. */
fun readyAlert(series: Series, unread: Int, library: Int = Alerts.libraries) =
    Alert(series, "${if (series.ended) "The story is over" else "Done marinating"}. ${count(unread, "chapter")} to read in one go", Screen.Series(series.id), library)

/** Notifications about new chapters. */
class Alerts(private val context: Context) {
    private val system = context.getSystemService(NotificationManager::class.java)
    private val manager = NotificationManagerCompat.from(context)

    init {
        system.createNotificationChannel(NotificationChannel(CHANNEL, "New chapters", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** False when Android blocks them, for the whole app or only for new chapters. */
    val allowed: Boolean
        get() = manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    /** After a restore, the numbers in them can belong to other series and chapters. */
    fun clear() = synchronized(Alerts) {
        libraries++
        system.activeNotifications.filter { it.notification.channelId == CHANNEL }.forEach { manager.cancel(it.id) }
    }

    @SuppressLint("MissingPermission")
    suspend fun show(alerts: List<Alert>) {
        if (!allowed || alerts.isEmpty()) return
        val titles = LinkedHashMap<Int, String>()
        system.activeNotifications.filter { it.id != SUMMARY && it.notification.channelId == CHANNEL }
            .forEach { n -> n.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.let { titles[n.id] = it } }
        for (a in alerts) {
            val ready = notification(a)
            synchronized(Alerts) {
                // It takes a moment to make one, and meanwhile a backup can bring another library.
                if (a.library != libraries) return
                titles[a.series.id.toInt()] = a.series.title
                manager.notify(a.series.id.toInt(), ready)
            }
        }
        synchronized(Alerts) {
            if (alerts.any { it.library != libraries }) return
            summary(titles.values)
        }
    }

    @SuppressLint("MissingPermission")
    private fun summary(titles: Collection<String>) {
        if (titles.size > 1) {
            val all = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_alert)
                .setContentTitle("New chapters in ${titles.size} series").setContentText(titles.joinToString())
                .setGroup(GROUP).setGroupSummary(true).setAutoCancel(true).setContentIntent(opening(Screen.Library, 0)).build()
            manager.notify(SUMMARY, all)
        } else {
            manager.cancel(SUMMARY)
        }
    }

    private suspend fun notification(a: Alert): Notification =
        NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_alert).setColor(0xFF2B7FA3.toInt())
            .setContentTitle(a.series.title).setContentText(a.text).setLargeIcon(cover(a.series))
            .setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_SOCIAL).setContentIntent(opening(a.opens, a.series.id.toInt()))
            .setGroup(GROUP).build()

    /** The upper part of the cover as a square, because that's where the faces are. */
    private suspend fun cover(s: Series): Bitmap? {
        val picture = s.coverPicture(context.lumi) ?: return null
        val request = ImageRequest.Builder(context).data(picture).size(512).allowHardware(false).build()
        val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return null
        val side = minOf(image.width, image.height)
        return Bitmap.createBitmap(image, (image.width - side) / 2, ((image.height - side) * .22f).toInt(), side, side)
    }

    private fun opening(screen: Screen, code: Int): PendingIntent = PendingIntent.getActivity(
        context, code, MainActivity.opening(context, screen), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val CHANNEL = "chapters"
        private const val GROUP = "chapters"
        private const val SUMMARY = -1

        /** Goes up when a restored backup takes the library's place, so that an alert about the old one isn't shown any more. */
        @Volatile var libraries = 0
            private set

        /** Whether Lumi still has to ask before it may show alerts. */
        fun mustAsk(context: Context) = Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

        /** Android's own page for Lumi's notifications. */
        fun settings(context: Context): Intent =
            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
}
