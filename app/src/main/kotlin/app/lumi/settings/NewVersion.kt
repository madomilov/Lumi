package app.lumi.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.AppParts
import app.lumi.BuildConfig
import app.lumi.data.megabytes
import app.lumi.library.SheetTitle
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.Shell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.updates.NewVersion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.roundToInt

/** Says it once when there's a new version. After that it waits in Settings. */
@Composable
fun TellAboutNewVersion(shell: Shell) {
    val parts = LocalContext.current.lumi
    LaunchedEffect(Unit) {
        val new = try { parts.updates.check() } catch (e: IOException) { null } ?: return@LaunchedEffect
        if (parts.settings.data.first().newVersionSeen == new.name) return@LaunchedEffect
        parts.settings.updateData { it.copy(newVersionSeen = new.name) }
        shell.say("Lumi ${new.name} is out.", "See it") { shell.showNewVersion(new) }
    }
}

/** Looks now, because the user asked. */
fun Shell.lookForNewVersion(parts: AppParts) = parts.scope.launch {
    try {
        val new = parts.updates.check(force = true)
        if (new == null) say("You have the newest Lumi.") else showNewVersion(new)
    } catch (e: IOException) {
        say("Couldn't look for a new version. Check your internet.")
    }
}

fun Shell.showNewVersion(new: NewVersion) = showSheet { NewVersionSheet(new) }

@Composable
private fun NewVersionSheet(new: NewVersion) {
    val activity = LocalActivity.current
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val side = Modifier.padding(horizontal = LumiShape.margin)
    val loading by parts.updates.loading.collectAsStateWithLifecycle()
    var problem by remember { mutableStateOf<String?>(null) }

    fun update() {
        problem = null
        // Goes on if the sheet is closed. Then the file is there the next time.
        parts.scope.launch {
            try {
                val file = parts.updates.load(new)
                activity?.startActivity(parts.updates.installer(file))
            } catch (e: ActivityNotFoundException) {
                problem = "Android didn't open its installer."
            } catch (e: IOException) {
                problem = if (e.message?.startsWith("The file") == true) e.message else "The download stopped. Check your internet and try again."
            }
        }
    }

    SheetTitle("Lumi ${new.name}")
    Txt("You have ${BuildConfig.VERSION_NAME}." + if (new.bytes > 0) " This one is ${megabytes(new.bytes)}." else "", side.padding(bottom = 10.dp), color = Lumi.colors.ink2)
    if (new.notes.isNotEmpty()) Txt(new.notes, side.padding(bottom = 10.dp))
    Txt(
        problem ?: "Your library, progress and downloads stay. Android asks you before it installs.",
        side.padding(top = 4.dp).heightIn(min = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
        LumiType.small, if (problem == null) Lumi.colors.ink2 else Lumi.colors.danger,
    )
    Row(side.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SlantButton("Not now", shell::hideSheet, Modifier.weight(1f), kind = ButtonKind.Soft)
        SlantButton(loading?.let { "Loading ${(it * 100).roundToInt()}%" } ?: "Update", ::update, Modifier.weight(1f), enabled = loading == null)
    }
}
