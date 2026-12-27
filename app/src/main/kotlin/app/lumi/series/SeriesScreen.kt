package app.lumi.series

import app.lumi.data.unread
import app.lumi.library.rising
import app.lumi.library.Soaked
import app.lumi.data.Pace
import app.lumi.data.CoverKind
import app.lumi.novels.coverCloth
import app.lumi.ui.components.ownCover
import app.lumi.ui.components.clockInsets
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import app.lumi.ui.components.buttonRoom
import androidx.compose.foundation.layout.padding
import app.lumi.ui.components.clockRoom
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.Series
import app.lumi.data.ago
import app.lumi.data.count
import app.lumi.data.nextUp
import app.lumi.data.numberText
import app.lumi.data.rhythm
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.engine.SourceEntry
import app.lumi.library.SeriesActions
import app.lumi.library.Shade
import app.lumi.library.askWhereYouAre
import app.lumi.library.saveForLater
import app.lumi.lumi
import app.lumi.novels.GoToChapter
import app.lumi.novels.MANY_CHAPTERS
import app.lumi.novels.book
import app.lumi.novels.fromFiles
import app.lumi.novels.isNovels
import app.lumi.novels.rememberAddBook
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.StatusStrip
import app.lumi.ui.components.BoxButton
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.ChapterNumber
import app.lumi.ui.components.CoverTitle
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.Hairline
import app.lumi.ui.components.Icon
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.LumiIcon
import app.lumi.ui.components.NewTag
import app.lumi.ui.components.Notice
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SeriesArt
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.sharedCover
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.launch

private val HERO = 480.dp
private val SKEW = 34.dp

private val HeroShape = GenericShape { size, _ ->
    val skew = size.height * SKEW.value / HERO.value
    lineTo(size.width, 0f)
    lineTo(size.width, size.height - skew)
    lineTo(0f, size.height)
    close()
}

