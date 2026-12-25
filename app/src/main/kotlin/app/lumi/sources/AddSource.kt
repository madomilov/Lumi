package app.lumi.sources

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import app.lumi.engine.Plugin
import app.lumi.engine.PluginInfo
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lets the user pick an extension file, shows what it is, and adds it if they say yes. */
@Composable
fun rememberAddSource(): () -> Unit {
    val context = LocalContext.current
    val shell = LocalShell.current
    val sources = context.lumi.sources
    // Adding goes on even if the user leaves this screen.
    val scope = context.lumi.scope
    val ui = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ui.launch {
            val candidate = try {
                val input = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri) } ?: error("That file can't be opened.")
                sources.inspect(input)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shell.say(friendlyMessage(e))
                return@launch
            }
            shell.showSheet {
                AddSheet(
                    candidate.info,
                    onCancel = { shell.hideSheet(); candidate.discard() },
                    onAdd = {
                        shell.hideSheet()
                        scope.launch(Dispatchers.Main) {
                            val message = try {
                                when (val added = sources.add(candidate)) {
                                    is Plugin.Ready -> "${added.name} added"
                                    is Plugin.Broken -> added.problem.message!!
                                }
                            } catch (e: Exception) {
                                friendlyMessage(e)
                            }
                            shell.say(message)
                        }
                    },
                )
            }
        }
    }
    // Some file apps don't know the type of an extension file, so every type is allowed.
    return { pick.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")) }
}

@Composable
private fun AddSheet(info: PluginInfo, onCancel: () -> Unit, onAdd: () -> Unit) {
    Column(Modifier.padding(horizontal = LumiShape.margin)) {
        Txt(info.name, Modifier.padding(bottom = 6.dp).semantics { heading() }, LumiType.sheetTitle)
        Txt("Version ${info.versionName}" + if (info.adult) ". It has adult content" else "", Modifier.padding(bottom = 14.dp), color = Lumi.colors.ink2)
        Txt(
            "A source runs inside Lumi, so it can use the internet and see your library. Only add one if you trust who made it.",
            Modifier.padding(bottom = 14.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SlantButton("Cancel", onCancel, Modifier.weight(1f), kind = ButtonKind.Soft)
            SlantButton("Add source", onAdd, Modifier.weight(1f))
        }
    }
}
