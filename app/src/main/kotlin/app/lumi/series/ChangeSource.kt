package app.lumi.series

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lumi.AppParts
import app.lumi.data.Banners
import app.lumi.data.Series
import app.lumi.data.friendlyMessage
import app.lumi.engine.label
import app.lumi.library.SheetTitle
import app.lumi.novels.isNovels
import app.lumi.ui.Shell
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Row2
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private class Copy(val text: String, val series: SManga? = null)

/** Lets the user load a series from another source that has it. */
fun Shell.changeSource(parts: AppParts, series: Series) = showSheet { LoadFrom(parts, this@changeSource, series) }

@Composable
private fun ColumnScope.LoadFrom(parts: AppParts, shell: Shell, series: Series) {
    val others = remember { parts.sources.entries.value.orEmpty().filter { it.on && it.source.id != series.sourceId && it.source.isNovels == series.novel } }
    val copies = remember { mutableStateMapOf<Long, Copy>() }
    val wanted = remember { Banners.plain(series.title) }
    LaunchedEffect(Unit) {
        val few = Semaphore(4)
        others.forEach { entry ->
            val source = entry.source
            launch {
                copies[source.id] = few.withPermit {
                    try {
                        val found = parts.turns.now(source.id) { withContext(Dispatchers.IO) { withTimeout(30_000) { source.getSearchManga(1, series.title, source.getFilterList()) } } }.mangas
                        val same = found.find { Banners.plain(it.title) == wanted }
                        val close = same ?: found.firstOrNull()
                        when {
                            same != null -> Copy("Has it. Tap to switch", same)
                            close != null -> Copy("Closest match: ${close.title}", close)
                            else -> Copy("Doesn't have it")
                        }
                    } catch (e: TimeoutCancellationException) {
                        Copy("It took too long to answer.")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Copy(friendlyMessage(e))
                    }
                }
            }
        }
    }
    SheetTitle("Load from")
    Row2(parts.sources.name(series.sourceId) ?: "Source removed", "Loads from this source now") { Icon(Icons.Check) }
    others.forEach { entry ->
        val source = entry.source
        val copy = copies[source.id]
        val found = copy?.series
        Row2(
            entry.label(parts.sources.entries.value.orEmpty()),
            copy?.text ?: "Looking for it",
            onClick = if (found == null) null else ({
                shell.hideSheet()
                shell.say("Switching to ${source.name}.")
                parts.scope.launch {
                    try {
                        parts.library.move(series.id, source, found)
                        shell.say("Now loading from ${source.name}.")
                    } catch (e: IllegalStateException) {
                        shell.say(e.message ?: "That didn't work.")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        shell.say("Still loading from the old source. ${friendlyMessage(e)}")
                    }
                }
            }),
        )
    }
    if (others.isEmpty()) Txt("No other source is on.", Modifier.padding(horizontal = LumiShape.margin, vertical = 10.dp), color = Lumi.colors.ink2)
}
