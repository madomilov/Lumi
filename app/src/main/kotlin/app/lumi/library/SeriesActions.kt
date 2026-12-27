package app.lumi.library

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lumi.data.unread
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.Pace
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.data.count
import app.lumi.data.daysBetween
import app.lumi.data.megabytes
import app.lumi.data.nextUp
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.novels.fromFiles
import app.lumi.reader.heading
import app.lumi.ui.Screen
import app.lumi.ui.Shell
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Row2
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What can be done with a series or a chapter, the same from every screen. Everything that loses something can be undone. */
class SeriesActions(private val parts: AppParts, private val shell: Shell) {
    private val library = parts.library

    fun pin(s: Series) = run {
        val on = !s.pinned
        library.setPinned(s.id, on)
        val read = if (on) 0 else library.chaptersOnce(s.id).count { it.read && !it.asked && it.download == DownloadState.Done }
        val words = when {
            on -> "Pinned. Chapters stay on this phone after you read them."
            read > 0 -> "Unpinned. ${count(read, "read chapter")} deleted."
            else -> "Unpinned. Chapters are deleted after you read them."
        }
        // They're deleted a moment later, so pinning it again in time keeps them.
        if (read > 0) shell.say(words, "Undo") { run { library.setPinned(s.id, true) } } else shell.say(words)
    }

    fun alerts(s: Series) = run {
        library.setAlerts(s.id, !s.alerts)
        // Asking for alerts here only makes sense with the main switch in Settings on as well.
        if (!s.alerts) parts.settings.updateData { it.copy(alerts = true) }
        when {
            s.alerts -> shell.say("No alerts for this ${if (s.novel) "novel" else "series"}.")
            parts.alerts.allowed -> shell.say(if (parts.database.series().card(s.id)?.farBehind == true) "You'll get alerts once you're close to the newest chapter." else "You'll get an alert for each new chapter.")
            else -> shell.say("Android is blocking Lumi's alerts.", "Settings") { shell.open(Screen.Settings) }
        }
    }

    fun remove(s: Series) = run {
        val some = !s.fromFiles && library.chaptersOnce(s.id).any { it.download == DownloadState.Done }
        undoable(s.id, if (some) "Removed ${s.title} and its downloads." else "Removed ${s.title}.") { library.remove(s.id) }
    }

    fun markAll(s: Series, read: Boolean) = undoable(s.id, "Every chapter marked as ${if (read) "read" else "unread"}.") {
        val all = library.chaptersOnce(s.id)
        if (read) library.markRead(all.filter { !it.read }) else library.markUnread(all)
    }

    fun markBefore(c: Chapter) = undoable(c.seriesId, "Chapters before ${c.numberText ?: c.name} marked as read.") {
        library.markRead(library.chaptersOnce(c.seriesId).filter { it.position < c.position && !it.read })
    }

    fun mark(c: Chapter, read: Boolean) = run { if (read) library.markRead(listOf(c)) else library.markUnread(listOf(c)) }

    fun drop(s: Series, onPage: Boolean = false) = leave(s, null, onPage, "Dropped ${s.title}. Your place stays.") { library.drop(s.id) }

    /** From Read later to the page. */
    fun add(s: Series) = shell.askWhereYouAre(parts, s.id)

    /** Puts it back on the page. */
    fun follow(s: Series) = run {
        val undo = library.remember(s.id)
        library.follow(s.id)
        val next = library.chaptersOnce(s.id).nextUp()
        val words = when {
            s.dropped -> "Picked up ${s.title}${if (next == null) "" else ", at ${next.short}"}."
            s.ready -> "New chapters of ${s.title} show up one by one again."
            else -> "${s.title} is back on your page."
        }
        shell.say(words, "Undo") { run { undo() } }
    }

    /** Asks how many chapters to save up, and starts. */
    private fun marinate(s: Series, all: List<Chapter>, onPage: Boolean) {
        val unread = all.unread()
        shell.showSheet {
            MarinateSheet(s, unread, all.daysBetween()) { goal ->
                parts.scope.launch {
                    val tells = parts.alerts.allowed && parts.settings.data.first().alerts
                    val words = if (tells) "Lumi tells you at $goal chapters." else "It's back on your page at $goal chapters."
                    val begins = s.pace != Pace.Marinating
                    leave(s, unread / goal.toFloat(), onPage && begins, if (begins) "Marinating. $words" else words) { library.marinate(s.id, goal) }
                }
            }
        }
    }

