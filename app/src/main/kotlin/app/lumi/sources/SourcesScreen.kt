package app.lumi.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.engine.Plugin
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.EmptyPage
import app.lumi.ui.components.Hairline
import app.lumi.ui.components.Icons
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Switch
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import kotlinx.coroutines.launch
import java.util.Locale

private val plug = Pencil(
    376f, 210f,
    bold = listOf(
        "M4 8L372 4L370 204L6 207Z", "M118 62V104M166 60V103M92 106L192 103V138C192 170 172 184 142 184C112 184 92 170 92 138Z",
        "M142 184C142 204 210 200 220 160S262 86 372 92",
    ),
    light = listOf("M0 12L376 8M8 0L10 210", "M88 110L196 106M142 40V200"),
)

@Composable
fun SourcesScreen() {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val plugins by parts.sources.plugins.collectAsStateWithLifecycle()
    val entries by parts.sources.entries.collectAsStateWithLifecycle()
    val add = rememberAddSource()
    val all = plugins ?: return
    val list = entries ?: return
    val broken = all.filterIsInstance<Plugin.Broken>()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTop("Sources") {
            if (all.isNotEmpty()) SlantButton("Add", add, icon = Icons.Plus, compact = true)
        }
        if (all.isEmpty()) {
            EmptyPage(plug, "Lumi can't read anything yet", "A source is a small extension that tells Lumi where to look. You choose which ones to add, and they stay on this phone.") {
                SlantButton("Add a source", add, icon = Icons.Plus)
            }
            return@Column
        }
        Txt("Lumi searches these and loads chapters from them.", Modifier.padding(horizontal = LumiShape.margin), color = Lumi.colors.ink2)
        Spacer(Modifier.height(10.dp))
        list.forEachIndexed { i, entry ->
            if (i > 0) Hairline()
            Row(Modifier.fillMaxWidth().padding(end = LumiShape.margin), verticalAlignment = Alignment.CenterVertically) {
                Row2(entry.source.name, languageName(entry.source.lang), Modifier.weight(1f), onClick = {
                    shell.showSheet { SourceSheet(entry.plugin) }
                })
                Box(
                    Modifier.size(56.dp, 48.dp)
                        .toggleable(entry.on, role = Role.Switch, interactionSource = null, indication = null) { on ->
                            parts.scope.launch { parts.sources.setOn(entry.source.id, on) }
                        }
                        .semantics { contentDescription = entry.source.name },
                    contentAlignment = Alignment.CenterEnd,
                ) { Switch(entry.on) }
            }
        }
        broken.forEach { plugin ->
            if (list.isNotEmpty() || plugin != broken.first()) Hairline()
            Row2(plugin.name, plugin.problem.message, onClick = { shell.showSheet { SourceSheet(plugin) } })
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun SourceSheet(plugin: Plugin) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    Column(Modifier.padding(horizontal = LumiShape.margin)) {
        Txt(plugin.name, Modifier.padding(bottom = 6.dp).semantics { heading() }, LumiType.sheetTitle)
        val about = when (plugin) {
            is Plugin.Ready -> "Version ${plugin.info.versionName}" +
                if (plugin.sources.size > 1) ". Brings ${plugin.sources.size} sources: ${plugin.sources.joinToString { languageName(it.lang) }}." else "."
            is Plugin.Broken -> plugin.problem.message!!
        }
        Txt(about, Modifier.padding(bottom = 14.dp), color = Lumi.colors.ink2)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SlantButton("Remove", {
                shell.hideSheet()
                parts.scope.launch {
                    parts.sources.remove(plugin.packageName)
                    shell.say("${plugin.name} removed")
                }
            }, Modifier.weight(1f), icon = Icons.Trash, kind = ButtonKind.Danger)
            SlantButton("Close", shell::hideSheet, Modifier.weight(1f), kind = ButtonKind.Soft)
        }
    }
}

/** "English" for "en". Sources that mix languages call themselves "all". */
fun languageName(code: String): String = when (code) {
    "all" -> "Several languages"
    "", "other" -> "Other language"
    else -> Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH).ifEmpty { code }
}
