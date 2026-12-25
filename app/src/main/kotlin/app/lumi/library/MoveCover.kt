package app.lumi.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import app.lumi.data.CoverKind
import app.lumi.data.OwnLook
import app.lumi.data.friendlyMessage
import app.lumi.ui.components.Segments
import app.lumi.ui.theme.LumiType
import kotlinx.coroutines.CancellationException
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

/** Lets the user drag a picture around inside its panel, or put their own there. */
fun Shell.moveCover(parts: AppParts, series: Series, panel: Quad) = showSheet(scrolling = false) { MoveCover(parts, this@moveCover, series, panel) }

@Composable
private fun ColumnScope.MoveCover(parts: AppParts, shell: Shell, series: Series, panel: Quad) {
    var shown by remember { mutableStateOf(series) }
    var art by remember { mutableStateOf(Size.Zero) }
    val own = shown.look?.cover == CoverKind.Own
    val wide = panel.wide && series.bannerUrl != null && !own
    val shape = remember(panel) { QuadShape(panel.local) }
    val line = Lumi.colors.line
    val room = LocalConfiguration.current
    // The panel at its real size, or smaller when it's nearly as high as the screen.
    val scale = minOf(1f, room.screenHeightDp * .44f / panel.height)
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            try {
                val (name, _) = parts.pictures.keep(uri)
                shown = shown.copy(look = OwnLook(CoverKind.Own, name), cropX = null, cropY = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shell.say(friendlyMessage(e))
            }
        }
    }

    SheetTitle("Change the picture")
    Segments(listOf(false to "Original", true to "Your picture"), own, { mine ->
        val before = shown.look
        when {
            !mine -> if (own) shown = shown.copy(look = before?.copy(cover = CoverKind.Original), cropX = null, cropY = null)
            // Tapping it again is for another one.
            own || before?.picture == null -> pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            else -> shown = shown.copy(look = before.copy(cover = CoverKind.Own), cropX = null, cropY = null)
        }
    }, Modifier.padding(horizontal = LumiShape.margin).padding(top = 8.dp))
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        val scaled = remember(panel, scale) { QuadShape(panel.local.map { Offset(it.x * scale, it.y * scale) }) }
        Box(
            Modifier.size((panel.width * scale).dp, (panel.height * scale).dp)
                .drawWithContent { drawContent(); drawPath(scaled.path(density), line, style = Stroke(LumiShape.artLine.toPx())) }
                .clip(if (scale == 1f) shape else scaled)
                .semantics { contentDescription = "The picture. Drag to move it." }
                .pointerInput(art, wide) {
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
    Txt(
        if (wide) "Drag it sideways to move it." else "Drag it to where it looks best." + if (own) " Tap \u201CYour picture\u201D again for another one." else "",
        Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 14.dp), LumiType.small, Lumi.colors.ink2,
    )
    Row(Modifier.padding(horizontal = LumiShape.margin), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val changed = own || shown.cropX != null || shown.cropY != null || shown.bannerX != null
        SlantButton("Restore defaults", { shown = shown.copy(look = null, cropX = null, cropY = null, bannerX = null) }, Modifier.weight(1.3f), kind = ButtonKind.Soft, compact = true, enabled = changed)
        SlantButton("Save", {
            val s = shown
            shell.hideSheet()
            parts.scope.launch {
                parts.library.setLook(s.id, s.look)
                parts.library.setCrop(s.id, s.cropX, s.cropY)
                parts.library.setBannerCrop(s.id, s.bannerX)
            }
        }, Modifier.weight(1f), compact = true)
    }
}
