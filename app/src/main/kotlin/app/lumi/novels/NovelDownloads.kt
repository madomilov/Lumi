package app.lumi.novels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.Series
import app.lumi.data.numberText
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.anek

/** The edge of a book that's still empty, seen from the side. */
internal val emptyLeaves = Pencil(
    376f, 90f,
    bold = List(42) { i -> "M${i * 9 + 4} ${6 + i * 7 % 5}L${i * 9 + 5} ${84 - i * 5 % 6}" }.filterIndexed { i, _ -> i % 3 == 0 },
    light = List(42) { i -> "M${i * 9 + 4} ${6 + i * 7 % 5}L${i * 9 + 5} ${84 - i * 5 % 6}" }.filterIndexed { i, _ -> i % 3 != 0 },
)

/** The next chapters as the leaves of a book. One is a pencil line until it's on the phone. */
@Composable
fun Leaves(s: Series, next: List<Chapter>, ahead: Int) {
    val c = Lumi.colors
    val cloth = s.cloth
    Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(46.dp)) {
            val gap = 2.5.dp.toPx()
            val w = (size.width - (ahead - 1) * gap) / ahead
            val thin = 1.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(4 * thin, 3 * thin))
            next.forEachIndexed { i, chapter ->
                val x = i * (w + gap)
                if (chapter.download == DownloadState.Done) {
                    drawRect(cloth, Offset(x, 0f), Size(w, size.height))
                    // A dark cover at night would vanish into the page.
                    if (c.night) drawRect(c.ink2, Offset(x, 0f), Size(w, 2 * thin))
                } else drawRect(c.pencil, Offset(x + thin / 2, thin / 2), Size(w - thin, size.height - thin), style = Stroke(thin, pathEffect = dash))
            }
        }
        val first = next.firstOrNull()?.numberText ?: return@Column
        val last = next.last().numberText ?: return@Column
        val style = anek(14f, 650, 85f)
        if (next.size < ahead / 4) Txt(if (first == last) first else "$first to $last", Modifier.padding(top = 4.dp), style, c.ink2)
        else Row(Modifier.fillMaxWidth(next.size / ahead.toFloat()).padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Txt(first, style = style, color = c.ink2)
            Txt(last, style = style, color = c.ink2)
        }
    }
}
