package app.lumi.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.LumiSettings
import app.lumi.data.Series
import app.lumi.data.ahead
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One series on the Downloads page. */
data class DownloadRow(val series: Series, val next: List<Chapter>, val line: String, val kept: Int, val bytes: Long)

data class DownloadsState(val series: List<DownloadRow>, val bytes: Long, val paused: Boolean, val wifiOnly: Boolean, val full: Boolean, val hasSources: Boolean)

class DownloadsModel(private val parts: AppParts) : ViewModel() {
    private val chapters = parts.database.chapters()
    private class Shelf(val unread: Map<Long, List<Chapter>>, val places: Map<Long, Int>, val phone: Map<Long, List<Chapter>>)

    private val shelf = combine(chapters.watchUnread(), chapters.watchPlaces(), chapters.watchDownloads()) { unread, places, phone ->
        Shelf(unread.groupBy { it.seriesId }, places.associate { it.seriesId to it.position }, phone.filter { it.download == DownloadState.Done }.groupBy { it.seriesId })
    }

    val state: StateFlow<DownloadsState?> = combine(
        parts.library.library(), shelf, parts.settings.data,
        combine(connection(parts.app), parts.downloads.problems, ::Pair), parts.sources.entries.filterNotNull(),
    ) { library, shelf, settings, (net, problems), sources ->
        val on = sources.filter { it.on }.mapTo(HashSet()) { it.source.id }
        val rows = library.map { card ->
            val s = card.series
            val next = ahead(shelf.unread[s.id].orEmpty(), shelf.places[s.id], settings.keepAhead).next
            val here = shelf.phone[s.id].orEmpty()
            DownloadRow(s, next, line(next, s.sourceId in on, settings, net, problems[s.id]), here.size, here.sumOf { it.bytes })
        }
        DownloadsState(rows, shelf.phone.values.sumOf { some -> some.sumOf { it.bytes } }, settings.downloadsPaused, settings.wifiOnly, parts.downloads.full, on.isNotEmpty())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun change(block: (LumiSettings) -> LumiSettings) {
        parts.scope.launch { parts.settings.updateData { block(it) } }
    }
}

/** What's ready, and if not everything is, why. */
internal fun line(next: List<Chapter>, sourceOn: Boolean, settings: LumiSettings, net: Connection, problem: String?): String {
    val ready = next.count { it.download == DownloadState.Done }
    val some = "$ready of ${next.size} ready"
    return when {
        ready == next.size && next.size >= settings.keepAhead -> "All ${next.size} ready"
        ready == next.size -> if (ready == 1) "The last chapter is ready" else "The last $ready are ready"
        !sourceOn -> "Its source is off, so nothing new will load"
        settings.downloadsPaused -> "Paused, $some"
        net == Connection.None -> "Waiting for internet, $some"
        net == Connection.Metered && settings.wifiOnly -> "Waiting for Wi-Fi, $some"
        problem != null || next.any { it.download == DownloadState.Failed } -> "$some. ${problem ?: "The rest didn't load"}"
        else -> some
    }
}
