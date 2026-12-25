package app.lumi.novels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.data.TextFont
import app.lumi.lumi
import app.lumi.reader.LightLines
import app.lumi.reader.MoveLines
import app.lumi.reader.SliderLine
import app.lumi.reader.colours
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import java.util.Locale
import kotlin.math.roundToInt

/** Everything about how novels look and move. [sample] shows some text, for when there's no chapter behind the sheet. */
@Composable
fun TextSettingsSheet(sample: Boolean = false) {
    val parts = LocalContext.current.lumi
    val saved by parts.reader.now.collectAsStateWithLifecycle()
    val savedText by parts.text.now.collectAsStateWithLifecycle()
    val s = saved ?: return
    val t = savedText ?: return
    Column {
        Txt("Reader settings", Modifier.padding(start = LumiShape.margin, end = LumiShape.margin, bottom = 14.dp), LumiType.sheetTitle)
        if (sample) {
            Box(
                Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 12.dp).fillMaxWidth().border(LumiShape.border, Lumi.colors.ink)
                    .background(s.background.colours.first).padding(horizontal = t.margin.dp, vertical = 14.dp),
            ) { BasicText("The bell had been ringing for three days before anyone thought to ask where it was.", style = t.style().copy(color = s.background.words)) }
        }
        Fonts(t.font) { font -> parts.text.change { it.copy(font = font) } }
        SliderLine("Text size", t.size, 15f..28f, { "${it.roundToInt()}" }) { v -> parts.text.change { it.copy(size = v) } }
        SliderLine("Line spacing", t.spacing, 1.3f..2f, { String.format(Locale.ENGLISH, "%.1f", it) }, .1f) { v -> parts.text.change { it.copy(spacing = v) } }
        SliderLine("Margins", t.margin, 12f..48f, { v -> if (v < 20) "Narrow" else if (v < 34) "Medium" else "Wide" }, 4f) { v -> parts.text.change { it.copy(margin = v) } }
        Box(Modifier.height(6.dp))
        LightLines(s, parts.reader::change)
        SliderLine("Auto-scroll", t.autoScrollSpeed, 6f..40f, { v -> if (v < 13) "Slow" else if (v < 24) "Steady" else "Fast" }) { v -> parts.text.change { it.copy(autoScrollSpeed = v) } }
        MoveLines(s, parts.reader::change)
    }
}

@Composable
private fun Fonts(now: TextFont, onPick: (TextFont) -> Unit) {
    val c = Lumi.colors
    Row(
        Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 6.dp).fillMaxWidth().height(IntrinsicSize.Min)
            .border(LumiShape.border, c.ink).padding(LumiShape.border).selectableGroup(),
    ) {
        TextFont.entries.forEachIndexed { i, font ->
            val on = font == now
            val color = if (on) c.onBlue else c.ink
            if (i > 0) Box(Modifier.width(LumiShape.border).fillMaxHeight().background(c.ink))
            Column(
                Modifier.weight(1f).heightIn(min = 66.dp).background(if (on) c.blue else Color.Transparent)
                    .selectable(on, role = Role.RadioButton, interactionSource = null, indication = null) { onPick(font) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // The fonts have different heights, so their letters are lined up by hand.
                BasicText("Aa", Modifier.height(37.dp).paddingFromBaseline(top = 30.dp), style = TextStyle(color, 25.sp, FontWeight.Normal, fontFamily = font.family, lineHeight = 29.sp))
                Txt(font.name, style = anek(14.5f, if (on) 750 else 600, lineHeight = 1.2f), color = color, maxLines = 1)
            }
        }
    }
}
