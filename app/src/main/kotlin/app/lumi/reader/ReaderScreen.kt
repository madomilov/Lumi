package app.lumi.reader

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import app.lumi.ui.components.buttonRoom
import androidx.compose.foundation.layout.padding
import app.lumi.ui.components.clockRoom
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import app.lumi.data.ReaderSettings
import app.lumi.data.friendlyMessage
import app.lumi.lumi
import app.lumi.novels.TextScreen
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.PencilSketch
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.LumiType

/** Opens a chapter. What it looks like depends on whether it's pages or text. */
@Composable
fun ReaderScreen(opened: Long) {
    val parts = LocalContext.current.lumi
    // The chapter on screen, to come back to it when Android closed Lumi meanwhile.
    var here by rememberSaveable { mutableLongStateOf(opened) }
    val chapterId = remember { here }
    val saved by parts.reader.now.collectAsStateWithLifecycle()
    val prefs = saved ?: return
    val novel by produceState<Boolean?>(null) { value = parts.database.chapters().get(chapterId)?.let { parts.database.series().get(it.seriesId) }?.novel == true }
    when (novel) {
        null -> Box(Modifier.fillMaxSize().background(prefs.background.colours.first))
        true -> TextScreen(chapterId, prefs) { here = it }
        false -> PagesScreen(chapterId, prefs) { here = it }
    }
}

@Composable
private fun PagesScreen(chapterId: Long, prefs: ReaderSettings, onChapter: (Long) -> Unit) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val model = viewModel { ReaderModel(parts, chapterId) }
    val list = rememberLazyListState()
    val strip = remember(model, list) { PageStrip(list, model) }
    val section = model.sections.let { all -> strip.section ?: all.firstOrNull() }
    LaunchedEffect(section, model.controls, section?.images?.size) { if (model.controls) section?.let { model.makeThumbs(it) } }

    val frame = @Composable { PencilSketch(PageFrame, Modifier.fillMaxWidth().aspectRatio(412f / 560f)) }
    ReaderFrame(model, strip, prefs, onChapter, onSettings = { shell.showSheet(clear = true) { ReaderSettingsSheet() } }, map = { PagesMap(strip, it) }) {
        if (model.sections.any { it.startAt != null }) frame()
        Strip(model, strip, prefs) { EndOfChapter(model, it, prefs, frame) }
    }
}

/** The bars, the map and the problems around a strip, whatever is in it. */
@Composable
fun <S : OpenChapter> ReaderFrame(
    model: Reading<S>,
    strip: StripState<S>,
    prefs: ReaderSettings,
    onChapter: (Long) -> Unit,
    onSettings: () -> Unit,
    map: @Composable (S) -> Unit,
    mapShown: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val shell = LocalShell.current
    // Only the chapter matters to the bars, not every pixel scrolled.
    val section = strip.section ?: model.sections.firstOrNull()
    LaunchedEffect(strip) { snapshotFlow { strip.section?.chapter?.let(model::idOf) }.collect { if (it != null) onChapter(it) } }
    Immersive(hideBars = !model.controls, keepOn = prefs.keepScreenOn || model.auto)

    val (back, front) = prefs.background.colours
    Box(Modifier.fillMaxSize().background(back)) {
        val problem = model.problem
        if (problem != null) {
            Column(Modifier.align(Alignment.Center).padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("This chapter won't open", Modifier.padding(bottom = 6.dp), LumiType.sheetTitle, front)
                Txt(friendlyMessage(problem), Modifier.padding(bottom = 18.dp), color = front)
                SlantButton("Try again", model::start, icon = Icons.Refresh, colours = front to back)
                LinkButton("Go back", shell::back, color = front)
            }
        } else {
            content()
        }

        val time = if (Lumi.calm) 0 else 240
        AnimatedVisibility(!model.controls, Modifier.align(Alignment.TopEnd), enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) { Thread(strip) }
        AnimatedVisibility(
            model.controls && mapShown && section?.ready == true,
            Modifier.align(Alignment.TopEnd).clockRoom().buttonRoom().padding(top = 74.dp, bottom = 78.dp, end = 8.dp),
            enter = slideInHorizontally(tween<IntOffset>(time, easing = LumiMotion.ease)) { it * 13 / 10 },
            exit = slideOutHorizontally(tween<IntOffset>(time, easing = LumiMotion.ease)) { it * 13 / 10 },
        ) { section?.takeIf { it.ready }?.let { map(it) } }
        AnimatedVisibility(
            model.controls,
            enter = slideInVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { -it },
            exit = slideOutVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { -it },
        ) {
            val series = model.series
            TopBar(section?.chapter, series?.title.orEmpty(), shell::back, onSeries = {
                if (series == null) return@TopBar
                if (shell.comesFrom(series.id)) shell.back() else shell.swap(Screen.Series(series.id))
            }, onSettings = onSettings)
        }
        AnimatedVisibility(
            model.controls,
            Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { it },
            exit = slideOutVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { it },
        ) {
            BottomBar(model, section) {
                shell.showSheet(scrolling = false) {
                    ChapterList(model.chapters, section?.chapter?.id, find = model.series?.novel == true) {
                        shell.hideSheet()
                        if (it.id != section?.chapter?.id) model.jump(it)
                    }
                }
            }
        }
    }
}

/** Uses the whole screen while reading. */
@Composable
private fun Immersive(hideBars: Boolean, keepOn: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    val bars = remember(window) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(hideBars) {
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideBars) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(window) { onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) } }
    DisposableEffect(view, keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }
}
