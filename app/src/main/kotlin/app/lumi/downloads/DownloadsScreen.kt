package app.lumi.downloads

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.Series
import app.lumi.data.count
import app.lumi.data.megabytes
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.library.SeriesActions
import app.lumi.library.Sides
import app.lumi.lumi
import app.lumi.novels.Leaves
import app.lumi.novels.emptyLeaves
import app.lumi.novels.fromFiles
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.EmptyPage
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.Notice
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SectionTitle
import app.lumi.ui.components.SeriesArt
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.SwitchRow
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlinx.coroutines.launch

private const val CELLS = 5

/** Five empty boxes. */
private val emptyCells = Pencil(
    376f, 140f,
    bold = List(CELLS) { i -> "M${i * 76 + 3} 5L${i * 76 + 68} 3L${i * 76 + 69} 136L${i * 76 + 2} 137Z" },
    light = List(CELLS) { i -> "M${i * 76} 8L${i * 76 + 72} 5M${i * 76 + 6} 0L${i * 76 + 5} 140" },
)

@Composable
fun DownloadsScreen() {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val model = viewModel { DownloadsModel(parts) }
    val state by model.state.collectAsStateWithLifecycle()
    val s = state ?: return
    val novels = s.novels
    if (s.series.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            PageTop("Downloads")
            Sides(novels, Modifier.padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 14.dp).fillMaxWidth())
            if (novels) EmptyPage(emptyLeaves, "Nothing to keep ready", "Once you follow a novel, Lumi downloads its next ${s.ahead} chapters over Wi-Fi. A novel is small, so chapters you've read stay too.") {
                SlantButton(if (s.hasSources) "Find a novel" else "Go to Sources", { shell.openTab(if (s.hasSources) Screen.Search else Screen.Sources) }, kind = ButtonKind.Soft)
            } else EmptyPage(emptyCells, "Nothing to keep ready", "Once you follow a series, Lumi downloads its next 5 chapters over Wi-Fi and deletes each one after you read it.") {
                SlantButton(if (s.hasSources) "Find a series" else "Go to Sources", { shell.openTab(if (s.hasSources) Screen.Search else Screen.Sources) }, kind = ButtonKind.Soft)
            }
        }
        return
    }
    val act = remember(shell) { SeriesActions(parts, shell) }
    val progress by parts.downloads.progress.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            PageTop("Downloads") {
                SlantButton(
                    if (s.paused) "Resume" else "Pause", { model.change { it.copy(downloadsPaused = !it.downloadsPaused) } },
                    icon = if (s.paused) Icons.Play else Icons.Pause, kind = ButtonKind.Soft, compact = true,
                )
            }
        }
        item { Sides(novels, Modifier.padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 14.dp).fillMaxWidth()) }
        item {
            androidx.compose.foundation.text.BasicText(
                buildAnnotatedString {
                    append(if (novels) "The next ${s.ahead} chapters of each novel, ready offline. Read ones stay. " else "The next 5 chapters of each series, ready offline. Each one is deleted after you read it. ")
                    withStyle(SpanStyle(Lumi.colors.ink, fontWeight = FontWeight(650))) { append(megabytes(s.bytes)) }
                    append(" on this phone.")
                },
                Modifier.padding(horizontal = LumiShape.margin),
                LumiType.body.copy(color = Lumi.colors.ink2),
            )
        }
        if (s.full) item { Notice("This phone is almost full, so downloads have stopped.", Modifier.padding(horizontal = LumiShape.margin, vertical = 10.dp)) }
        item {
            SwitchRow("Only over Wi-Fi", if (s.wifiOnly) "Waits when you leave Wi-Fi" else "Also uses mobile data", s.wifiOnly, { on -> model.change { it.copy(wifiOnly = on) } }, Modifier.padding(top = 8.dp))
        }
        items(s.series.filter { it.next.isNotEmpty() && !it.series.fromFiles }, key = { it.series.id }) { row ->
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).heightIn(min = 44.dp).tap { shell.open(Screen.Series(row.series.id)) }, verticalArrangement = Arrangement.Center) {
                        Txt(row.series.title, style = LumiType.row, maxLines = 2)
                        Txt(row.line, style = LumiType.small, color = Lumi.colors.ink2)
                    }
                    IconButton(Icons.More, "Options for ${row.series.title}", { act.downloadsMenu(row.series) }, color = Lumi.colors.ink2)
                }
                if (novels) Leaves(row.series, row.next, s.ahead) else Cells(row.series, row.next, progress) { shell.open(Screen.Reader(it.id)) }
            }
        }
        if (novels) {
            val files = s.series.filter { it.series.fromFiles }
            if (files.isNotEmpty()) item { SectionTitle("Your files") }
            items(files, key = { "file ${it.series.id}" }) { row ->
                Row2(row.series.title, "Always on this phone", onClick = { shell.open(Screen.Series(row.series.id)) })
            }
            return@LazyColumn
        }
        item { SectionTitle("Pinned") }
        val pinned = s.series.filter { it.series.pinned }
        if (pinned.isEmpty()) {
            item { Txt("Pin a series on its page to keep its chapters here after you read them.", Modifier.padding(horizontal = LumiShape.margin), color = Lumi.colors.ink2) }
        }
        items(pinned, key = { "pin ${it.series.id}" }) { row ->
            Row2(row.series.title, "${count(row.kept, "chapter")} kept, ${megabytes(row.bytes)}", onClick = { shell.open(Screen.Series(row.series.id)) }) {
                LinkButton("Unpin", { act.pin(row.series) })
            }
        }
    }
}

