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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.AppParts
import app.lumi.data.LumiSettings
import app.lumi.data.count
import app.lumi.engine.Plugin
import app.lumi.engine.PluginUpdate
import app.lumi.engine.SourceEntry
import app.lumi.engine.SourceListReader
import app.lumi.lumi
import app.lumi.novels.Books
import app.lumi.novels.isNovels
import app.lumi.novels.rememberAddBook
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.Shell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.EmptyPage
import app.lumi.ui.components.Hairline
import app.lumi.ui.components.Icon
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Notice
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SectionTitle
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Switch
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
    val updates by parts.lists.updates.collectAsStateWithLifecycle()
    val lists by remember { parts.settings.data.map(::listsOf) }.collectAsStateWithLifecycle(emptyList())
    val used by remember { parts.library.countBySource() }.collectAsStateWithLifecycle(emptyMap())
    LaunchedEffect(Unit) { parts.lists.check() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTop("Sources") {
            if (all.isNotEmpty()) SlantButton("Add", add, icon = Icons.Plus, compact = true)
        }
        if (all.isEmpty()) {
            EmptyPage(plug, "Lumi can't read anything yet", "A source is a small extension that tells Lumi where to look. You choose which ones to add, and they stay on this phone.") {
                SlantButton("Add a source", add, icon = Icons.Plus)
            }
            YourLists(lists)
            OwnBooks(used[Books.ID] ?: 0)
            Spacer(Modifier.height(28.dp))
            return@Column
        }
        Txt("Lumi searches these and loads chapters from them.", Modifier.padding(horizontal = LumiShape.margin), color = Lumi.colors.ink2)
        Spacer(Modifier.height(10.dp))
        if (updates.isNotEmpty()) {
            Notice(
                if (updates.size == 1) "${updates.values.first().plugin.name} has an update." else "${updates.size} sources have updates.",
                Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 10.dp),
                "Update",
            ) { parts.scope.launch { updates.values.toList().forEach { u -> shell.addSource(u.plugin.name) { parts.lists.add(u.plugin, u.list) } } } }
        }
        val (novels, comics) = list.partition { it.source.isNovels }
        @Composable
        fun Rows(some: List<SourceEntry>) = some.forEachIndexed { i, entry ->
            if (i > 0) Hairline()
            Row(Modifier.fillMaxWidth().padding(end = LumiShape.margin), verticalAlignment = Alignment.CenterVertically) {
                val n = used[entry.source.id] ?: 0
                val small = languageName(entry.source.lang) + "\n" + if (n == 0) "Nothing in your library" else (if (entry.source.isNovels) count(n, "novel") else count(n, "series", "series")) + " in your library"
                Row2(entry.source.name, small, Modifier.weight(1f), onClick = { shell.sourceSheet(parts, entry.plugin, updates[entry.plugin.packageName], entry.source) })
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
        if (comics.isNotEmpty()) {
            if (novels.isNotEmpty()) SectionTitle("Comics")
            Rows(comics)
        }
        if (novels.isNotEmpty()) {
            SectionTitle("Novels")
            Rows(novels)
        }
        broken.forEach { plugin ->
            if (list.isNotEmpty() || plugin != broken.first()) Hairline()
            Row2(plugin.name, plugin.problem.message, onClick = { shell.sourceSheet(parts, plugin, updates[plugin.packageName]) })
        }
        OwnBooks(used[Books.ID] ?: 0)
        YourLists(lists)
        Spacer(Modifier.height(28.dp))
    }
}

/** The lists the user opened before, each link with its name. */
internal fun listsOf(s: LumiSettings): List<Pair<String, String>> = s.sourceLists.map { it to (s.sourceListNames[it] ?: SourceListReader.hostOf(it)) }

@Composable
private fun YourLists(lists: List<Pair<String, String>>) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    if (lists.isEmpty()) return
    SectionTitle("Your lists")
    lists.forEach { (link, name) ->
        Row2(name, "Pick more sources", onClick = { shell.open(Screen.Pick(link)) }) {
            IconButton(Icons.Trash, "Remove this list", {
                parts.scope.launch {
                    parts.lists.forget(link)
                    shell.say("List removed. Its sources stay, but won't get updates.")
                }
            }, color = Lumi.colors.ink2)
        }
    }
}

