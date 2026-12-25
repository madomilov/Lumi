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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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

/** What the user chose before the chapters were there. */
private enum class Wish { Here, CaughtUp }

@Composable
private fun ColumnScope.WhereAreYou(parts: AppParts, shell: Shell, seriesId: Long) {
    val chapters by remember { parts.library.chapters(seriesId) }.collectAsStateOrNull()
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val side = Modifier.padding(horizontal = LumiShape.margin)
    // Added straight from Search, its chapters aren't known yet.
    LaunchedEffect(attempt) {
        try {
            problem = null
            parts.library.refreshIfOld(seriesId)
            if (parts.library.chaptersOnce(seriesId).isEmpty()) problem = "The source has no chapters for it."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            problem = friendlyMessage(e)
        }
    }
    val all = chapters.orEmpty()
    val number = remember { NumberState() }
    Txt("Where are you?", side.padding(bottom = 6.dp), LumiType.sheetTitle)
    val p = problem
    if (all.isEmpty() && p != null) {
        Notice(p, side.padding(bottom = 14.dp), "Try again") { attempt++ }
        SlantButton("Add it anyway", { shell.add(parts, seriesId, null) }, side.fillMaxWidth())
        return
    }
    Txt("Chapters before yours count as read.", side.padding(bottom = 14.dp), color = Lumi.colors.ink2)
    val numbered = all.isEmpty() || all.count { it.number >= 0 } > all.size / 2
    if (numbered) ByNumber(all, number, side) { c, done -> shell.add(parts, seriesId, c, done) } else {
        Column(Modifier.heightIn(max = 420.dp)) { ChapterList(all, null, title = false) { shell.add(parts, seriesId, it) } }
    }
}

/** What's in the number field. It outlives a failed try. */
private class NumberState {
    var text by mutableStateOf(TextFieldValue("1", TextRange(0, 1)))
    var typed by mutableStateOf(false)
    var wish by mutableStateOf<Wish?>(null)
}

/** The field is there and has the keyboard before the chapters are, so nobody has to wait to type. [all] is empty until then. */
@Composable
private fun ByNumber(all: List<Chapter>, state: NumberState, side: Modifier, onAdd: (Chapter?, caughtUp: Boolean) -> Unit) {
    val c = Lumi.colors
    val ready = all.isNotEmpty()
    var focused by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val number = state.text.text.replace(',', '.').toFloatOrNull()
    val chosen = number?.let { n -> all.find { it.number == n } }
    LaunchedEffect(Unit) {
        field.requestFocus()
        keyboard?.show()
    }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        val start = (all.nextUp() ?: all.last()).numberText
        if (!state.typed && start != null) state.text = TextFieldValue(start, TextRange(0, start.length))
    }
    LaunchedEffect(ready, state.wish) {
        val wish = state.wish
        if (!ready || wish == null) return@LaunchedEffect
        // If it isn't there, the line below the field says so and the user can correct it.
        if (wish == Wish.CaughtUp) onAdd(null, true) else if (chosen != null) onAdd(chosen, false) else state.wish = null
    }
    Row(
        side.tap(role = null) { field.requestFocus() }.background(if (focused) c.blue else Color.Transparent).padding(3.dp).background(c.paper).border(LumiShape.border, c.ink)
            .height(60.dp).fillMaxWidth().padding(horizontal = 15.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt("Chapter", style = anek(18f, 550), color = c.ink2)
        BasicTextField(
            state.text,
            {
                if (it.text != state.text.text) {
                    state.typed = true
                    state.wish = null
                }
                state.text = it
            },
            Modifier.weight(1f).focusRequester(field).onFocusChanged {
                // Typing replaces the suggestion.
                if (it.isFocused && !focused) state.text = state.text.copy(selection = TextRange(0, state.text.text.length))
                focused = it.isFocused
            }.semantics { contentDescription = "The chapter you're on" },
            textStyle = anek(28f, 800, 85f, 1f).copy(color = c.ink, fontFeatureSettings = "tnum"),
            cursorBrush = SolidColor(c.blueInk),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { if (chosen != null) onAdd(chosen, false) else if (!ready && number != null) state.wish = Wish.Here },
        )
    }
    val newest = all.lastOrNull()
    Txt(
        when {
            newest == null -> if (state.wish == null) "Loading its chapters." else "Adding it as soon as its chapters are here."
            chosen != null -> chosen.title.takeIf { it != "Chapter ${chosen.numberText}" } ?: if (chosen === all.first()) "The first one" else if (chosen === newest) "The newest one" else "The newest is ${newest.numberText ?: all.size}."
            state.text.text.isBlank() -> "Type the number of the chapter you're on."
            else -> "It isn't there. The chapters go from ${all.first().numberText ?: 1} to ${newest.numberText ?: all.size}."
        },
        side.padding(top = 6.dp, bottom = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = c.ink2,
        maxLines = 2,
    )
    Row(side.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SlantButton("I'm caught up", { if (ready) onAdd(null, true) else state.wish = Wish.CaughtUp }, Modifier.weight(1f), enabled = state.wish == null, kind = ButtonKind.Soft)
        SlantButton(
            if (chosen != null) "Add at ${chosen.numberText}" else "Add",
            { if (chosen != null) onAdd(chosen, false) else state.wish = Wish.Here },
            Modifier.weight(1f),
            enabled = chosen != null || !ready && number != null && state.wish == null,
        )
    }
}

@Composable
private fun <T> kotlinx.coroutines.flow.Flow<T>.collectAsStateOrNull() = produceState<T?>(null, this) { collect { value = it } }
