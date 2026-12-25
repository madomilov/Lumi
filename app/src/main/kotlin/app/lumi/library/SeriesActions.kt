package app.lumi.library

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.data.nextUp
import app.lumi.data.numberText
import app.lumi.reader.heading
import app.lumi.data.short
import app.lumi.ui.Screen
import app.lumi.ui.Shell
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Row2
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import kotlinx.coroutines.launch

/** What can be done with a series or a chapter, the same from every screen. Everything that loses something can be undone. */
class SeriesActions(private val parts: AppParts, private val shell: Shell) {
    private val library = parts.library

    fun pin(s: Series) = run {
        val on = !s.pinned
        library.setPinned(s.id, on)
        shell.say(if (on) "Pinned. Chapters stay on this phone after you read them." else "Unpinned. Chapters are deleted after you read them.")
    }

    fun alerts(s: Series) = run {
        library.setAlerts(s.id, !s.alerts)
        shell.say(if (!s.alerts) "You'll get an alert for each new chapter." else "No alerts for this series.")
    }

    fun remove(s: Series) = undoable(s.id, "Removed ${s.title}.") { library.remove(s.id) }

    fun markAll(s: Series, read: Boolean) = undoable(s.id, "Every chapter marked as ${if (read) "read" else "unread"}.") {
        val all = library.chaptersOnce(s.id)
        if (read) library.markRead(all.filter { !it.read }) else library.markUnread(all)
    }

    fun markBefore(c: Chapter) = undoable(c.seriesId, "Chapters before ${c.numberText ?: c.name} marked as read.") {
        library.markRead(library.chaptersOnce(c.seriesId).filter { it.position < c.position && !it.read })
    }

    fun mark(c: Chapter, read: Boolean) = run { if (read) library.markRead(listOf(c)) else library.markUnread(listOf(c)) }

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
            val next = library.chaptersOnce(s.id).nextUp()
            shell.showSheet {
                SheetTitle(s.title)
                if (next != null) Row2("${if (next.started) "Continue" else "Read"} ${next.short}", null, icon = Icons.Play, onClick = { shell.open(Screen.Reader(next.id)) })
                Row2("Move the picture", "Drag it to where it looks best", icon = Icons.Library, onClick = { shell.moveCover(parts, s, panel) })
                PinRow(s)
                if (card.unread > 0) Row2("Mark every chapter as read", null, icon = Icons.Check, onClick = { markAll(s, true) })
                Row2("Remove from library", "Also deletes its downloads", icon = Icons.Trash, onClick = { remove(s) })
            }
        }
    }

    /** The three dots on a series page. */
    fun seriesMenu(s: Series, unread: Int) = shell.showSheet {
        SheetTitle(s.title)
        if (unread > 0) {
            Row2("Mark every chapter as read", "$unread to read", icon = Icons.Check, onClick = { markAll(s, true) })
        } else {
            Row2("Mark every chapter as unread", null, icon = Icons.Refresh, onClick = { markAll(s, false) })
        }
        Row2("Remove from library", "Also deletes its downloads", icon = Icons.Trash, onClick = { remove(s) })
    }

    fun chapterMenu(c: Chapter, first: Boolean) = shell.showSheet {
        SheetTitle(c.heading)
        Row2(if (c.read) "Mark as unread" else "Mark as read", null, icon = Icons.Check, onClick = { mark(c, !c.read) })
        if (!first) Row2("Mark all before this as read", null, icon = Icons.List, onClick = { markBefore(c) })
    }

    @Composable
    private fun PinRow(s: Series) = Row2(
        if (s.pinned) "Unpin" else "Pin",
        if (s.pinned) "Read chapters will be deleted" else "Keep chapters after reading",
        icon = Icons.Pin,
        onClick = { pin(s) },
    )
}

@Composable
fun SheetTitle(text: String) = Txt(
    text,
    Modifier.padding(start = LumiShape.margin, end = LumiShape.margin, bottom = 8.dp).semantics { heading() },
    LumiType.sheetTitle,
    maxLines = 3,
)