/** Files need no source. [some] is how many novels came from them. */
@Composable
private fun OwnBooks(some: Int) {
    val add = rememberAddBook()
    SectionTitle("Your own books")
    Row2("Add EPUB files", if (some == 0) "For books you already own" else "${count(some, "novel")} in your library ${if (some == 1) "comes" else "come"} from files", onClick = add) { Icon(Icons.Folder) }
}

/** What a source is, and removing it. */
private fun Shell.sourceSheet(parts: AppParts, plugin: Plugin, update: PluginUpdate?, source: Source? = null) = showSheet {
    val used = plugin.usedBy(parts)
    Txt(plugin.name, Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 6.dp).semantics { heading() }, LumiType.sheetTitle)
    val about = when (plugin) {
        is Plugin.Ready -> buildString {
            append("Version ${plugin.info.versionName}")
            append(if (update != null) ". Version ${update.plugin.versionName} is out." else ".")
            if (plugin.sources.size > 1) append("\nBrings ${plugin.sources.size} sources: ${plugin.sources.joinToString { "${it.name} (${it.lang})" }}.")
        }
        is Plugin.Broken -> plugin.problem.message!!
    }
    Txt(about, Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 8.dp), color = Lumi.colors.ink2)
    if (update != null) Row2("Update", "From ${update.list.name}", icon = Icons.Refresh, onClick = { hideSheet(); parts.scope.launch { addSource(plugin.name) { parts.lists.add(update.plugin, update.list) } } })
    if (source is ConfigurableSource) {
        val several = plugin is Plugin.Ready && plugin.sources.size > 1
        Row2("Settings", if (several) "For ${source.name} in ${languageName(source.lang)}" else "What it loads, and how", icon = Icons.Tune, onClick = { open(Screen.SourceSettings(source.id)) })
    }
    val site = (plugin as? Plugin.Ready)?.sources?.firstOrNull { it.siteAddress != null }
    if (site != null) Row2("Open its site", SourceListReader.hostOf(site.siteAddress!!), icon = Icons.Source, onClick = { open(Screen.Site(site.id)) })
    Row2(
        "Remove source",
        when (used) {
            null -> null
            0 -> "Nothing in your library uses it"
            1 -> "1 ${plugin.what(1)} in your library loads from it"
            else -> "$used ${plugin.what(used)} in your library load from it"
        },
        icon = Icons.Trash,
        onClick = { removeSheet(parts, plugin, used ?: 0) },
    )
}

@Composable
private fun Plugin.usedBy(parts: AppParts): Int? {
    val counts by produceState<Map<Long, Int>?>(null) { value = parts.library.countBySource().first() }
    val ids = (this as? Plugin.Ready)?.sources.orEmpty().map { it.id }
    return counts?.let { c -> ids.sumOf { c[it] ?: 0 } }
}

private fun Plugin.what(n: Int) = if ((this as? Plugin.Ready)?.novels != true) "series" else if (n == 1) "novel" else "novels"

private fun Shell.removeSheet(parts: AppParts, plugin: Plugin, used: Int) = showSheet {
    Column(Modifier.padding(horizontal = LumiShape.margin)) {
        Txt("Remove ${plugin.name}?", Modifier.padding(bottom = 6.dp).semantics { heading() }, LumiType.sheetTitle)
        Txt(
            when (used) {
                0 -> "Nothing in your library uses it."
                1 -> "1 ${plugin.what(1)} will stop getting new chapters until you add it back. Your library, progress and downloads stay."
                else -> "$used ${plugin.what(used)} will stop getting new chapters until you add it back. Your library, progress and downloads stay."
            },
            Modifier.padding(bottom = 14.dp), color = Lumi.colors.ink2,
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SlantButton("Keep it", ::hideSheet, Modifier.weight(1f), kind = ButtonKind.Soft)
            SlantButton("Remove", {
                hideSheet()
                parts.scope.launch {
                    val undo = parts.sources.remove(plugin.packageName)
                    say("Removed ${plugin.name}.", "Undo") { parts.scope.launch { undo() } }
                }
            }, Modifier.weight(1f), kind = ButtonKind.Danger)
        }
    }
}

/** "English" for "en". Sources that mix languages call themselves "all". */
fun languageName(code: String): String = when (code) {
    "all" -> "Several languages"
    "", "other" -> "Other language"
    else -> Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH).ifEmpty { code }
}
