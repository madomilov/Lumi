package app.lumi.search

import app.lumi.novels.BookArt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumi.data.SeriesCard
import app.lumi.data.count
import app.lumi.engine.label
import app.lumi.library.askWhereYouAre
import app.lumi.library.saveForLater
import app.lumi.lumi
import app.lumi.novels.isNovels
import app.lumi.sources.rememberAddSource
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Chip
import app.lumi.ui.components.CoverArt
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.EmptyPage
import app.lumi.ui.components.Icon
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Notice
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.PencilSketch
import app.lumi.ui.components.SectionTitle
import app.lumi.ui.components.SeriesArt
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek

private val lens = Pencil(
    376f, 200f,
    bold = listOf("M4 8L372 4L370 194L6 197Z", "M170 36A52 52 0 1 0 170 140A52 52 0 1 0 170 36Z", "M208 126L262 178M213 121L268 172"),
    light = listOf("M0 12L376 8M8 0L10 200", "M130 92Q170 104 212 88M168 36Q184 88 170 140"),
)

@Composable
fun SearchScreen() {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val model = viewModel { SearchModel(parts) }
    val entries by model.sources.collectAsStateWithLifecycle()
    val recent by model.recent.collectAsStateWithLifecycle()
    val addSource = rememberAddSource()
    val all = entries ?: return
    val on = all.filter { it.on }

    if (on.isEmpty()) {
        Column(Modifier.fillMaxSize()) {
            PageTop("Search")
            if (all.isEmpty()) {
                EmptyPage(lens, "No sources to search", "Search looks through the sources you add. Add one to start.") {
                    SlantButton("Add a source", addSource, icon = Icons.Plus)
                }
            } else {
                EmptyPage(lens, "Every source is turned off", "Turn at least one on and its series show up here.") {
                    SlantButton("Go to Sources", { shell.openTab(Screen.Sources) })
                }
            }
        }
        return
    }

    val searching = model.query.isNotBlank()
    val shown = model.results.filter { model.only == null || it.source.id == model.only }
    val own by model.own.collectAsStateWithLifecycle()
    val inLibrary by model.inLibrary.collectAsStateWithLifecycle()
    // What's in the library is shown above the results already.
    val found = shown.flatMap { it.found }.filter { !searching || it.key !in inLibrary }
    val matches = remember(found) { found.together() }
    val busy = shown.filter { it.busy }
    val failed = shown.filter { it.problem != null }
    val open = { f: Found -> model.remember(); model.open(f) { shell.open(Screen.Series(it)) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 26.dp)) {
        item { PageTop("Search") }
        item { SearchField(model) }
        if (on.size > 1) {
            item {
                Chips {
                    Chip("All sources", { model.filter(null) }, selected = model.only == null)
                    on.forEach { e ->
                        Chip(e.label(on), { model.filter(e.source.id) }, selected = model.only == e.source.id)
                    }
                }
            }
        }
        if (!searching && recent.isNotEmpty()) {
            item {
                SectionTitle("Recent searches")
                Chips { recent.forEach { r -> Chip(r.text, { model.search(r.text) }) } }
            }
        }
        if (!searching) item { SectionTitle("New on your sources") }
        if (searching && own.isNotEmpty()) {
            item { SectionTitle("In your library") }
            items(own, key = { "own ${it.series.id}" }) { card -> OwnRow(card) { shell.open(Screen.Series(card.series.id)) } }
            item { SectionTitle("On your sources") }
        }
        if (busy.isNotEmpty() || (searching && (found.isNotEmpty() || own.isNotEmpty()))) {
            item {
                val names = busy.map { it.source.name }.distinct()
                val text = when {
                    names.isEmpty() -> count(matches.size, "result")
                    names.size > 3 -> "${if (searching) "Searching" else "Asking"} ${names.size} sources"
                    else -> "${if (searching) "Searching" else "Asking"} ${names.joinToString(" and ")}"
                }
                Txt(text, Modifier.padding(horizontal = LumiShape.margin, vertical = 11.dp).semantics { liveRegion = LiveRegionMode.Polite }, anek(15f, 450), Lumi.colors.ink2)
            }
        }
        // Several failures would push the results off the screen, so they share one line until it's tapped.
        val folded = failed.size > 1 && !model.showFailed
        // When it's the same for all of them, it's rarely the sources' fault.
        val shared = failed.map { it.problem }.distinct().singleOrNull().takeIf { folded && failed.size == shown.size && failed.none { it.asksPerson } }
        if (shared != null) {
            item(key = "failed") {
                Notice(shared, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp), "Try again") { failed.forEach { model.retry(it.source) } }
            }
        } else if (folded) {
            item(key = "failed") {
                Notice("${failed.size} sources didn't work.", Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp), "Show") { model.showFailed = true }
            }
        }
        items(if (folded) emptyList() else failed, key = { "failed ${it.source.id}" }) { f ->
            Notice("${f.source.name}: ${f.problem}", Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp), if (f.asksPerson) "Open it" else "Try again") {
                if (f.asksPerson) shell.open(Screen.Site(f.source.id)) else model.retry(f.source)
            }
        }
        if (searching) {
            items(matches, key = { it.first.key }) { m ->
                val kind = m.first.source.isNovels
                val where = (if (kind) "Novel on " else "") + m.copies.joinToString(" and ") { parts.sources.name(it.source.id) ?: it.source.name }
                val have = own.find { it.series.novel == kind && it.series.title.sameTitle(m.first.title) }?.let { ". You already have it from ${parts.sources.name(it.series.sourceId) ?: "another source"}" }
                ResultRow(
                    m.first, where + have.orEmpty(), { open(m.first) },
                    onLater = { model.remember(); model.open(m.first) { shell.saveForLater(parts, it) } },
                    onAdd = { model.remember(); model.open(m.first) { shell.askWhereYouAre(parts, it) } },
                )
            }
            if (busy.isNotEmpty()) item { GhostRow() }
            if (busy.isEmpty() && own.isEmpty() && found.isEmpty() && shown.size > failed.size) {
                item {
                    Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp)) {
                        Txt("No match for “${model.query.trim()}”", Modifier.padding(top = 20.dp, bottom = 8.dp), LumiType.emptyTitle)
                        Txt(
                            "Searched ${(shown - failed.toSet()).map { it.source.name }.distinct().let { if (it.size > 4) "${it.size} sources" else it.joinToString() }}. Try one word from the title, or the author.",
                            Modifier.padding(bottom = 18.dp),
                            color = Lumi.colors.ink2,
                        )
                        SlantButton("Browse your sources", { model.type("") }, kind = ButtonKind.Soft)
                    }
                }
            }
        } else {
            // The new things first, what the user already has after them.
            items(found.sortedBy { it.key in inLibrary }.chunked(2), key = { it.first().key }) { pair ->
                Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { GridCard(it, inLibrary[it.key], Modifier.weight(1f)) { open(it) } }
                    if (pair.size == 1) Box(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Chips(content: @Composable () -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) { content() }

@Composable
private fun SearchField(model: SearchModel) {
    val c = Lumi.colors
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(start = 15.dp, end = 15.dp, top = 1.dp, bottom = 9.dp)
            .background(if (focused) c.blue else Color.Transparent).padding(3.dp)
            .background(c.paper).border(LumiShape.border, c.ink).height(54.dp).fillMaxWidth().padding(start = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Search)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (model.query.isEmpty()) Txt("Title, author or genre", style = anek(18f, 550), color = c.ink2, maxLines = 1)
            BasicTextField(
                model.query,
                model::type,
                Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Search your sources" },
                textStyle = anek(18f, 550).copy(color = c.ink),
                cursorBrush = SolidColor(c.blueInk),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions { model.search(); focus.clearFocus() },
            )
        }
        if (model.query.isNotEmpty()) IconButton(Icons.Close, "Clear search", { model.type("") })
    }
}

@Composable
private fun CoverFrame(found: Found, modifier: Modifier) = CoverArt(
    found.series.thumbnail_url,
    found.source.id,
    modifier.border(LumiShape.border, if (Lumi.colors.night) Color.Transparent else Lumi.colors.ink),
)

@Composable
private fun GridCard(found: Found, later: Boolean?, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.tap(onClick = onClick)) {
        CoverFrame(found, Modifier.padding(bottom = 8.dp).fillMaxWidth().aspectRatio(182f / 252f))
        Txt(found.title, style = anek(16f, 650, lineHeight = 1.22f), maxLines = 3)
        Txt(if (later == true) "Saved for later" else if (later == false) "In your library" else (if (found.source.isNovels) "Novel on " else "") + found.source.name, Modifier.padding(top = 2.dp), LumiType.small, Lumi.colors.ink2, maxLines = 1)
    }
}

