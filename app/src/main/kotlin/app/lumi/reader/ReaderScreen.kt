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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import app.lumi.data.friendlyMessage
import app.lumi.lumi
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

@Composable
fun ReaderScreen(chapterId: Long) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val model = viewModel { ReaderModel(parts, chapterId) }
    val saved by parts.reader.now.collectAsStateWithLifecycle()
    val prefs = saved ?: return
    val list = rememberLazyListState()
    val strip = remember(model, list) { StripState(list, model) }
    // Only the chapter matters to the bars, not every pixel scrolled.
    val section by remember(strip) { derivedStateOf { strip.now?.section ?: model.sections.firstOrNull() } }

    Immersive(hideBars = !model.controls, keepOn = prefs.keepScreenOn || model.auto)
    LaunchedEffect(section, model.controls, section?.images?.size) { if (model.controls) section?.let { model.makeThumbs(it) } }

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
            if (model.sections.any { it.startAt != null }) PencilSketch(PageFrame, Modifier.fillMaxWidth().aspectRatio(412f / 560f))
            Strip(model, strip, prefs) { EndOfChapter(model, it, prefs) }
        }

        val time = if (Lumi.calm) 0 else 240
        AnimatedVisibility(!model.controls, Modifier.align(Alignment.TopEnd), enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) { Thread(strip) }
        AnimatedVisibility(
            model.controls && section?.pages != null,
            Modifier.align(Alignment.TopEnd).statusBarsPadding().navigationBarsPadding().padding(top = 74.dp, bottom = 78.dp, end = 8.dp),
            enter = slideInHorizontally(tween<IntOffset>(time, easing = LumiMotion.ease)) { it * 13 / 10 },
            exit = slideOutHorizontally(tween<IntOffset>(time, easing = LumiMotion.ease)) { it * 13 / 10 },
        ) { section?.let { ChapterMap(strip, it) } }
        AnimatedVisibility(
            model.controls,
            enter = slideInVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { -it },
            exit = slideOutVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { -it },
        ) {
            val series = model.series
            TopBar(section?.chapter, series?.title.orEmpty(), shell::back, onSeries = {
                if (series == null) return@TopBar
                if (shell.comesFrom(series.id)) shell.back() else shell.swap(Screen.Series(series.id))
            }, onSettings = { shell.showSheet(clear = true) { ReaderSettingsSheet() } })
        }
        AnimatedVisibility(
            model.controls,
            Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { it },
            exit = slideOutVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { it },
        ) {
            BottomBar(model, section) {
                shell.showSheet(scrolling = false) {
                    ChapterList(model.chapters, section?.chapter?.id) { shell.hideSheet(); model.show(it) }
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