/** One box for each of the next chapters. The art of the series fills them from the top as they load. */
@Composable
private fun Cells(series: Series, next: List<Chapter>, progress: Map<Long, Float>, onRead: (Chapter) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().height(124.dp)) {
    val c = Lumi.colors
    val gap = 5.dp
    val fills = List(CELLS) { i ->
        val chapter = next.getOrNull(i)
        val to = when (chapter?.download) {
            DownloadState.Done -> 1f
            DownloadState.Running -> progress[chapter.id] ?: 0f
            else -> 0f
        }
        animateFloatAsState(to, tween(if (Lumi.calm) 0 else 300), label = "fill")
    }
    fun cell(size: Size, i: Int, space: Float): Rect {
        val w = (size.width - (CELLS - 1) * space) / CELLS
        return Rect(Offset(i * (w + space), 0f), Size(w, size.height))
    }
    // One picture behind all five, cut to the parts that are there.
    SeriesArt(
        series,
        Modifier.fillMaxSize().drawWithContent {
            val shown = Path()
            fills.forEachIndexed { i, f -> if (f.value > 0f) shown.addRect(cell(size, i, gap.toPx()).let { it.copy(bottom = it.height * f.value) }) }
            clipPath(shown) { this@drawWithContent.drawContent() }
        },
        wide = true,
    )
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        repeat(CELLS) { i ->
            val chapter = next.getOrNull(i)
            val done = fills[i].value >= 1f
            val box = Modifier.weight(1f).fillMaxHeight().drawBehind {
                if (done) {
                    val w = LumiShape.border.toPx()
                    if (!c.night) drawRect(c.ink, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w))
                } else {
                    val w = 1.7.dp.toPx()
                    val dash = PathEffect.dashPathEffect(floatArrayOf(3 * w, 2 * w))
                    drawRect(c.pencil, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), if (chapter == null) .35f else 1f, Stroke(w, pathEffect = dash))
                }
            }
            if (chapter == null) Box(box) else Box(
                box.tap { onRead(chapter) }.semantics { contentDescription = "Read ${chapter.short}" },
                contentAlignment = Alignment.BottomStart,
            ) {
                chapter.numberText?.let { Txt(it, Modifier.padding(if (done && !c.night) LumiShape.border else 1.7.dp).background(c.paper).padding(start = 7.dp, end = 7.dp, top = 5.dp, bottom = 2.dp), anek(15f, 750, lineHeight = 1f), maxLines = 1) }
            }
        }
    }
}
