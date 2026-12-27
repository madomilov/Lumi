package app.lumi.reader

import kotlinx.coroutines.flow.sample
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import kotlin.math.abs
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleStartEffect
import app.lumi.data.ReaderSettings
import app.lumi.ui.theme.Lumi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * What happens while a strip scrolls, whether it's pages or text: the next chapter joins, the place is saved, a chapter
 * counts as read, and the strip can move by itself.
 *
 * @param speed of scrolling by itself, in dp per second
 * @param moving whether it's moved some other way than by its list
 */
@OptIn(FlowPreview::class)
@Composable
fun <S : OpenChapter> Scrolling(model: Reading<S>, strip: StripState<S>, prefs: ReaderSettings, speed: Float, moving: () -> Boolean = { false }) {
    val settings by rememberUpdatedState(prefs)
    val pace by rememberUpdatedState(speed)
    val density = LocalDensity.current
    val list = strip.list

    // Next, previous and the chapter list.
    LaunchedEffect(strip) {
        snapshotFlow { model.goTo }.collect { if (it != null) { if (it.startAt == null) strip.start(it); model.goTo = null } }
    }
    // Starts the next chapter before this one ends.
    LaunchedEffect(strip) {
        snapshotFlow {
            val last = model.sections.lastOrNull()
            val now = strip.now
            settings.flowIntoNext && last?.ready == true && last.startAt == null && now?.section === last && now.y + strip.screen * 2.5f > last.height
        }.distinctUntilChanged().collect { if (it) model.flow() }
    }
    // Chapters far above the screen go, but never in the middle of a swipe, because that would stop it.
    LaunchedEffect(strip) {
        snapshotFlow { strip.topSection.takeIf { model.auto || !list.isScrollInProgress && !moving() && !strip.dragging } to model.sections.size }
            .collect { (section, _) -> if (section != null) model.arrived(section) }
    }
    // The map only looks around. Where it's let go counts, once the strip got there.
    var looking by remember(strip) { mutableStateOf(false) }
    LaunchedEffect(strip) {
        snapshotFlow { strip.dragging }.collectLatest { if (it) looking = true else { repeat(2) { withFrameNanos { } }; looking = false } }
    }
    LaunchedEffect(strip) {
        snapshotFlow {
            val now = strip.now
            model.sections.filter { s ->
                // The bottom of the strip came on screen, or is already above it.
                when {
                    now == null || !s.ready || s.startAt != null -> false
                    strip.dragging || looking -> false
                    now.section === s -> now.y + strip.screen * 1.01f >= s.height && s.complete && s.untouched == null
                    else -> model.sections.indexOf(s) < model.sections.indexOf(now.section)
                }
            }
        }.distinctUntilChanged().collect { it.forEach(model::finished) }
    }
    LaunchedEffect(strip) {
        snapshotFlow { list.isScrollInProgress || moving() || strip.dragging }.filter { it }.collect { model.sections.forEach { it.untouched = null } }
    }
    fun save() {
        val now = strip.now ?: return
        val s = now.section
        if (s.ready) model.save(s, s.placeAt(now.y.coerceIn(0f, s.height)), strip.progress(now), scrolled = now.y > strip.screen * 1.5f)
    }
    LaunchedEffect(strip) { snapshotFlow { strip.now }.debounce(400).collect { save() } }
    // Scrolling by itself never pauses, and Android may close Lumi without a word.
    LaunchedEffect(strip) { snapshotFlow { strip.now }.sample(3_000).collect { if (model.auto) save() } }
    // Not for every pixel, because this only has to know which chapter it is and that someone is there.
    LaunchedEffect(strip) { snapshotFlow { strip.now }.sample(2_000).collect { model.seen(it?.section) } }
    val glass = LocalResources.current.displayMetrics.ydpi
    LaunchedEffect(strip) {
        var last = strip.now
        snapshotFlow { strip.now }.collect { now ->
            val before = last
            last = now
            // Jumping somewhere isn't scrolling, and neither is a page that turns out higher once it's loaded.
            if (now == null || before?.section !== now.section || strip.dragging || !list.isScrollInProgress && !moving()) return@collect
            val screens = abs(now.y - before.y) / strip.screen
            if (screens < 1f) model.moved(now.section, screens * strip.view.height / glass * .0254f)
        }
    }
    LifecycleStartEffect(strip) {
        model.seen(strip.section)
        onStopOrDispose { save(); model.rest() }
    }

    LaunchedEffect(strip) {
        snapshotFlow { list.isScrollInProgress || moving() }.filter { it }.collect { model.controls = false }
    }
    LaunchedEffect(model.auto) {
        if (!model.auto) return@LaunchedEffect
        while (true) {
            try {
                list.scroll {
                    var last = withFrameNanos { it }
                    while (true) {
                        val now = withFrameNanos { it }
                        scrollBy((now - last) / 1e9f * pace * density.density)
                        last = now
                        if (!list.canScrollForward) break
                    }
                }
                model.auto = false
                model.controls = true
                return@LaunchedEffect
            } catch (e: CancellationException) {
                // A finger moved the strip. Goes on from there once it lets go.
                currentCoroutineContext().ensureActive()
                // At least one frame, because a finger can hold the strip before it counts as scrolling.
                do withFrameNanos { } while (list.isScrollInProgress)
            }
        }
    }
}

/** A tap shows or hides the controls, or moves the strip when that's switched on. */
@Composable
fun Modifier.readerTaps(model: Reading<*>, strip: StripState<*>, prefs: ReaderSettings, onDoubleTap: ((Offset) -> Unit)? = null): Modifier {
    val calm = Lumi.calm
    val scope = rememberCoroutineScope()
    val settings by rememberUpdatedState(prefs)
    val twice by rememberUpdatedState(onDoubleTap)
    val list = strip.list
    fun toggle() {
        if (model.auto) { model.auto = false; model.controls = true } else model.controls = !model.controls
    }
    return semantics { onClick("Show or hide the controls") { toggle(); true } }
        // A strip that scrolls by itself takes every touch as a hand on it, so a tap has to be caught earlier.
        .pointerInput(strip) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!model.auto) return@awaitEachGesture
                val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val c = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                        if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull null
                        if (!c.pressed) return@withTimeoutOrNull c
                    }
                    @Suppress("UNREACHABLE_CODE") null
                }
                if (up != null) { up.consume(); toggle() }
            }
        }
        .pointerInput(strip, onDoubleTap == null) {
            detectTapGestures(
                onDoubleTap = if (onDoubleTap == null) null else { p -> twice?.invoke(p) },
                onTap = { p ->
                    val y = p.y / size.height
                    if (settings.tapToMove && !model.auto && !model.controls && (y < .25f || y > .75f)) {
                        val by = (if (y > .5f) 1 else -1) * size.height * .78f
                        scope.launch { if (calm) list.scroll { scrollBy(by) } else list.animateScrollBy(by) }
                    } else {
                        toggle()
                    }
                },
            )
        }
}

/** Warm light and brightness, on top of the strip. */
fun Modifier.readerLight(prefs: ReaderSettings) = drawWithContent {
    drawContent()
    if (prefs.warmth > 0) drawRect(Warm, alpha = prefs.warmth * .5f, blendMode = BlendMode.Multiply)
    if (prefs.brightness < 1) drawRect(Color.Black, alpha = (1 - prefs.brightness) * .8f)
}

private val Warm = Color(0xFFFF8A1F)