@Composable
private fun OwnRow(card: SeriesCard, onClick: () -> Unit) {
    val s = card.series
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val frame = Modifier.size(70.dp, 98.dp).border(LumiShape.border, if (Lumi.colors.night) Color.Transparent else Lumi.colors.ink)
        val drawn = if (!s.later && (card.caughtUp || !s.onPage)) Drawn.Ink else Drawn.Colour
        if (s.novel) BookArt(s, frame, drawn) else SeriesArt(s, frame, drawn)
        Column(Modifier.weight(1f)) {
            Txt(s.title, Modifier.padding(bottom = 3.dp), anek(18f, 700, lineHeight = 1.2f), maxLines = 3)
            Txt(if (s.dropped) "Dropped" else if (s.later) "Saved for later" else if (s.marinating) "Marinating, ${card.unread} of ${s.goal}" else if (s.ready) "${card.unread} ready" else if (card.fresh > 0) count(card.fresh, "new chapter") else if (card.finished) "Finished" else if (card.caughtUp) "Caught up" else "${card.unread} to read", style = LumiType.small, color = Lumi.colors.ink2)
        }
        Icon(Icons.Next, color = Lumi.colors.ink2)
    }
}

/** Where a result will be, while a source is still answering. */
@Composable
private fun GhostRow() = Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    PencilSketch(ghostCover, Modifier.size(104.dp, 148.dp))
    PencilSketch(ghostLines, Modifier.weight(1f).aspectRatio(240f / 148f))
}

