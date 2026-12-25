package app.lumi.sources

import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.ConfigurableSource
import app.lumi.ui.theme.anek
import app.lumi.ui.components.OpenFileIn
import app.lumi.ui.components.tap
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Row2
import app.lumi.ui.Shell
import app.lumi.ui.Screen
import app.lumi.engine.SourceListReader
import app.lumi.engine.SourceLists
import app.lumi.engine.PluginLoader
import app.lumi.engine.Linked
import app.lumi.AppParts
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lumi.data.friendlyMessage
import app.lumi.engine.NotAList
import app.lumi.engine.Plugin
import app.lumi.engine.PluginProblem
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lets the user paste a link or pick a file, and adds what's there if they say yes. */
@Composable
fun rememberAddSource(): () -> Unit {
    val context = LocalContext.current
    val shell = LocalShell.current
    val parts = context.lumi
    val ui = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(OpenFileIn("Download")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ui.launch {
            try {
                val input = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri) } ?: error("That file can't be opened.")
                shell.confirmSource(parts, parts.sources.inspect(input))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shell.say(friendlyMessage(e))
            }
        }
    }
    return {
        shell.showSheet {
            // Some file apps don't know the type of a source file, so every type is allowed.
            LinkSheet { pick.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")) }
        }
    }
}

@Composable
private fun ColumnScope.LinkSheet(onFile: () -> Unit) {
    val c = Lumi.colors
    val shell = LocalShell.current
    val parts = LocalContext.current.lumi
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val lists by remember { parts.settings.data.map(::listsOf) }.collectAsStateWithLifecycle(emptyList())
    val side = Modifier.padding(horizontal = LumiShape.margin)

    fun check() {
        if (busy) return
        SourceLists.problemWith(link.trim())?.let { problem = it; return }
        problem = ""
        busy = true
        scope.launch {
            try {
                when (val there = parts.lists.open(link)) {
                    is Linked.File -> shell.confirmSource(parts, there.candidate)
                    is Linked.List -> shell.open(Screen.Pick(there.list.link))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.cause?.let { Log.w("LumiPlugins", "Can't read that list", it) }
                problem = if (e is HttpException) "There's nothing at that link (${e.code})." else friendlyMessage(e)
            } finally {
                busy = false
            }
        }
    }

    Txt("Add a source", side.padding(bottom = 6.dp).semantics { heading() }, LumiType.sheetTitle)
    Txt("Paste the link to a source or a list of them, or pick a source file you've already downloaded.", side.padding(bottom = 14.dp), color = c.ink2)
    Row(side.fillMaxWidth().background(c.paper).border(LumiShape.border, c.ink).height(54.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
            if (link.isEmpty()) Txt("https://", color = c.ink2)
            BasicTextField(
                link, { link = it; problem = "" },
                Modifier.fillMaxWidth().semantics { contentDescription = "Link to a source" },
                textStyle = LumiType.body.copy(color = c.ink),
                cursorBrush = SolidColor(c.blueInk),
                singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri, ImeAction.Go),
                keyboardActions = KeyboardActions { check() },
            )
        }
        Box(
            Modifier.fillMaxHeight().background(c.wash).tap {
                scope.launch {
                    val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
                    if (text.isNullOrEmpty()) problem = "There's no text to paste." else { link = text; problem = "" }
                }
            }.padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Txt("Paste", style = anek(16f, 700)) }
    }
    Txt(problem, side.padding(top = 6.dp).heightIn(min = 24.dp).semantics { liveRegion = LiveRegionMode.Assertive }, LumiType.small, c.danger)
    Row(side.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SlantButton("Use a file", { shell.hideSheet(); onFile() }, Modifier.weight(1f), icon = Icons.Folder, kind = ButtonKind.Soft)
        SlantButton(if (busy) "Checking" else "Check link", ::check, Modifier.weight(1f), enabled = !busy)
    }
    if (lists.isNotEmpty()) {
        Txt("Your lists", side.padding(top = 14.dp).semantics { heading() }, LumiType.section)
        lists.forEach { (saved, name) -> Row2(name, SourceListReader.hostOf(saved), onClick = { shell.open(Screen.Pick(saved)) }) { Icon(Icons.Next) } }
    }
}

/** Shows what a source file is, and adds it if the user says yes. */
private fun Shell.confirmSource(parts: AppParts, candidate: PluginLoader.Candidate) = confirmSource(
    parts, candidate.info.name, listOfNotNull("Novels".takeIf { candidate.info.novels }, "version ${candidate.info.versionName}").joinToString(", ").replaceFirstChar { it.uppercase() } + if (candidate.info.adult) ". It has adult content" else "",
    candidate.info.novels, onCancel = candidate::discard,
) { parts.sources.add(candidate) }

/** Asks before adding a source. [add] goes on even if the user leaves the screen. */
fun Shell.confirmSource(parts: AppParts, name: String, about: String, novels: Boolean, onCancel: () -> Unit = {}, add: suspend () -> Plugin) = showSheet {
    AddSheet(name, about, novels, { hideSheet(); onCancel() }) {
        hideSheet()
        parts.scope.launch { addSource(name, add) }
    }
}

/** Adds a source and says how it went. */
suspend fun Shell.addSource(name: String, add: suspend () -> Plugin) {
    say("Adding $name.")
    // Some can't do anything before they're set up, for example without the address of a server.
    var own: Long? = null
    say(
        try {
            when (val added = add()) {
                is Plugin.Ready -> {
                    own = added.sources.singleOrNull { it is ConfigurableSource }?.id
                    "Added ${added.name}."
                }
                is Plugin.Broken -> "${added.name} was added, but it doesn't work. ${added.problem.message}"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PluginProblem) {
            "Couldn't add $name. ${e.message}"
        } catch (e: NotAList) {
            "Couldn't add $name. ${e.message}"
        } catch (e: Exception) {
            if (e is HttpException && e.code == 404) "Couldn't add $name. Its file isn't there any more." else "Couldn't add $name. ${friendlyMessage(e)}"
        },
        if (own != null) "Settings" else null,
    ) { own?.let { open(Screen.SourceSettings(it)) } }
}

@Composable
private fun AddSheet(name: String, about: String, novels: Boolean, onCancel: () -> Unit, onAdd: () -> Unit) {
    Column(Modifier.padding(horizontal = LumiShape.margin)) {
        Txt(name, Modifier.padding(bottom = 6.dp).semantics { heading() }, LumiType.sheetTitle)
        Txt(about, Modifier.padding(bottom = 14.dp), color = Lumi.colors.ink2)
        Txt(
            if (novels) "It runs sealed off from the rest of Lumi. It can load chapters, but it can't see your library or your files."
            else "A source runs inside Lumi, so it can use the internet and see your library. Only add one if you trust who made it.",
            Modifier.padding(bottom = 14.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SlantButton("Cancel", onCancel, Modifier.weight(1f), kind = ButtonKind.Soft)
            SlantButton("Add source", onAdd, Modifier.weight(1f))
        }
    }
}
