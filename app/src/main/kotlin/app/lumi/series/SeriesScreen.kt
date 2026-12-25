package app.lumi.series

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumi.data.Chapter
import app.lumi.data.Series
import app.lumi.data.ago
import app.lumi.data.count
import app.lumi.data.nextUp
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.BoxButton
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.CoverArt
import app.lumi.ui.components.CoverTitle
import app.lumi.ui.components.Hairline
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.NewTag
import app.lumi.ui.components.Notice
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.sharedCover
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import eu.kanade.tachiyomi.source.model.SManga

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
        Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) { BoxButton(Icons.Back, "Back", shell::back, Modifier.statusBarsPadding().padding(14.dp)) }
        return
    }
    val shown = remember(list, model.oldestFirst) { if (model.oldestFirst) list else list.asReversed() }

    LazyColumn(Modifier.fillMaxSize().background(Lumi.colors.paper)) {
        item { Hero(s, shell::back) }
        item {
            Column(Modifier.padding(horizontal = LumiShape.margin)) {
                if (!s.author.isNullOrEmpty()) Txt("By ${s.author}", style = anek(17f, 600, lineHeight = 1.4f))
                Txt(statusText(s.status), Modifier.padding(bottom = 16.dp), color = Lumi.colors.ink2)
                model.problem?.let { Notice(it, Modifier.padding(bottom = 16.dp), "Try again", model::refresh) }
                ReadButton(list, model.loading) { shell.open(Screen.Reader(it.id)) }
                Description(s)
            }
        }
        item {
            Hairline()
            Row2(parts.sources.name(s.sourceId) ?: "Source removed", "Loads from this source")
            Hairline()
        }
        item { ChaptersHead(list, model) }
        items(shown, key = { it.id }) { c -> ChapterRow(c) { shell.open(Screen.Reader(c.id)) } }
        item { Box(Modifier.navigationBarsPadding().height(30.dp)) }
    }
}

@Composable
private fun Hero(s: Series, onBack: () -> Unit) {
    val c = Lumi.colors
    Box(Modifier.fillMaxWidth().height(HERO)) {
        Box(
            Modifier.fillMaxSize().sharedCover(s.id).drawWithContent {
                drawContent()
                val w = LumiShape.artLine.toPx()
                drawLine(c.line, Offset(0f, size.height - w / 2), Offset(size.width, size.height - SKEW.toPx() - w / 2), w)
            }.clip(HeroShape),
        ) { CoverArt(s.coverUrl, s.sourceId, Modifier.fillMaxSize(), cropX = s.cropX, cropY = s.cropY) }
        BoxButton(Icons.Back, "Back", onBack, Modifier.statusBarsPadding().padding(14.dp))
        CoverTitle(s.title, 46f, Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 58.dp, end = 60.dp).semantics { heading() })
    }
}

@Composable
private fun ReadButton(chapters: List<Chapter>, loading: Boolean, onRead: (Chapter) -> Unit) {
    val next = remember(chapters) { chapters.nextUp() }
    val wide = Modifier.fillMaxWidth().padding(bottom = 16.dp)
    when {
        next != null -> {
            val word = if (next.started) "Continue" else if (chapters.any { it.read }) "Read" else "Start"
            SlantButton("$word ${next.short}", { onRead(next) }, wide, icon = Icons.Play)
        }
        chapters.isNotEmpty() -> SlantButton("Read again from ${chapters.first().short}", { onRead(chapters.first()) }, wide, kind = ButtonKind.Soft)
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
private fun ChaptersHead(chapters: List<Chapter>, model: SeriesModel) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Txt(if (chapters.isEmpty() && model.loading) "Chapters" else count(chapters.size, "chapter"), Modifier.semantics { heading() }, LumiType.heading)
            val unread = chapters.count { !it.read }
            val small = when {
                model.loading -> "Looking for new ones"
                chapters.isEmpty() -> "None yet"
                unread == 0 -> "All read"
                else -> "$unread to read"
            }
            Txt(small, Modifier.padding(top = 2.dp), anek(14.5f, 500), Lumi.colors.ink2)
        }
        if (chapters.size > 1) {
            SlantButton(if (model.oldestFirst) "Oldest first" else "Newest first", { model.oldestFirst = !model.oldestFirst }, icon = Icons.Sort, kind = ButtonKind.Soft, compact = true)
        }
    }
}

@Composable
private fun ChapterRow(chapter: Chapter, onClick: () -> Unit) {
    val c = Lumi.colors
    val color = if (chapter.read) c.ink2 else c.ink
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).heightIn(min = 64.dp).padding(start = 18.dp, end = 18.dp, top = 9.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val number = chapter.numberText.orEmpty()
        // Long numbers such as 1234.5 get smaller instead of pushing the title away.
        val size = if (number.length <= 4) 25f else 100f / number.length
        val style = if (chapter.read) anek(size, 450, 85f, 1f) else anek(size, 800, 85f, 1f)
        Txt(number, Modifier.width(52.dp).padding(top = 4.dp), style.copy(fontFeatureSettings = "tnum"), color, maxLines = 1, align = TextAlign.End)
        Column(Modifier.weight(1f)) {
            Txt(chapter.title, style = if (chapter.read) anek(17f, 450, lineHeight = 1.25f) else LumiType.row, color = color, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (chapter.fresh) NewTag()
                Txt(if (chapter.started) "${(chapter.progress * 100).toInt()}% read" else ago(chapter.uploadedAt), style = LumiType.small, color = c.ink2)
            }
            if (chapter.started) {
                Box(Modifier.padding(top = 6.dp).widthIn(max = 210.dp).fillMaxWidth().height(4.dp).background(c.hair)) {
                    Box(Modifier.fillMaxWidth(chapter.progress).height(4.dp).background(c.blueInk))
                }
            }
        }
    }
}

private fun statusText(status: Int) = when (status) {
    SManga.ONGOING -> "Ongoing"
    SManga.COMPLETED, SManga.PUBLISHING_FINISHED -> "Finished"
    SManga.CANCELLED -> "Cancelled"
    SManga.ON_HIATUS -> "On a break"
    else -> "Not known if it's still going"
}
