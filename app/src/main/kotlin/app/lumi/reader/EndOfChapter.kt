package app.lumi.reader

import app.lumi.data.Pace
import app.lumi.novels.BookArt
import app.lumi.ui.components.SeriesArt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.data.wantsPerson
import app.lumi.library.askWhereYouAre
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import app.lumi.ui.components.buttonRoom
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lumi.data.ReaderBackground
import app.lumi.data.ReaderSettings
import app.lumi.data.SourceMissing
import app.lumi.data.count
import app.lumi.data.friendlyMessage
import app.lumi.data.rhythm
import app.lumi.data.short
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.LumiIcon
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The background, and what's written on it. */
val ReaderBackground.colours: Pair<Color, Color>
    get() = when (this) {
        ReaderBackground.White -> Color.White to Ink
        ReaderBackground.Grey -> Color(0xFF4A4A52) to Color.White
        ReaderBackground.Black -> Color.Black to Color.White
    }

/** What comes after a chapter's pages. Also stands in for the pages while they load, and when they can't. */
@Composable
fun <S : OpenChapter> EndOfChapter(model: Reading<S>, section: S, prefs: ReaderSettings, waiting: @Composable () -> Unit) {
    val problem = section.problem
    val next = model.after(section.chapter)
    when {
        problem != null -> Blocked(problem, section, model, prefs)
        !section.ready -> waiting()
        next != null -> Page(prefs) { front, button ->
            Title("End of ${section.chapter.short}", front)
            val done = when {
                !section.read || model.series?.inLibrary != true -> ""
                !section.onPhone -> "Marked as read. "
                model.series?.novel == true -> "Read. It stays on this phone. "
                model.series?.pinned == true -> "Kept on this phone, because it's pinned. "
                else -> "Read and deleted from this phone. "
            }
            val more = if (prefs.flowIntoNext) "Keep scrolling for the next one." else ""
            Words(done + more, front)
            button("Read ${next.short}", null) { model.show(next) }
        }
        else -> Newest(model, section, prefs)
    }
}

/** After the newest chapter: the cover turns from colour to ink, like its panel in the library. */
@Composable
private fun Newest(model: Reading<*>, section: OpenChapter, prefs: ReaderSettings) {
    val shell = LocalShell.current
    val parts = LocalContext.current.lumi
    val series = model.series ?: return
    val settings by parts.settings.data.collectAsStateWithLifecycle(null)
    val alerts = series.alerts && settings?.alerts != false
    val marinating = series.inLibrary && series.pace == Pace.Marinating && !series.ended
    val finished = series.status == SManga.COMPLETED || series.status == SManga.PUBLISHING_FINISHED
    val left = model.chapters.count { !it.read && it.id != section.chapter.id }
    var inked by remember { mutableStateOf(false) }
    LaunchedEffect(section.read, left) {
        if (section.read && series.inLibrary && left == 0) { delay(500); inked = true } else inked = false
    }
    Page(prefs) { front, button ->
        val frame = Modifier.padding(bottom = 22.dp).size(190.dp, 262.dp).border(LumiShape.border, front).padding(LumiShape.border)
        val drawn = if (inked) Drawn.Ink else Drawn.Colour
        if (series.novel) BookArt(series, frame, drawn) else SeriesArt(series, frame, drawn)
        Title(
            when {
                left > 0 || !series.inLibrary && !finished -> "Latest chapter read"
                finished -> "You finished it"
                else -> "You're caught up"
            },
            front,
        )
        val every = model.chapters.rhythm()
        Words(
            when {
                left > 0 -> "${count(left, "earlier chapter")} still to read."
                finished -> "${series.title} ends here, after ${count(model.chapters.size, "chapter")}."
                marinating -> "Now it marinates again, until there are ${count(series.goal, "new chapter")}."
                else -> listOfNotNull(every?.let { "$it." }, "Lumi will tell you when the next one lands.".takeIf { series.inLibrary && alerts && !series.dropped && parts.alerts.allowed }).joinToString(" ")
            },
            front,
        )
        if (!finished && series.inLibrary && !alerts && series.pace == Pace.Following) button("Tell me about new chapters", Icons.Bell) { model.setAlerts(true) }
        if (!series.inLibrary) button("Add to library", Icons.Plus) { shell.askWhereYouAre(parts, series.id) }
        LinkButton("Back to library", shell::backToLibrary, color = front)
    }
}

@Composable
private fun <S : OpenChapter> Blocked(problem: Throwable, section: S, model: Reading<S>, prefs: ReaderSettings) {
    val shell = LocalShell.current
    val parts = LocalContext.current.lumi
    val scope = rememberCoroutineScope()
    val screen = LocalConfiguration.current.screenHeightDp
    Page(prefs, Modifier.heightIn(min = (screen * .88f).dp).padding(top = (screen * .24f).dp)) { front, button ->
        val source = if (problem is SourceMissing) parts.sources.entries.value.orEmpty().find { it.source.id == model.series?.sourceId } else null
        if (problem is SourceMissing) {
            Title("${section.chapter.short.replaceFirstChar { it.uppercase() }} isn't on this phone", front)
            Words(if (source == null) "Its source is removed, so Lumi can't load it." else "${source.source.name} is turned off, so Lumi can't load it.", front)
            if (source != null) button("Turn on ${source.source.name}", null) { scope.launch { parts.sources.setOn(source.source.id, true); model.retry(section) } }
        } else {
            Title("This chapter won't open", front)
            Words(friendlyMessage(problem), front)
            val site = model.series?.sourceId?.takeIf { problem.wantsPerson }
            if (site != null) button("Open the site", null) { shell.open(Screen.Site(site)) }
            else button("Try again", Icons.Refresh) { model.retry(section) }
        }
        LinkButton("Go back", shell::back, color = front)
    }
}

@Composable
private fun Page(
    prefs: ReaderSettings,
    modifier: Modifier = Modifier,
    content: @Composable (front: Color, button: @Composable (String, LumiIcon?, () -> Unit) -> Unit) -> Unit,
) {
    val (back, front) = prefs.background.colours
    Column(
        Modifier.fillMaxWidth().background(back).then(modifier).padding(start = 26.dp, end = 26.dp, top = 44.dp, bottom = 56.dp).buttonRoom(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        content(front) { text, icon, onClick -> SlantButton(text, onClick, icon = icon, colours = front to back) }
    }
}

@Composable
private fun Title(text: String, color: Color) = Txt(text, Modifier.semantics { heading() }, LumiType.sheetTitle, color, align = TextAlign.Center)

@Composable
private fun Words(text: String, color: Color) = Box(Modifier.padding(bottom = 12.dp)) {
    if (text.isNotBlank()) Txt(text.trim(), Modifier.widthIn(max = 300.dp), color = color.copy(alpha = .86f), align = TextAlign.Center)
}