@Composable
fun SeriesScreen(seriesId: Long) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val model = viewModel { SeriesModel(parts, seriesId) }
    val series by model.series.collectAsStateWithLifecycle()
    val chapters by model.chapters.collectAsStateWithLifecycle()
    val s = series
    val list = chapters
    if (s == null || list == null) {
        // Keeps a way back while the first few milliseconds load.
        Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) { BoxButton(Icons.Back, "Back", shell::back, Modifier.clockRoom().padding(14.dp)) }
        return
    }
    val window = model.novelList
    val from = if (s.novel) window.start(list, s.inLibrary) else 0
    val shown = remember(list, model.oldestFirst, window.newestFirst, from) {
        if (s.novel) if (window.newestFirst) list.asReversed() else list.drop(from)
        else if (model.oldestFirst) list else list.asReversed()
    }
    val scope = rememberCoroutineScope()
    val addFile = if (s.fromFiles) rememberAddBook(s) else null
    val version by parts.books.version.collectAsStateWithLifecycle()
    val files by produceState<Int?>(null, version) { value = parts.books.count(s.url) }
    val missing = s.fromFiles && files == 0
    LaunchedEffect(files) { if (s.fromFiles && !missing && model.problem != null) model.refresh() }
    val act = remember(shell) { SeriesActions(parts, shell) }
    val entries by parts.sources.entries.collectAsStateWithLifecycle()
    val source = entries?.find { it.source.id == s.sourceId }
    val unread = remember(list) { list.unread() }
    val scroll = rememberLazyListState()
    val heroEnd = with(LocalDensity.current) { (HERO - SKEW).roundToPx() }

    Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) {
        LazyColumn(Modifier.fillMaxSize(), scroll) {
            item {
                Hero(s, s.inLibrary && (list.isNotEmpty() && unread == 0 || s.dropped), if (s.goal > 0) unread / s.goal.toFloat() else 1f, shell::back, if (s.inLibrary && s.novel) ({ act.novelMenu(s) }) else if (s.inLibrary) ({ act.seriesMenu(s, list) }) else null)
            }
            item {
                Column(Modifier.padding(horizontal = LumiShape.margin)) {
                    if (!s.author.isNullOrEmpty()) Txt("${if (s.novel) "Novel by" else "By"} ${s.author}", style = anek(17f, 600, lineHeight = 1.4f))
                    if (s.fromFiles) Box(Modifier.height(16.dp)) else Txt((if (s.status == SManga.ONGOING || s.status == SManga.UNKNOWN) list.rhythm() else null) ?: statusText(s.status), Modifier.padding(bottom = 16.dp), color = Lumi.colors.ink2)
                    if (entries != null && !s.fromFiles && (source == null || !source.on)) SourceOff(source, s.inLibrary)
                    else if (missing) Notice("Its file isn't on this phone.", Modifier.padding(bottom = 16.dp), "Add it again") { addFile?.invoke() }
                    else model.problem?.let {
                        val open = model.asksPerson
                        Notice(it, Modifier.padding(bottom = 16.dp), if (open) "Open it" else "Try again") { if (open) shell.open(Screen.Site(s.sourceId)) else model.refresh() }
                    }
                    if (s.marinating) Notice("Marinating. $unread of ${count(s.goal, "chapter")} saved up.", Modifier.padding(bottom = 16.dp), "Stop") { act.follow(s) }
                    else if (s.dropped) Notice("You dropped it ${ago(s.droppedAt).lowercase()}.", Modifier.padding(bottom = 16.dp), "Pick it up") { act.follow(s) }
                    if (s.inLibrary) {
                        if (!missing) ReadButton(list, s.ended, model.loading) { shell.open(Screen.Reader(it.id)) }
                        Toggles(s, act, addFile.takeIf { !missing })
                    } else if (!missing) {
                        // Below each other with large letters.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SlantButton("Add to library", { shell.askWhereYouAre(parts, s.id) }, Modifier.weight(1.25f))
                            SlantButton("Read later", { shell.saveForLater(parts, s.id) }, Modifier.weight(1f), kind = ButtonKind.Soft)
                        }
                        val first = list.nextUp() ?: list.firstOrNull()
                        if (first != null) {
                            val again = if (first.started) "Continue ${first.short}" else if (first === list.first()) "Read ${first.short} first" else "Read ${first.short}"
                            SlantButton(again, { shell.open(Screen.Reader(first.id)) }, Modifier.fillMaxWidth().padding(top = 8.dp), kind = ButtonKind.Soft)
                        }
                        Box(Modifier.height(16.dp))
                    }
                    Description(s)
                }
            }
            item {
                Hairline()
                val others = !s.fromFiles && entries.orEmpty().any { it.on && it.source.id != s.sourceId && it.source.isNovels == s.novel }
                val change = s.inLibrary && others
                if (s.fromFiles) {
                    Row2("Your files", if (missing) "Not on this phone" else "${count(files ?: 1, "EPUB file")}. Lumi keeps its own copy on this phone")
                } else Row2(
                    source?.source?.name ?: "Source removed",
                    if (change) "Loads from this source. Tap to change it" else "Loads from this source",
                    onClick = if (change) ({ shell.changeSource(parts, s) }) else null,
                ) { if (change) Icon(Icons.Next) }
                Hairline()
            }
            item { ChaptersHead(s, list, model) }
            if (s.novel && list.size > MANY_CHAPTERS) item(key = "go to") {
                val top = clockInsets.getTop(LocalDensity.current)
                GoToChapter(list) { c ->
                    window.goTo(c.position)
                    scope.launch { scroll.scrollToItem(3, -top) }
                }
            }
            if (s.novel && !window.newestFirst && from > 0) item(key = "earlier") { LinkButton("Earlier chapters", window::earlier, Modifier.padding(horizontal = LumiShape.margin)) }
            itemsIndexed(shown, key = { _, c -> c.id }) { i, c ->
                if (s.novel) {
                    val book = c.book
                    if (book != null && book != shown.getOrNull(i - 1)?.book) Txt("Book $book", Modifier.padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 4.dp).semantics { heading() }, anek(17f, 750))
                }
                ChapterRow(c, { shell.open(Screen.Reader(c.id)) }, { act.chapterMenu(c, first = c.position == 0, s.inLibrary && !s.resting, ownFile = s.fromFiles) }, dated = !s.fromFiles)
            }
            item { Box(Modifier.buttonRoom().height(30.dp)) }
        }
        StatusStrip { scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset < heroEnd }
    }
}

