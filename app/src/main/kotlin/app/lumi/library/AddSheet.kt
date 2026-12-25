package app.lumi.library

import kotlinx.coroutines.flow.first
import app.lumi.downloads.connection
import app.lumi.downloads.Connection
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.friendlyMessage
import app.lumi.data.nextUp
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.lumi
import app.lumi.reader.ChapterList
import app.lumi.ui.Shell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Notice
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Asks where the user is in a series, and adds it to the library from there. */
fun Shell.askWhereYouAre(parts: AppParts, seriesId: Long) = showSheet { WhereAreYou(parts, this@askWhereYouAre, seriesId) }

private fun Shell.add(parts: AppParts, seriesId: Long, startAt: Chapter?, caughtUp: Boolean = false) {
    hideSheet()
    parts.scope.launch {
        parts.library.add(seriesId, startAt, caughtUp)
        val s = parts.settings.data.first()
        val net = connection(parts.app).first()
        say(
            when {
                caughtUp -> "Added. You're caught up."
                s.downloadsPaused -> "Added to your library."
                net == Connection.WiFi || net == Connection.Metered && !s.wifiOnly -> "Added. The next chapters are downloading."
                else -> "Added. The next chapters will download over Wi-Fi."
            },
        )
    }
}

@Composable
private fun ColumnScope.WhereAreYou(parts: AppParts, shell: Shell, seriesId: Long) {
    val chapters by remember { parts.library.chapters(seriesId) }.collectAsStateOrNull()
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val side = Modifier.padding(horizontal = LumiShape.margin)
    // Added straight from Search, its chapters aren't known yet.
    LaunchedEffect(attempt, chapters?.isEmpty()) {
        if (chapters?.isEmpty() != true) return@LaunchedEffect
        try {
            problem = null
            parts.library.refresh(seriesId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            problem = friendlyMessage(e)
        }
    }
    val all = chapters.orEmpty()
    Txt("Where are you?", side.padding(bottom = 6.dp), LumiType.sheetTitle)
    if (all.isEmpty()) {
        val p = problem
        if (p == null) {
            Txt("Loading its chapters.", side.padding(bottom = 18.dp), color = Lumi.colors.ink2)
        } else {
            Notice(p, side.padding(bottom = 14.dp), "Try again") { attempt++ }
            SlantButton("Add it anyway", { shell.add(parts, seriesId, null) }, side.fillMaxWidth())
        }
        return
    }
    Txt("Chapters before yours count as read.", side.padding(bottom = 14.dp), color = Lumi.colors.ink2)
    val numbered = all.count { it.number >= 0 } > all.size / 2
    if (numbered) ByNumber(all, side) { c, done -> shell.add(parts, seriesId, c, done) } else {
        Column(Modifier.heightIn(max = 420.dp)) { ChapterList(all, null, title = false) { shell.add(parts, seriesId, it) } }
    }
}

@Composable
private fun ByNumber(all: List<Chapter>, side: Modifier, onAdd: (Chapter?, caughtUp: Boolean) -> Unit) {
    val c = Lumi.colors
    val start = remember { (all.nextUp() ?: all.last()).numberText ?: "1" }
    var text by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    var focused by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val number = text.text.replace(',', '.').toFloatOrNull()
    val chosen = number?.let { n -> all.find { it.number == n } }
    Row(
        side.tap(role = null) { field.requestFocus() }.background(if (focused) c.blue else Color.Transparent).padding(3.dp).background(c.paper).border(LumiShape.border, c.ink)
            .height(60.dp).fillMaxWidth().padding(horizontal = 15.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt("Chapter", style = anek(18f, 550), color = c.ink2)
        BasicTextField(
            text, { text = it },
            Modifier.weight(1f).focusRequester(field).onFocusChanged {
                // Typing replaces the suggestion.
                if (it.isFocused && !focused) text = text.copy(selection = TextRange(0, text.text.length))
                focused = it.isFocused
            }.semantics { contentDescription = "The chapter you're on" },
            textStyle = anek(28f, 800, 85f, 1f).copy(color = c.ink, fontFeatureSettings = "tnum"),
            cursorBrush = SolidColor(c.blueInk),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { if (chosen != null) onAdd(chosen, false) },
        )
    }
    val newest = all.last()
    Txt(
        when {
            chosen != null -> chosen.title.takeIf { it != "Chapter ${chosen.numberText}" } ?: if (chosen === all.first()) "The first one" else if (chosen === newest) "The newest one" else "The newest is ${newest.numberText ?: all.size}."
            text.text.isBlank() -> "Type the number of the chapter you're on."
            else -> "It isn't there. The chapters go from ${all.first().numberText ?: 1} to ${newest.numberText ?: all.size}."
        },
        side.padding(top = 6.dp, bottom = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = c.ink2,
        maxLines = 2,
    )
    Row(side.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SlantButton("I'm caught up", { onAdd(null, true) }, Modifier.weight(1f), kind = ButtonKind.Soft)
        SlantButton(if (chosen != null) "Add at ${chosen.numberText}" else "Add", { onAdd(chosen, false) }, Modifier.weight(1f), enabled = chosen != null)
    }
}

@Composable
private fun <T> kotlinx.coroutines.flow.Flow<T>.collectAsStateOrNull() = produceState<T?>(null, this) { collect { value = it } }
