package app.lumi.library

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lumi.AppParts
import app.lumi.data.Series
import app.lumi.ui.Shell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.SeriesArt
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import kotlinx.coroutines.launch

/** Lets the user drag a picture around inside its panel. */
fun Shell.moveCover(parts: AppParts, series: Series, panel: Quad) = showSheet(scrolling = false) { MoveCover(parts, this@moveCover, series, panel) }

@Composable
private fun ColumnScope.MoveCover(parts: AppParts, shell: Shell, series: Series, panel: Quad) {
    val wide = panel.wide && series.bannerUrl != null
    var shown by remember { mutableStateOf(series) }
    var art by remember { mutableStateOf(Size.Zero) }
    val shape = remember(panel) { QuadShape(panel.local) }
    val line = Lumi.colors.line
    val room = LocalConfiguration.current
    // The panel at its real size, or smaller when it's nearly as high as the screen.
    val scale = minOf(1f, room.screenHeightDp * .5f / panel.height)

    SheetTitle("Move the picture")
    Txt("Drag it to where it looks best.".takeIf { !wide } ?: "Drag it sideways.", Modifier.padding(horizontal = LumiShape.margin), color = Lumi.colors.ink2)
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        val scaled = remember(panel, scale) { QuadShape(panel.local.map { Offset(it.x * scale, it.y * scale) }) }
        Box(
            Modifier.size((panel.width * scale).dp, (panel.height * scale).dp)
                .drawWithContent { drawContent(); drawPath(scaled.path(density), line, style = Stroke(LumiShape.artLine.toPx())) }
                .clip(if (scale == 1f) shape else scaled)
                .semantics { contentDescription = "The picture. Drag to move it." }
                .pointerInput(art) {
                    if (art.minDimension <= 0f) return@pointerInput
                    val zoom = maxOf(size.width / art.width, size.height / art.height)
                    val spareX = art.width * zoom - size.width
                    val spareY = art.height * zoom - size.height
                    detectDragGestures { change, by ->
                        change.consume()
                        fun move(at: Float, by: Float, spare: Float) = if (spare < 1f) at else (at - by / spare).coerceIn(0f, 1f)
                        shown = if (wide) shown.copy(bannerX = move(shown.bannerX ?: .5f, by.x, spareX)) else {
                            shown.copy(cropX = move(shown.cropX ?: .5f, by.x, spareX), cropY = move(shown.cropY ?: .22f, by.y, spareY))
                        }
                    }
                },
        ) { SeriesArt(shown, Modifier.fillMaxSize(), wide = panel.wide) { art = it } }
    }
    Row(Modifier.padding(horizontal = LumiShape.margin), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun save(s: Series) {
            shell.hideSheet()
            parts.scope.launch { if (wide) parts.library.setBannerCrop(s.id, s.bannerX) else parts.library.setCrop(s.id, s.cropX, s.cropY) }
        }
        SlantButton("Automatic", { save(if (wide) shown.copy(bannerX = null) else shown.copy(cropX = null, cropY = null)) }, Modifier.weight(1f), kind = ButtonKind.Soft)
        SlantButton("Save", { save(shown) }, Modifier.weight(1f))
    }
}