/** The switches below the main button. Novels have no pin, because their chapters stay anyway, and neither has what doesn't download. */
@Composable
private fun Toggles(s: Series, act: SeriesActions, onNext: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().padding(bottom = 18.dp).height(IntrinsicSize.Max),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    if (s.later) {
        Toggle(Icons.Bookmark, "Read later", true, Modifier.weight(1f)) { act.remove(s) }
        Toggle(Icons.Plus, "Add to library", false, Modifier.weight(1f)) { act.add(s) }
    } else Toggle(Icons.Check, "In library", true, Modifier.weight(1f)) { act.remove(s) }
    if (!s.novel && !s.resting) Toggle(Icons.Pin, if (s.pinned) "Pinned" else "Pin", s.pinned, Modifier.weight(1f)) { act.pin(s) }
    if (onNext != null) Toggle(Icons.Plus, "Add the next book", false, Modifier.weight(1f)) { onNext() }
    // The others stay quiet, whatever this says.
    else if (!s.fromFiles && s.pace == Pace.Following) Toggle(Icons.Bell, if (s.alerts) "Alerts on" else "Alerts off", s.alerts, Modifier.weight(1f)) { act.alerts(s) }
}

@Composable
private fun Toggle(icon: LumiIcon, text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Lumi.colors
    Column(
        modifier.fillMaxHeight().toggleable(on, null, null, role = Role.Switch) { onClick() }.background(if (on) c.blue else c.wash)
            .heightIn(min = 66.dp).padding(start = 4.dp, end = 4.dp, top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, color = if (on) c.onBlue else c.ink, on = on)
        Txt(text, style = anek(14f, 600), color = if (on) c.onBlue else c.ink, maxLines = 1)
    }
}

@Composable
private fun SourceOff(source: SourceEntry?, inLibrary: Boolean) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val end = if (inLibrary) "Only chapters on this phone will open." else "Its chapters won't open."
    if (source != null) {
        Notice("${source.source.name} is turned off. $end", Modifier.padding(bottom = 16.dp), "Turn on") {
            parts.scope.launch { parts.sources.setOn(source.source.id, true); shell.say("${source.source.name} is on.") }
        }
    } else {
        Notice("Its source is removed. $end", Modifier.padding(bottom = 16.dp), "Go to Sources") { shell.openTab(Screen.Sources) }
    }
}

@Composable
private fun Hero(s: Series, ink: Boolean, soaked: Float, onBack: () -> Unit, onMore: (() -> Unit)?) {
    val c = Lumi.colors
    Box(Modifier.fillMaxWidth().height(HERO)) {
        Box(
            Modifier.fillMaxSize().sharedCover(s.id).drawWithContent {
                drawContent()
                val w = LumiShape.artLine.toPx()
                drawLine(c.line, Offset(0f, size.height), Offset(size.width, size.height - SKEW.toPx()), w)
            }.clip(HeroShape),
        ) {
            if (s.novel && s.ownCover() == null && (s.coverUrl == null || s.look?.cover == CoverKind.Cloth)) Box(Modifier.fillMaxSize().background(s.coverCloth))
            else if (s.marinating) {
                val level = rising(soaked)
                Soaked({ level.value }, Modifier.fillMaxSize()) { fill, drawn -> SeriesArt(s, fill, drawn) }
            } else SeriesArt(s, Modifier.fillMaxSize(), if (ink) Drawn.Ink else Drawn.Colour)
            Shade(.7f)
        }
        BoxButton(Icons.Back, "Back", onBack, Modifier.clockRoom().padding(14.dp))
        if (onMore != null) BoxButton(Icons.More, "More options", onMore, Modifier.align(Alignment.TopEnd).clockRoom().padding(14.dp))
        val room = LocalConfiguration.current.screenWidthDp.dp * .8f
        CoverTitle(s.title, 56f, room, 190.dp, Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 58.dp).semantics { heading() })
    }
}

