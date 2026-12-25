package app.lumi.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lumi.data.Chapter
import app.lumi.data.numberText
import app.lumi.ui.theme.anek

/** The large narrow number in front of a chapter. Thin once it's read. */
@Composable
fun ChapterNumber(chapter: Chapter, color: Color, quiet: Boolean = chapter.read, modifier: Modifier = Modifier) {
    val number = chapter.numberText.orEmpty()
    // Long numbers such as 1234.5 get smaller instead of pushing the title away.
    val size = if (number.length <= 4) 25f else 100f / number.length
    val style = anek(size, if (quiet) 450 else 800, 85f, 1f).copy(fontFeatureSettings = "tnum")
    Txt(number, modifier.width(52.dp).padding(top = 4.dp), style, color, maxLines = 1, align = TextAlign.End)
}
