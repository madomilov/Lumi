package app.lumi.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.data.count
import app.lumi.data.friendlyMessage
import app.lumi.engine.ListedPlugin
import app.lumi.engine.Plugin
import app.lumi.engine.SourceList
import app.lumi.engine.SourceListReader
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Chip
import app.lumi.ui.components.Hairline
import app.lumi.ui.components.Icon
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Notice
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.anek
import kotlinx.coroutines.CancellationException

/** Everything on a list of sources, to pick from. Lists can have hundreds, so there's a search box and one language at a time. */
@Composable
fun PickScreen(link: String) {
    val c = Lumi.colors
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    var list by remember { mutableStateOf<SourceList?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        problem = null
        try {
            list = parts.lists.list(link)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = friendlyMessage(e)
        }
    }
    val have by parts.sources.plugins.collectAsStateWithLifecycle()
    val versions = remember(have) { have.orEmpty().filterIsInstance<Plugin.Ready>().associate { it.packageName to it.info.versionCode } }
    val there = list?.plugins.orEmpty()
    val languages = remember(there) { there.flatMap { it.languages }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val phone = LocalConfiguration.current.locales[0].language
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    // Starts with the app's language when the list has enough to choose from.
    val language = chosen ?: if (there.size > 12 && "en" in languages) "en" else ANY
    val shown = remember(there, query, language) {
        val words = query.trim().lowercase()
        there.filter { p ->
            (language == ANY || language in p.languages || "all" in p.languages) &&
                (words.isEmpty() || (listOf(p.name) + p.sourceNames).any { words in it.lowercase() })
        }.sortedWith(compareBy({ !it.works }, { it.name.lowercase() }))
    }

    LazyColumn(Modifier.fillMaxSize().background(c.paper), contentPadding = PaddingValues(bottom = 60.dp)) {
        item { PageTop(list?.name ?: "Pick sources", onBack = shell::back) }
        item {
            val text = list?.let { "From ${SourceListReader.hostOf(link)}. Someone else made this list, so add only what you trust." } ?: if (problem == null) "Opening the list" else null
            if (text != null) Txt(text, Modifier.padding(horizontal = LumiShape.margin), color = c.ink2)
            problem?.let { Notice(it, Modifier.padding(horizontal = LumiShape.margin, vertical = 10.dp), "Try again") { attempt++ } }
        }
        if (there.size > 12) {
            item {
                Row(
                    Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 10.dp).background(c.paper).border(LumiShape.border, c.ink)
                        .height(54.dp).fillMaxWidth().padding(start = 13.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Search)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Txt("Name of a source", style = anek(18f, 550), color = c.ink2, maxLines = 1)
                        BasicTextField(
                            query, { query = it },
                            Modifier.fillMaxWidth().semantics { contentDescription = "Search this list" },
                            textStyle = anek(18f, 550).copy(color = c.ink),
                            cursorBrush = SolidColor(c.blueInk),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        )
                    }
                    if (query.isNotEmpty()) IconButton(Icons.Close, "Clear", { query = "" })
                }
            }
        }
        if (languages.size > 1) {
            item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Chip("Every language", { chosen = ANY }, selected = language == ANY)
                    (listOf("en", phone).filter { it in languages } + languages).distinct().filter { it != "all" }.forEach { code ->
                        Chip(languageName(code), { chosen = code }, selected = language == code)
                    }
                }
            }
        }
        if (list != null) {
            item {
                Txt(
                    if (shown.isEmpty()) (if (query.isBlank()) "Nothing here in ${languageName(language)}." else "No match for “${query.trim()}”.") else count(shown.size, "source"),
                    Modifier.padding(horizontal = LumiShape.margin, vertical = 11.dp), anek(15f, 450), c.ink2,
                )
            }
        }
        items(shown, key = { it.packageName }) { p ->
            Hairline()
            PluginRow(p, versions[p.packageName]) {
                val from = list ?: return@PluginRow
                val about = (if (p.novels) "Novels, version " else "Version ") + "${p.versionName}, from ${from.name}" + if (p.adult) ". It has adult content" else ""
                shell.confirmSource(parts, p.name, about, p.novels) { parts.lists.add(p, from) }
            }
        }
    }
}

private const val ANY = "any"

@Composable
private fun PluginRow(p: ListedPlugin, have: Long?, onAdd: () -> Unit) {
    val names = p.languages.map(::languageName)
    val small = buildList {
        add(if (names.size > 3) "${names.size} languages" else names.joinToString(" and "))
        if (p.adult) add("adult content")
        if (!p.works) add("made for another version, so it won't work here")
    }.joinToString(", ")
    Column(Modifier.fillMaxWidth()) {
        Row2(p.name, small) {
            when {
                have != null && p.versionCode > have && p.works -> SlantButton("Update", onAdd, compact = true)
                have != null -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Check, color = Lumi.colors.ink2)
                    Txt("Added", color = Lumi.colors.ink2)
                }
                p.works -> SlantButton("Add", onAdd, icon = Icons.Plus, kind = ButtonKind.Soft, compact = true)
            }
        }
    }
}