@Composable
private fun ReadButton(chapters: List<Chapter>, ended: Boolean, loading: Boolean, onRead: (Chapter) -> Unit) {
    val next = remember(chapters) { chapters.nextUp() }
    val wide = Modifier.fillMaxWidth().padding(bottom = 10.dp)
    when {
        next != null -> {
            val word = if (next.started) "Continue" else if (chapters.any { it.read }) "Read" else "Start"
            SlantButton("$word ${next.short}", { onRead(next) }, wide, icon = Icons.Play)
        }
        chapters.isNotEmpty() -> SlantButton("${if (ended) "Finished" else "Caught up"}. Read again from ${chapters.first().numberText ?: "the start"}", { onRead(chapters.first()) }, wide, kind = ButtonKind.Soft)
        loading -> SlantButton("Loading chapters", {}, wide, kind = ButtonKind.Soft, enabled = false)
    }
}

@Composable
private fun Description(s: Series) {
    if (s.description.isNullOrBlank()) return
    var more by remember { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    androidx.compose.foundation.text.BasicText(
        s.description,
        style = LumiType.body.copy(color = Lumi.colors.ink),
        maxLines = if (more) Int.MAX_VALUE else 3,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        onTextLayout = { if (!more) long = it.hasVisualOverflow },
    )
    if (more && !s.genres.isNullOrBlank()) Txt(s.genres, Modifier.padding(top = 8.dp), color = Lumi.colors.ink2)
    val link = long || more || !s.genres.isNullOrBlank()
    if (link) LinkButton(if (more) "Show less" else "Show more", { more = !more })
    Box(Modifier.height(if (link) 8.dp else 20.dp))
}

@Composable
private fun ChaptersHead(s: Series, chapters: List<Chapter>, model: SeriesModel) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Txt(if (chapters.isEmpty() && model.loading) "Chapters" else count(chapters.size, "chapter"), Modifier.semantics { heading() }, LumiType.heading)
            val unread = chapters.unread()
            val small = when {
                model.loading -> "Looking for new ones"
                chapters.isEmpty() -> "None yet"
                !s.inLibrary -> "Not in your library"
                s.later -> "Saved for later"
                unread == 0 -> "All read"
                else -> "$unread to read"
            }
            Txt(small, Modifier.padding(top = 2.dp), anek(14.5f, 500), Lumi.colors.ink2)
        }
        val list = model.novelList
        if (chapters.size > 1 && s.novel) {
            SlantButton(if (list.newestFirst) "Newest first" else if (s.inLibrary && list.atPlace) "From your place" else "Oldest first", { list.newestFirst = !list.newestFirst }, icon = Icons.Sort, kind = ButtonKind.Soft, compact = true)
        } else if (chapters.size > 1) {
            SlantButton(if (model.oldestFirst) "Oldest first" else "Newest first", { model.oldestFirst = !model.oldestFirst }, icon = Icons.Sort, kind = ButtonKind.Soft, compact = true)
        }
    }
}

@Composable
private fun ChapterRow(chapter: Chapter, onClick: () -> Unit, onMore: () -> Unit, dated: Boolean = true) {
    val c = Lumi.colors
    val color = if (chapter.read) c.ink2 else c.ink
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).heightIn(min = 64.dp).padding(start = 18.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChapterNumber(chapter, color)
        Column(Modifier.weight(1f)) {
            Txt(chapter.title, style = if (chapter.read) anek(17f, 450, lineHeight = 1.25f) else LumiType.row, color = color, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (chapter.fresh) NewTag()
                if (chapter.started || dated) Txt(if (chapter.started) "${(chapter.progress * 100).toInt()}% read" else ago(chapter.uploadedAt), style = LumiType.small, color = c.ink2)
                if (chapter.download == DownloadState.Done) {
                    Icon(Icons.Phone, size = 15.dp, color = c.blueInk)
                    Txt("On phone", style = LumiType.small, color = c.ink2)
                }
            }
            if (chapter.started) {
                Box(Modifier.padding(top = 6.dp).widthIn(max = 210.dp).fillMaxWidth().height(4.dp).background(c.hair)) {
                    Box(Modifier.fillMaxWidth(chapter.progress).height(4.dp).background(c.blueInk))
                }
            }
        }
        IconButton(Icons.More, "Options for ${chapter.short}", onMore, color = c.ink2)
    }
}

private fun statusText(status: Int) = when (status) {
    SManga.ONGOING -> "Ongoing"
    SManga.COMPLETED, SManga.PUBLISHING_FINISHED -> "Finished"
    SManga.CANCELLED -> "Cancelled"
    SManga.ON_HIATUS -> "On a break"
    else -> "Not known if it's still going"
}
