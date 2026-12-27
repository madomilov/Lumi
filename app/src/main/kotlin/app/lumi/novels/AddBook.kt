package app.lumi.novels

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.Series
import app.lumi.data.count
import app.lumi.data.friendlyMessage
import app.lumi.library.ByNumber
import app.lumi.library.NumberState
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.Shell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.OpenFilesIn
import app.lumi.ui.components.Segments
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lets the user pick EPUB files. They become new novels, or the next books of [next]. If its files are gone, it gets them back. */
@Composable
fun rememberAddBook(next: Series? = null): () -> Unit {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(OpenFilesIn("Download")) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        // A long book takes a moment to read.
        if (uris.size > 1) shell.say("Opening ${count(uris.size, "file")}.")
        scope.launch {
            val open = uris.map { uri -> runCatching { withContext(Dispatchers.IO) { parts.openBook(uri) } } }
            open.firstNotNullOfOrNull { it.exceptionOrNull() as? CancellationException }?.let { throw it }
            val books = open.mapNotNull { it.getOrNull() }
            val failed = open.mapNotNull { it.exceptionOrNull() }
            when {
                books.isEmpty() -> shell.say(if (failed.size == 1) friendlyMessage(failed.first()) else "None of these files could be opened as a book.")
                next != null -> parts.scope.launch { shell.addNext(parts, next, books) }
                else -> together(books).let { found -> shell.showSheet { BookSheet(parts, shell, found, failed.size) } }
            }
        }
    }
    return { pick.launch(arrayOf("application/epub+zip", "application/octet-stream")) }
}

private suspend fun AppParts.openBook(uri: Uri): PickedBook {
    val input = app.contentResolver.openInputStream(uri) ?: throw BadBook("That file can't be opened.")
    return books.open(input, nameOf(app, uri))
}

private fun nameOf(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment.orEmpty()

private suspend fun Shell.addNext(parts: AppParts, series: Series, books: List<PickedBook>) = say(
    try {
        val before = parts.library.chaptersOnce(series.id).size
        val sorted = together(books).books
        val new = books.sumOf { it.info.chapters.size }
        if (parts.books.has(series.url)) {
            parts.books.keepNext(series.url, sorted)
            parts.library.refresh(series.id)
            "Added ${count(parts.library.chaptersOnce(series.id).size - before, "chapter")} to ${series.title}."
        } else if (new < before) {
            // Chapters that no file has would lose what was read.
            books.forEach { it.discard() }
            "${series.title} has ${count(before, "chapter")} and ${if (books.size == 1) "this file" else "these files"} only $new. Pick all its files together."
        } else {
            parts.books.putBack(series.url, sorted, series.title)
            parts.library.refresh(series.id)
            if (!series.inLibrary) parts.library.add(series.id)
            "${series.title} is back, and so is your place."
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        friendlyMessage(e)
    },
)

/** Turns files into a novel in the library. Null if it's there already. */
suspend fun AppParts.addNovel(books: List<PickedBook>, title: String, startAt: Int = 0): Long? {
    val key = Books.keyOf(title, books.first().info.author)
    if (this.books.has(key) && key in database.series().booksInLibrary()) {
        books.forEach { it.discard() }
        return null
    }
    // The novel can be here without its file, after a restore or after it was removed. Chapters that this file doesn't have would lose what was read.
    val before = database.series().get(Books.ID, key)?.let { s -> database.chapters().of(s.id).let { all -> if (s.inLibrary) all.size else all.indexOfLast { it.read || it.started } + 1 } } ?: 0
    val new = books.sumOf { it.info.chapters.size }
    if (new < before) {
        books.forEach { it.discard() }
        throw BadBook("$title has ${count(before, "chapter")} and ${if (books.size == 1) "this file" else "these files"} only $new. Pick all its files together.")
    }
    this.books.keep(books, title)
    val id = library.open(Series(sourceId = Books.ID, url = key, title = title, author = books.first().info.author, novel = true))
    library.refresh(id)
    library.add(id, library.chaptersOnce(id).getOrNull(startAt)?.takeIf { startAt > 0 })
    return id
}

@Composable
private fun ColumnScope.BookSheet(parts: AppParts, shell: Shell, found: Shelfful, failed: Int) {
    val books = found.books
    var one by remember { mutableStateOf(found.story != null) }
    val first = books.first().info
    val title = if (one) found.story ?: first.title else if (books.size == 1) first.title else "${books.size} books"
    val side = Modifier.padding(horizontal = LumiShape.margin)
    val total = books.sumOf { it.info.chapters.size }

    fun add(startAt: Int = 0) {
        shell.hideSheet()
        parts.scope.launch {
            shell.say(
                try {
                    val ids = if (one || books.size == 1) listOf(parts.addNovel(books, title, startAt)) else books.map { parts.addNovel(listOf(it), it.info.title) }
                    parts.settings.updateData { it.copy(novels = true) }
                    val new = ids.count { it != null }
                    when {
                        new == 0 -> if (ids.size == 1) "$title is in your library already." else "These are in your library already."
                        new == 1 -> "Added to your library."
                        else -> "Added ${count(new, "book")} to your library."
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    friendlyMessage(e)
                },
            )
        }
    }

    Txt(title, side.padding(bottom = 10.dp).semantics { heading() }, LumiType.sheetTitle, maxLines = 3)
    Row(side.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        val cover by produceState<ByteArray?>(null, books) {
            value = withContext(Dispatchers.IO) { runCatching { Epub(books.first().file).use { epub -> first.cover?.let(epub::read) } }.getOrNull() }
        }
        Box(Modifier.size(92.dp, 138.dp).border(LumiShape.border, Lumi.colors.ink).padding(LumiShape.border)) {
            if (cover == null) PlainCover(title, Modifier.fillMaxSize()) else AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            first.author?.let { Txt("By $it", maxLines = 3) }
            Txt(
                when {
                    books.size == 1 -> "${count(total, "chapter")}."
                    one -> "${count(books.size, "file")}, ${count(total, "chapter")}, in order."
                    else -> "Each file gets its own place on the shelf."
                },
                color = Lumi.colors.ink2,
            )
            if (failed > 0) Txt("${count(failed, "file")} couldn't be opened.", color = Lumi.colors.danger)
        }
    }
    if (books.size > 1) {
        Txt(if (found.story != null) "These files look like one story." else "Do these files belong together?", side.padding(top = 14.dp, bottom = 8.dp))
        Box(side) { Segments(listOf(true to "One novel", false to "${books.size} books"), one, { one = it }) }
    }
    if (one && books.size > 1) {
        val chapters = remember(books) { previewOf(books) }
        val number = remember { NumberState() }
        Txt("Where are you?", side.padding(top = 18.dp, bottom = 6.dp).semantics { heading() }, LumiType.section)
        ByNumber(chapters, number, side, caughtUpToo = false, onCancel = shell::hideSheet) { chapter, _ -> add(chapter?.position ?: 0) }
    } else {
        Row(side.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SlantButton("Cancel", shell::hideSheet, Modifier.weight(1f), kind = ButtonKind.Soft)
            SlantButton("Add to library", { add() }, Modifier.weight(1.25f))
        }
    }
    Spacer(Modifier.height(4.dp))
}

/** The chapters as they'll be once the files are added. */
private fun previewOf(books: List<PickedBook>): List<Chapter> {
    val names = books.flatMap { b -> b.info.chapters.map { it.name } }
    val numbers = chapterNumbers(names.map { it to null }, unique = true)
    return names.mapIndexed { i, name -> Chapter(id = i + 1L, seriesId = 0, url = "$i", name = name, number = numbers[i], position = i) }
}
