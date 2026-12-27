package app.lumi.settings

import app.lumi.data.Pace
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import app.lumi.ui.components.buttonRoom
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.AppParts
import app.lumi.BuildConfig
import app.lumi.backup.BackupInfo
import app.lumi.backup.Backups
import app.lumi.backup.SavedBackup
import app.lumi.data.LumiSettings
import app.lumi.data.count
import app.lumi.data.friendlyMessage
import app.lumi.library.SheetTitle
import app.lumi.lumi
import app.lumi.novels.TextSettingsSheet
import app.lumi.reader.ReaderSettingsSheet
import app.lumi.novels.fromFiles
import app.lumi.ui.LocalShell
import app.lumi.ui.Shell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Notice
import app.lumi.ui.components.OpenFileIn
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.Row2
import app.lumi.ui.components.SectionTitle
import app.lumi.ui.components.Segments
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.SwitchRow
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.ThemeChoice
import app.lumi.updates.Alerts
import app.lumi.updates.alertFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val parts = context.lumi
    val shell = LocalShell.current
    val now by parts.settings.data.collectAsStateWithLifecycle(null)
    val library by remember { parts.library.library() }.collectAsStateWithLifecycle(emptyList())
    val new by parts.updates.new.collectAsStateWithLifecycle()
    val s = now ?: return
    fun change(block: (LumiSettings) -> LumiSettings) = parts.scope.launch { parts.settings.updateData { block(it) } }
    // Asked again when the user comes back from Android's own settings.
    var allowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        allowed = parts.alerts.allowed
        onPauseOrDispose { }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) parts.scope.launch {
            parts.backups.setFolder(uri)
            shell.say("Backups now go to ${parts.backups.folderName(uri.toString())}.")
        }
    }
    val restore = rememberRestore()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTop("Settings", onBack = shell::back)
        new?.let { v -> Notice("Lumi ${v.name} is out.", Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 14.dp), "See it") { shell.showNewVersion(v) } }
        SectionTitle("Appearance", Modifier.padding(top = 0.dp))
        Box(Modifier.padding(horizontal = LumiShape.margin)) {
            Segments(listOf(ThemeChoice.Day to "Day", ThemeChoice.Night to "Night", ThemeChoice.MatchPhone to "Match phone"), s.theme, { t -> change { it.copy(theme = t) } })
        }

        SectionTitle("New-chapter alerts")
        if (s.alerts && !allowed) {
            Notice("Android is blocking Lumi's alerts.", Modifier.padding(horizontal = LumiShape.margin, vertical = 6.dp), "Allow them") {
                try { context.startActivity(Alerts.settings(context)) } catch (e: ActivityNotFoundException) { shell.say("Look for Lumi's notifications in your phone's settings.") }
            }
        }
        // Books from files never get new chapters, and the others stay quiet.
        val followed = library.filter { !it.series.fromFiles && it.series.pace == Pace.Following }
        val bells = followed.count { it.series.alerts }
        SwitchRow(
            "Alert me about new chapters",
            if (!s.alerts) "Off for every series" else if (followed.isEmpty()) "For each series you follow" else "On for $bells of ${followed.size} series. Quiet while you're far behind. Change it on each series page",
            s.alerts, { on -> change { it.copy(alerts = on) } },
        )
        Row2(
            "Look for new chapters",
            "${every(s.checkEveryHours)}. " + if (s.lastCheckAt > 0) "Last time: ${Backups.day(s.lastCheckAt)}" else "Not done yet",
            onClick = {
                shell.showSheet {
                    SheetTitle("Look for new chapters")
                    listOf(1, 6, 12, 24).forEach { h ->
                        Row2(every(h), null, onClick = { shell.hideSheet(); change { it.copy(checkEveryHours = h) } }) { if (h == s.checkEveryHours) Icon(Icons.Check) }
                    }
                }
            },
        ) { Icon(Icons.Next) }
        Row2("Show a sample alert", "See what one looks like", onClick = { parts.scope.launch { shell.sampleAlert(parts) } })

        SectionTitle("Backup")
        s.backupProblem?.let { Notice(it, Modifier.padding(horizontal = LumiShape.margin, vertical = 6.dp), "Pick a folder") { pickFolder.launch(null) } }
        SwitchRow("Back up every day", if (s.dailyBackup) "Overnight. Keeps the last ${Backups.KEEP}" else "Off. Your library is only on this phone", s.dailyBackup, { on -> change { it.copy(dailyBackup = on) } })
        val folder by produceState("", s.backupFolder) { value = withContext(Dispatchers.IO) { parts.backups.folderName(s.backupFolder) } }
        Row2("Backup folder", folder, onClick = {
            shell.showSheet {
                SheetTitle("Backup folder")
                Txt(
                    "A backup is one small file. Pick a folder that syncs somewhere to keep a copy off this phone.",
                    Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 8.dp), color = Lumi.colors.ink2,
                )
                Row2(Backups.DEFAULT_FOLDER, null, icon = Icons.Folder, onClick = {
                    shell.hideSheet()
                    parts.scope.launch { parts.backups.setFolder(null); shell.say("Backups now go to ${Backups.DEFAULT_FOLDER}.") }
                }) { if (s.backupFolder == null) Icon(Icons.Check) }
                if (s.backupFolder != null) Row2(folder, null, icon = Icons.Folder, onClick = shell::hideSheet) { Icon(Icons.Check) }
                Row2("Another folder", null, icon = Icons.Plus, onClick = { shell.hideSheet(); pickFolder.launch(null) }) { Icon(Icons.Next) }
            }
        }) { Icon(Icons.Folder) }
        Row2("Back up now", "Last backup: ${if (s.lastBackupAt > 0) Backups.day(s.lastBackupAt) else "Not yet"}", onClick = {
            parts.scope.launch {
                shell.say(
                    when {
                        parts.backups.nothingToSave() -> "Your library is empty, so there's nothing to back up."
                        parts.backups.save() -> "Backed up to $folder."
                        else -> "The backup didn't work."
                    },
                )
            }
        })
        Row2("Restore from a backup", "Library, reading progress and settings", onClick = restore) { Icon(Icons.Next) }

        SectionTitle("Library")
        SwitchRow("Suggest series when I'm caught up", if (s.suggest) "From AniList, based on what you've read" else "Off", s.suggest, { on -> change { it.copy(suggest = on) } })

        SectionTitle("Reading")
        Row2("Comics", "Background, brightness, auto-scroll", onClick = { shell.showSheet { ReaderSettingsSheet() } }) { Icon(Icons.Next) }
        Row2("Novels", "Font, text size, background, auto-scroll", onClick = { shell.showSheet { TextSettingsSheet(sample = true) } }) { Icon(Icons.Next) }

        SectionTitle("About")
        Row2("Lumi ${BuildConfig.VERSION_NAME}", if (new == null) "Look for a new version" else "Version ${new?.name} is out", onClick = { shell.lookForNewVersion(parts) }) { Icon(Icons.Refresh) }
        Box(Modifier.buttonRoom().height(28.dp))
    }
}