    /** From the library page to one of the places at its end. [onPage] shows how it goes there, with [level] as in [Leaving]. */
    private fun leave(s: Series, level: Float?, onPage: Boolean, done: String, change: suspend () -> Unit) = run {
        val undo = library.remember(s.id)
        // A book has no colour to sink on its spine.
        val leaving = Leaving(s.id, level).takeIf { onPage && ValueAnimator.areAnimatorsEnabled() && (level == null || !s.novel) }
        if (leaving != null) {
            // Not behind the sheet.
            delay(200)
            shell.leaving = leaving
            delay(leaving.time.toLong())
        }
        change()
        shell.say(done, "Undo") { run { undo() } }
        // Not before the page is drawn without it.
        if (leaving != null) { delay(600); if (shell.leaving === leaving) shell.leaving = null }
    }

    /** What the menus say about these places. */
    @Composable
    private fun PlaceRows(s: Series, all: List<Chapter>, onPage: Boolean = false) {
        when (s.pace) {
            Pace.Following -> {
                if (all.none { it.read || it.started }) Row2("Read it later", if (s.fromFiles) "Off your shelf until you start" else "No alerts or downloads until you start", icon = Icons.Bookmark, onClick = { shell.saveForLater(parts, s.id) })
                // Files get no new chapters, and neither does a story that's over.
                if (!s.ended && !s.fromFiles) Row2("Let it marinate", "Save up chapters, then read them in one go", icon = Icons.Jar, onClick = { marinate(s, all, onPage) })
            }
            Pace.Later -> Row2("Add to library", if (s.fromFiles) "On your shelf" else "With alerts and downloads", icon = Icons.Plus, onClick = { add(s) })
            Pace.Marinating -> {
                Row2("Change the number", "Now it's ${count(s.goal, "chapter")}", icon = Icons.Number, onClick = { marinate(s, all, onPage) })
                Row2("Stop marinating", if (s.ready) "New chapters show up one by one again" else "Back on your page", icon = Icons.Up, onClick = { follow(s) })
            }
            Pace.Dropped -> Row2("Pick it up", "Back on your page${all.nextUp()?.let { ", at ${it.short}" }.orEmpty()}", icon = Icons.Up, onClick = { follow(s) })
        }
        if (!s.resting) Row2("Drop it", if (s.fromFiles) "Your place stays" else "No alerts or downloads. Your place stays", icon = Icons.Drop, onClick = { drop(s, onPage) })
    }

    /** Held a series on the page of one of the places. */
    fun placeMenu(card: SeriesCard) {
        val s = card.series
        parts.scope.launch {
            val all = library.chaptersOnce(s.id)
            val next = all.nextUp()
            shell.showSheet {
                SheetTitle(s.title)
                if (next != null && !s.dropped) Row2("${if (next.started) "Continue" else "Read"} ${next.short}", null, icon = Icons.Play, onClick = { shell.open(Screen.Reader(next.id)) })
                if (card.finished) Row2("Change the picture", "Move it, or use your own", icon = Icons.Library, onClick = { shell.moveCover(parts, s, COVER) })
                PlaceRows(s, all)
                RemoveRow(s)
            }
        }
    }

    @Composable
    private fun RemoveRow(s: Series) =
        Row2(if (s.later) "Remove from Read later" else "Remove from library", if (s.fromFiles) "Deletes Lumi's copy. Your own files stay" else if (s.later) null else "Also deletes its downloads", icon = Icons.Trash, onClick = { remove(s) })

    private fun undoable(seriesId: Long, done: String, change: suspend () -> Unit) = run {
        val undo = library.remember(seriesId)
        change()
        shell.say(done, "Undo") { run { undo() } }
    }

    private fun run(work: suspend () -> Unit) {
        shell.hideSheet()
        parts.scope.launch { work() }
    }

