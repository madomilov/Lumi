package app.lumi.novels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lumi.data.Chapter
import app.lumi.data.nextUp
import app.lumi.data.numberText
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** With this many chapters, finding one by its number is quicker than scrolling. */
const val MANY_CHAPTERS = 40

/** Which chapters a novel's page shows. A list of thousands starts where the user is, not at either end. */
class NovelList {
    var newestFirst by mutableStateOf(false)
    private var from by mutableStateOf<Int?>(null)
    /** False once the user went to another chapter. */
    var atPlace by mutableStateOf(true)
        private set

    /** Where the list starts. Set once, so that it doesn't jump while chapters get read. */
    fun start(chapters: List<Chapter>, inLibrary: Boolean): Int {
        if (from == null && chapters.isNotEmpty()) from = if (!inLibrary) 0 else {
            val next = chapters.nextUp()?.let { n -> chapters.indexOfFirst { it.id == n.id } } ?: (chapters.size - 8)
            (next - 1).coerceAtLeast(0)
        }
        return (from ?: 0).coerceAtMost(chapters.size)
    }

    fun earlier() {
        from = ((from ?: 0) - 20).coerceAtLeast(0)
    }

    fun goTo(index: Int) {
        newestFirst = false
        atPlace = false
        from = index
    }
}

/** Which of a novel's files a chapter is in, or null when it's only one, or none. */
val Chapter.book: Int? get() = if ("\"book\"" !in memo) null else runCatching { (Json.parseToJsonElement(memo).jsonObject["book"] as? JsonPrimitive)?.intOrNull }.getOrNull()

/** A field for the number of a chapter. */
@Composable
fun GoToChapter(chapters: List<Chapter>, modifier: Modifier = Modifier, onGo: (Chapter) -> Unit) {
    val c = Lumi.colors
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val numbered = remember(chapters) { chapters.filter { it.number >= 0 } }
    if (numbered.size < 2) return
    val ends = "${numbered.minBy { it.number }.numberText} to ${numbered.maxBy { it.number }.numberText}"
    Column(modifier.fillMaxWidth().padding(horizontal = 15.dp).padding(bottom = 7.dp)) {
        Row(
            Modifier.background(if (focused) c.blue else Color.Transparent).padding(3.dp)
                .background(c.paper).border(LumiShape.border, c.ink).height(48.dp).fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Search)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) Txt("Go to chapter, $ends", style = anek(16.5f, 500), color = c.ink2, maxLines = 1)
                BasicTextField(
                    text, { text = it; wrong = false },
                    Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Go to chapter" },
                    textStyle = anek(16.5f, 600).copy(color = c.ink), cursorBrush = SolidColor(c.blueInk), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions {
                        val found = text.trim().replace(',', '.').toFloatOrNull()?.let { n -> numbered.find { it.number == n } }
                        wrong = found == null && text.isNotBlank()
                        if (found != null) { focus.clearFocus(); text = ""; onGo(found) }
                    },
                )
            }
        }
        if (wrong) Txt("It isn't there. Type $ends.", Modifier.padding(start = 3.dp, top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, LumiType.small, c.ink2)
    }
}
