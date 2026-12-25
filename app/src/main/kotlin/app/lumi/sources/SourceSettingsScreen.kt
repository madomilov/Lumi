package app.lumi.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import app.lumi.AppParts
import app.lumi.engine.Plugin
import app.lumi.engine.SourceSettings
import app.lumi.engine.SourceEntry
import app.lumi.engine.label
import app.lumi.library.SheetTitle
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.Shell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Notice
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.SwitchRow
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.sourcePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

/** The settings that a source brings itself, such as image quality or the address of a server. */
@Composable
fun SourceSettingsScreen(sourceId: Long) {
    val context = LocalContext.current
    val parts = context.lumi
    val shell = LocalShell.current
    var name by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<OpenSettings?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sourceId) {
        val all = parts.sources.entries.filterNotNull().first()
        val entry = all.find { it.source.id == sourceId }
        val source = entry?.source as? ConfigurableSource ?: return@LaunchedEffect shell.back()
        name = entry.label(all)
        val before = parts.settings.data.first().sourceSettings[sourceId]
        withContext(Dispatchers.IO) { source.sourcePreferences().all }
        try {
            open = OpenSettings(entry, before, SourceSettings(context, source) { key, value -> parts.remember(sourceId, key, value) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // This runs the plugin's own code, so anything can go wrong.
            problem = "This source's settings don't open. ${e.message.orEmpty()}".trim()
        }
    }
    DisposableEffect(open) {
        onDispose { open?.let { shell.finish(parts, it) } }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTop(name, onBack = shell::back)
        problem?.let { Notice(it, Modifier.padding(horizontal = LumiShape.margin, vertical = 6.dp)) }
        open?.settings?.let { page ->
            val shown = remember(page.version) { page.all() }
            if (shown.isEmpty()) Txt("There's nothing to set here now.", Modifier.padding(horizontal = LumiShape.margin), color = Lumi.colors.ink2)
            shown.forEach { SettingRow(page, it) }
        }
        Box(Modifier.navigationBarsPadding().height(28.dp))
    }
}

private class OpenSettings(val entry: SourceEntry, val before: Map<String, JsonElement>?, val settings: SourceSettings)

private fun AppParts.remember(sourceId: Long, key: String, value: JsonElement?) = scope.launch {
    settings.updateData {
        val mine = it.sourceSettings[sourceId].orEmpty()
        it.copy(sourceSettings = it.sourceSettings + (sourceId to if (value == null) mine - key else mine + (key to value)))
    }
}

/** Starts the plugin afresh with its new settings. If it can't start with them, they go back to what they were. */
private fun Shell.finish(parts: AppParts, open: OpenSettings) {
    open.settings.close()
    if (!open.settings.changed) return
    val id = open.entry.source.id
    val plugin = open.entry.plugin
    parts.scope.launch {
        if (parts.sources.restart(plugin.packageName) is Plugin.Broken) {
            withContext(Dispatchers.IO) { open.settings.putBack() }
            parts.settings.updateData { it.copy(sourceSettings = if (open.before == null) it.sourceSettings - id else it.sourceSettings + (id to open.before)) }
            parts.sources.restart(plugin.packageName)
            say("${plugin.name} doesn't work with those settings, so they're back as they were.")
        }
        parts.visited.tryEmit(id)
    }
}

/** What Android would show below the title. */
private val Preference.small: String?
    get() = runCatching {
        val own = when {
            this is TwoStatePreference && isChecked && !summaryOn.isNullOrEmpty() -> summaryOn
            this is TwoStatePreference && !isChecked && !summaryOff.isNullOrEmpty() -> summaryOff
            else -> summary
        }
        own?.toString()?.trim()?.ifEmpty { null }
    }.getOrNull()

@Composable
private fun SettingRow(page: SourceSettings, p: Preference) {
    val shell = LocalShell.current
    // Asking for the version draws the row again when any setting changes. The setting itself can't tell.
    val title = remember(page.version) { p.title?.toString().orEmpty() }
    val on = p.isEnabled
    val look = if (on) Modifier else Modifier.alpha(.45f).semantics { disabled() }

    fun <T : Any> change(now: T?, new: T, save: (T) -> Unit): Boolean = try {
        page.change(p, now, new, save)
    } catch (e: Throwable) {
        shell.say("The source couldn't change that. ${e.message.orEmpty()}".trim())
        true
    }

    /** Some plugins do something when a setting is tapped, on top of changing it. */
    fun tapped() = runCatching { p.onPreferenceClickListener?.onPreferenceClick(p) }

    @Composable
    fun Opens(small: String?, content: @Composable () -> Unit) =
        Row2(title, small, look, onClick = if (on) ({ shell.showSheet { content() }; tapped() }) else null) { Icon(Icons.Next) }

    when (p) {
        is TwoStatePreference -> SwitchRow(title, p.small, p.isChecked, { new -> if (!change(p.isChecked, new) { p.isChecked = it }) shell.say(KEPT); tapped() }, look, on)
        is ListPreference -> Opens(p.small ?: p.entry?.toString()) {
            val now = p.value
            About(p.dialogTitle ?: title, p.dialogMessage)
            p.entries.orEmpty().zip(p.entryValues.orEmpty()).forEach { (name, value) ->
                val chosen = value.toString() == now
                Row2(name.toString(), null, Modifier.semantics { selected = chosen }, onClick = {
                    shell.hideSheet()
                    if (!change(now, value.toString()) { p.value = it }) shell.say(KEPT)
                }) { if (chosen) Icon(Icons.Check) }
            }
        }
        is MultiSelectListPreference -> {
            val all = p.entries.orEmpty().zip(p.entryValues.orEmpty())
            val chosen = all.filter { it.second.toString() in p.values }.joinToString { it.first }
            Opens(p.small ?: chosen.ifEmpty { "None" }) {
                var picked by remember { mutableStateOf(p.values.toSet()) }
                About(p.dialogTitle ?: title, p.dialogMessage)
                all.forEach { (name, value) ->
                    val v = value.toString()
                    Row2(name.toString(), null, Modifier.semantics { selected = v in picked }, onClick = { picked = if (v in picked) picked - v else picked + v }) { if (v in picked) Icon(Icons.Check) }
                }
                Answer { shell.hideSheet(); if (!change(p.values.toSet(), picked) { p.values = it }) shell.say(KEPT) }
            }
        }
        is EditTextPreference -> {
            val field = remember(p) { page.field(p) }
            val text = p.text.orEmpty()
            // Some plugins show what was typed, also when it's a password.
            val small = p.small?.takeIf { !field.secret || text.isEmpty() || text !in it }
            Opens(small ?: if (text.isEmpty()) "Not set" else if (field.secret) "Set" else text) {
                About(p.dialogTitle ?: title, p.dialogMessage)
                TextField(title, text, field) { new -> change(text, new) { p.text = it } }
            }
        }
        else -> Row2(title, p.small, look)
    }
}

private const val KEPT = "The source kept what it had."

@Composable
private fun About(title: CharSequence, message: CharSequence?) {
    SheetTitle(title.toString())
    if (!message.isNullOrBlank()) Txt(message.toString(), Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 10.dp), color = Lumi.colors.ink2)
}