    /** Held a panel in the library. */
    fun panelMenu(card: SeriesCard, panel: Quad) {
        val s = card.series
        parts.scope.launch {
            val all = library.chaptersOnce(s.id)
            val next = all.nextUp()
            shell.showSheet {
                SheetTitle(s.title)
                if (next != null) Row2("${if (next.started) "Continue" else "Read"} ${next.short}", null, icon = Icons.Play, onClick = { shell.open(Screen.Reader(next.id)) })
                Row2("Change the picture", "Move it, or use your own", icon = Icons.Library, onClick = { shell.moveCover(parts, s, panel) })
                PinRow(s)
                PlaceRows(s, all, onPage = true)
                if (card.unread > 0) Row2("Mark every chapter as read", null, icon = Icons.Check, onClick = { markAll(s, true) })
                RemoveRow(s)
            }
        }
    }

    /** The three dots on a novel's page, or [held] on the shelf. */
    fun novelMenu(s: Series, held: Boolean = false) {
        parts.scope.launch {
            val all = library.chaptersOnce(s.id)
            val next = all.nextUp()
            val unread = all.unread()
            val here = all.filter { it.download == DownloadState.Done }
            val ahead = parts.settings.data.first().aheadOf(s)
            shell.showSheet {
                SheetTitle(s.title)
                if (held && next != null) Row2("${if (next.started) "Continue" else "Read"} ${next.short}", null, icon = Icons.Play, onClick = { shell.open(Screen.Reader(next.id)) })
                // The shelf is where that happens, so it has to stand there.
                if (s.inLibrary && s.onPage) Row2("Change how it looks", "Its cover and its spine", icon = Icons.Library, onClick = { dress(s) })
                PlaceRows(s, all, onPage = held)
                if (unread > 0) Row2("Mark every chapter as read", "$unread to read", icon = Icons.Check, onClick = { markAll(s, true) })
                else if (all.isNotEmpty()) Row2("Mark every chapter as unread", null, icon = Icons.Refresh, onClick = { markAll(s, false) })
                if (!s.fromFiles && !s.resting) {
                    if (s.pinned) Row2("Stop keeping every chapter", "${here.size} of ${all.size} on this phone", icon = Icons.Download, onClick = { keepWhole(s, false, ahead) })
                    else if (here.size < all.size) Row2(
                        "Download every chapter", "About ${(all.size * MB_PER_CHAPTER).roundToInt().coerceAtLeast(1)}\u00A0MB. ${count(here.size, "chapter")} on this phone",
                        icon = Icons.Download, onClick = { keepWhole(s, true, ahead) },
                    )
                    if (here.isNotEmpty()) Row2("Delete its downloads", if (s.marinating) "They load again once it's ready" else "The next $ahead will download again", icon = Icons.Trash, onClick = { deleteAll(s) })
                }
                RemoveRow(s)
            }
        }
    }

    /** Opens the shelf with this book in front, ready to be changed. */
    private fun dress(s: Series) {
        shell.backToLibrary()
        shell.dress = s.id
        parts.scope.launch { parts.settings.updateData { it.copy(novels = true) } }
    }

    /** A pinned novel is on the phone from the first chapter to the last, and new ones join it. */
    private fun keepWhole(s: Series, on: Boolean, ahead: Int) = run {
        library.setPinned(s.id, on)
        shell.say(if (on) "Every chapter will download. That can take a while." else "Only the next $ahead chapters download now. What's here stays.")
    }

    /** Doesn't suggest it again. */
    fun skip(idea: Idea) = run {
        parts.settings.updateData { it.copy(notForMe = it.notForMe + idea.id) }
        shell.say("${idea.series.title} won't be suggested again.", "Undo") { run { parts.settings.updateData { it.copy(notForMe = it.notForMe - idea.id) } } }
    }