private val ghostCover = Pencil(
    104f, 148f,
    bold = listOf("M3 4L101 2L102 145L2 146Z", "M52 29A26 33 0 1 0 52 95A26 33 0 1 0 52 29Z", "M27 68Q56 76 78 65M51 29Q60 62 52 95"),
    light = listOf("M0 7L104 4M4 0L5 148", "M42 94Q40 112 12 126M62 94Q64 112 92 126"),
)
private val ghostLines = Pencil(240f, 148f, bold = listOf("M2 20L170 18M2 44L120 45"), light = listOf("M2 64L150 63"))

@Composable
private fun ResultRow(found: Found, where: String, onClick: () -> Unit, onLater: () -> Unit, onAdd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CoverFrame(found, Modifier.size(104.dp, 148.dp))
        Column(Modifier.weight(1f)) {
            Txt(found.title, Modifier.padding(top = 2.dp, bottom = 3.dp), anek(18f, 700, lineHeight = 1.2f), maxLines = 4)
            val by = found.series.author?.trim()
            if (!by.isNullOrEmpty()) Txt("By $by", style = LumiType.small, color = Lumi.colors.ink2, maxLines = 1)
            Txt(where, Modifier.padding(bottom = 9.dp), LumiType.small, Lumi.colors.ink2, maxLines = 3)
            // Below each other with large letters.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SlantButton("Add", onAdd, compact = true)
                SlantButton("Read later", onLater, kind = ButtonKind.Soft, compact = true)
            }
        }
    }
}
