package app.lumi.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.data.ReaderBackground
import app.lumi.data.ReaderSettings
import app.lumi.lumi
import app.lumi.ui.components.Segments
import app.lumi.ui.components.SlantSlider
import app.lumi.ui.components.SwitchRow
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlin.math.roundToInt

/** Everything about how pages look and move. Changes show at once behind the sheet. */
@Composable
fun ReaderSettingsSheet() {
    val prefs = LocalContext.current.lumi.reader
    val now by prefs.now.collectAsStateWithLifecycle()
    val s = now ?: return
    Column {
        Txt("Reader settings", Modifier.padding(start = LumiShape.margin, end = LumiShape.margin, bottom = 14.dp), LumiType.sheetTitle)
        LightLines(s, prefs::change)
        SliderLine("Strip width", s.stripWidth * 100, 60f..100f, { v -> "${v.roundToInt()}%" }) { v -> prefs.change { it.copy(stripWidth = v / 100) } }
        SliderLine("Auto-scroll", s.autoScrollSpeed, 40f..220f, { v -> if (v < 70) "Slow" else if (v < 140) "Steady" else "Fast" }, 10f) { v -> prefs.change { it.copy(autoScrollSpeed = v) } }
        MoveLines(s, prefs::change)
    }
}

/** Background, brightness and warm light. The same for pages and text. */
@Composable
fun LightLines(s: ReaderSettings, change: ((ReaderSettings) -> ReaderSettings) -> Unit) {
    Box(Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 8.dp)) {
        Segments(
            listOf(ReaderBackground.White to "White", ReaderBackground.Grey to "Grey", ReaderBackground.Black to "Black"),
            s.background, { b -> change { it.copy(background = b) } },
        )
    }
    SliderLine("Brightness", s.brightness * 100, 30f..100f, { v -> "${v.roundToInt()}%" }) { v -> change { it.copy(brightness = v / 100) } }
    SliderLine("Warm light", s.warmth * 100, 0f..100f, { v -> if (v < 1) "Off" else "${v.roundToInt()}%" }) { v -> change { it.copy(warmth = v / 100) } }
}

@Composable
fun MoveLines(s: ReaderSettings, change: ((ReaderSettings) -> ReaderSettings) -> Unit) {
    SwitchRow("Flow into the next chapter", "Keep scrolling and it begins", s.flowIntoNext, { on -> change { it.copy(flowIntoNext = on) } })
    SwitchRow("Tap top or bottom to move", "Middle still shows the controls", s.tapToMove, { on -> change { it.copy(tapToMove = on) } })
    SwitchRow("Keep screen on", "While a chapter is open", s.keepScreenOn, { on -> change { it.copy(keepScreenOn = on) } })
}

@Composable
fun SliderLine(name: String, value: Float, range: ClosedFloatingPointRange<Float>, words: (Float) -> String, step: Float = 1f, onChange: (Float) -> Unit) {
    // Both labels grow with the phone's text size.
    val big = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = LumiShape.margin),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(name, Modifier.width(104.dp * big), anek(16f, 600), maxLines = 1)
        SlantSlider(value, range, onChange, name, Modifier.weight(1f), step)
        Txt(words(value), Modifier.width(52.dp * big), anek(15f, 500).copy(fontFeatureSettings = "tnum"), Lumi.colors.ink2, maxLines = 1, align = TextAlign.End)
    }
}