@Composable
private fun Answer(enabled: Boolean = true, onSave: () -> Unit) = Row(
    Modifier.padding(horizontal = LumiShape.margin).fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    val shell = LocalShell.current
    SlantButton("Cancel", shell::hideSheet, Modifier.weight(1f), kind = ButtonKind.Soft)
    SlantButton("Save", onSave, Modifier.weight(1f), enabled = enabled)
}

@Composable
private fun TextField(label: String, text: String, field: SourceSettings.Field, onSave: (String) -> Boolean) {
    val c = Lumi.colors
    val shell = LocalShell.current
    val focus = remember { FocusRequester() }
    var now by remember { mutableStateOf(TextFieldValue(text, TextRange(0, text.length))) }
    var problem by remember { mutableStateOf<String?>(null) }
    var hidden by remember { mutableStateOf(field.secret) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun save() {
        problem = field.problemWith(now.text)
        if (problem == null) if (onSave(now.text)) shell.hideSheet() else problem = KEPT
    }

    Row(
        Modifier.padding(horizontal = LumiShape.margin).fillMaxWidth().background(c.paper).border(LumiShape.border, c.ink).height(54.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
            if (now.text.isEmpty()) Txt(field.hint, Modifier.clearAndSetSemantics {}, color = c.ink2, maxLines = 1)
            BasicTextField(
                now, { if (it.text != now.text) problem = field.problemWith(it.text); now = it },
                Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
                textStyle = LumiType.body.copy(color = c.ink),
                cursorBrush = SolidColor(c.blueInk),
                singleLine = true,
                visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done,
                    keyboardType = when {
                        field.secret -> if (field.number) KeyboardType.NumberPassword else KeyboardType.Password
                        field.number -> KeyboardType.Decimal
                        field.address -> KeyboardType.Uri
                        else -> KeyboardType.Text
                    },
                ),
                keyboardActions = KeyboardActions { save() },
            )
        }
        if (field.secret) Box(
            Modifier.fillMaxHeight().background(c.wash).tap { hidden = !hidden }.padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Txt(if (hidden) "Show" else "Hide", style = anek(16f, 700)) }
    }
    val below = Modifier.padding(horizontal = LumiShape.margin).padding(top = 6.dp).heightIn(min = 24.dp)
    if (problem == null && field.secret) Txt("Stays on this phone. It isn't part of your backups.", below, LumiType.small, c.ink2)
    else Txt(problem.orEmpty(), below.semantics { liveRegion = LiveRegionMode.Polite }, LumiType.small, c.danger)
    Answer(enabled = problem == null || problem == KEPT, onSave = ::save)
}