private fun every(hours: Int) = when (hours) {
    1 -> "Every hour"
    24 -> "Every day"
    else -> "Every $hours hours"
}

private suspend fun Shell.sampleAlert(parts: AppParts) {
    if (!parts.alerts.allowed) return say("Android is blocking Lumi's alerts. Allow them first.")
    for (series in parts.database.series().libraryOnce()) {
        val newest = parts.library.chaptersOnce(series.id).lastOrNull() ?: continue
        return parts.alerts.show(listOf(alertFor(series, listOf(newest), Int.MAX_VALUE)))
    }
    say("Add a series first. Then the sample can show its cover.")
}

/** Opens the list of backups to restore from. */
@Composable
fun rememberRestore(): () -> Unit {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val pick = rememberLauncherForActivityResult(OpenFileIn(Backups.DEFAULT_FOLDER)) { uri ->
        if (uri != null) parts.scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { parts.backups.readInfo(parts.backups.open(uri)) }
                shell.showSheet { ConfirmRestore(info) { shell.restore(parts, uri) } }
            } catch (e: Exception) {
                shell.say(friendlyMessage(e))
            }
        }
    }
    return {
        shell.showSheet {
            val saved by produceState<List<SavedBackup>?>(null) { value = parts.backups.saved() }
            SheetTitle("Restore from a backup")
            Txt("This replaces your library, progress, sources and settings.", Modifier.padding(horizontal = LumiShape.margin).padding(bottom = 8.dp), color = Lumi.colors.ink2)
            saved.orEmpty().forEach { b -> Row2(Backups.day(b.info.madeAt), count(b.info.series, "series", "series"), onClick = { shell.restore(parts, b.uri) }) }
            Row2("Pick a backup file", if (saved?.isEmpty() == true) "Look in ${Backups.DEFAULT_FOLDER}, or where you kept them" else null, icon = Icons.Folder, onClick = {
                shell.hideSheet()
                pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }) { Icon(Icons.Next) }
        }
    }
}

@Composable
private fun ConfirmRestore(info: BackupInfo, onYes: () -> Unit) {
    val shell = LocalShell.current
    Column(Modifier.padding(horizontal = LumiShape.margin)) {
        Txt("Restore this backup?", Modifier.padding(bottom = 6.dp), app.lumi.ui.theme.LumiType.sheetTitle)
        Txt(
            "${Backups.day(info.madeAt)}, with ${count(info.series, "series", "series")}" +
                if (info.sources.isEmpty()) "." else " and ${count(info.sources.size, "source")}: ${info.sources.joinToString()}.",
            Modifier.padding(bottom = 12.dp), color = Lumi.colors.ink2,
        )
        Txt("It replaces your library, progress, sources and settings. Only restore a file you made yourself, because its sources will run inside Lumi.", Modifier.padding(bottom = 14.dp))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SlantButton("Cancel", shell::hideSheet, Modifier.weight(1f), kind = ButtonKind.Soft)
            SlantButton("Restore", onYes, Modifier.weight(1f))
        }
    }
}

private fun Shell.restore(parts: AppParts, uri: Uri) {
    hideSheet()
    parts.scope.launch {
        say("Restoring.")
        try {
            val undo = withContext(Dispatchers.IO) { parts.backups.restore(parts.backups.open(uri)) }
            say("Backup restored.", "Undo") { parts.scope.launch { undo(); say("Everything is back as it was.") } }
        } catch (e: Exception) {
            say(friendlyMessage(e))
        }
    }
}