    /** Held a suggestion. */
    fun ideaMenu(idea: Idea, onAdd: () -> Unit, onLater: () -> Unit) = shell.showSheet {
        SheetTitle(idea.series.title)
        Txt("Suggested because you read ${idea.because}.", Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 8.dp), color = Lumi.colors.ink2)
        Row2("Add to library", null, icon = Icons.Plus, onClick = onAdd)
        Row2("Read later", "No alerts or downloads until you start", icon = Icons.Bookmark, onClick = onLater)
        Row2("Not for me", "It won't be suggested again", icon = Icons.Close, onClick = { skip(idea) })
    }

    /** The three dots on a series page. */
    fun seriesMenu(s: Series, all: List<Chapter>) = shell.showSheet {
        val unread = all.unread()
        val bytes = all.filter { it.download == DownloadState.Done }.sumOf { it.bytes }
        SheetTitle(s.title)
        PlaceRows(s, all)
        if (unread > 0) {
            Row2("Mark every chapter as read", "$unread to read", icon = Icons.Check, onClick = { markAll(s, true) })
        } else {
            Row2("Mark every chapter as unread", null, icon = Icons.Refresh, onClick = { markAll(s, false) })
        }
        if (!s.resting) Row2("Downloads", if (bytes == 0L) "Nothing on this phone" else "${megabytes(bytes)} on this phone", icon = Icons.Download, onClick = { downloadsMenu(s) })
        RemoveRow(s)
    }

    /** The three dots beside a series on the Downloads page. */
    fun downloadsMenu(s: Series) = run {
        val all = library.chaptersOnce(s.id)
        val here = all.filter { it.download == DownloadState.Done }
        val stuck = s.id in parts.downloads.problems.value
        val failed = all.count { it.download == DownloadState.Failed || stuck && it.download == DownloadState.Queued }
        shell.showSheet {
            SheetTitle(s.title)
            Txt(if (here.isEmpty()) "Nothing on this phone yet." else "${count(here.size, "chapter")} on this phone, ${megabytes(here.sumOf { it.bytes })}.", Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 8.dp), color = Lumi.colors.ink2)
            if (failed > 0) Row2("Try again now", "${count(failed, "chapter")} didn't load", icon = Icons.Refresh, onClick = { retry(s) })
            if (!s.novel) PinRow(s)
            if (here.isNotEmpty()) Row2("Delete its downloads", if (s.marinating) "They load again once it's ready" else "The next ${if (s.novel) 50 else 5} will download again", icon = Icons.Trash, onClick = { deleteAll(s) })
        }
    }

    private fun retry(s: Series) = run { parts.downloads.retry(s.id) }
    private fun deleteAll(s: Series) = run {
        // Otherwise all of a novel would load again at once.
        if (s.novel) library.setPinned(s.id, false)
        shell.say("Deleted ${megabytes(parts.downloads.deleteAll(s.id))}.")
    }

    private fun download(c: Chapter) = run {
        val source = library.series(c.seriesId).first()?.sourceId
        if (source == null || parts.sources.get(source) == null) {
            shell.say("${source?.let(parts.sources::name) ?: "Its source"} is off, so this can't download.")
        } else {
            parts.downloads.ask(c)
            shell.say("Downloading ${c.short}.")
        }
    }

    private fun delete(c: Chapter) = run {
        parts.downloads.delete(c)
        shell.say("${c.short.replaceFirstChar { it.uppercase() }} deleted from this phone.")
    }

    fun chapterMenu(c: Chapter, first: Boolean, inLibrary: Boolean, ownFile: Boolean = false) = shell.showSheet {
        SheetTitle(c.heading)
        Row2(if (c.read) "Mark as unread" else "Mark as read", null, icon = Icons.Check, onClick = { mark(c, !c.read) })
        if (!first) Row2("Mark all before this as read", null, icon = Icons.List, onClick = { markBefore(c) })
        when {
            c.download == DownloadState.Done -> Row2("Delete from this phone", megabytes(c.bytes), icon = Icons.Trash, onClick = { delete(c) })
            // Chapters of other series would be deleted again right away.
            inLibrary && c.download != DownloadState.Running && !ownFile -> Row2("Download to this phone", null, icon = Icons.Download, onClick = { download(c) })
        }
    }

    @Composable
    private fun PinRow(s: Series) = Row2(
        if (s.pinned) "Unpin" else "Pin",
        if (s.pinned) "Read chapters will be deleted" else "Keep chapters after reading",
        icon = Icons.Pin,
        onClick = { pin(s) },
    )
}

/** What a chapter of text takes up on the phone, more or less. */
/** The shape of a cover, for changing the picture of a series that has no panel of its own. */
private val COVER = Quad(Offset.Zero, Offset(160f, 0f), Offset(160f, 240f), Offset(0f, 240f))

private const val MB_PER_CHAPTER = .011

@Composable
fun SheetTitle(text: String) = Txt(
    text,
    Modifier.padding(start = LumiShape.margin, end = LumiShape.margin, bottom = 8.dp).semantics { heading() },
    LumiType.sheetTitle,
    maxLines = 3,
)
