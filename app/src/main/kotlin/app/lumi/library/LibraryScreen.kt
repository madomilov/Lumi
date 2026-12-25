package app.lumi.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.lumi
import app.lumi.sources.rememberAddSource
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.EmptyPage
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType

/** The first comic page, before anything is drawn on it. */
private val blankPage = Pencil(
    412f, 476f,
    bold = listOf(
        "M10 76L402 76L402 262L10 296Z", "M10 308L206 291L186 460L10 460Z", "M218 290L402 274L402 460L198 460Z",
        "M262 102A44 56 0 1 0 262 214A44 56 0 1 0 262 102Z", "M219 166Q266 180 304 160M264 102Q276 158 262 214",
        "M96 336A30 38 0 1 0 96 412A30 38 0 1 0 96 336Z", "M67 380Q92 390 125 376M94 336Q84 374 96 412",
        "M304 322A33 42 0 1 0 304 406A33 42 0 1 0 304 322Z", "M272 370Q306 380 336 366M306 322Q314 364 304 406",
    ),
    light = listOf(
        "M6 80L406 73M14 70L12 302M398 70L405 268", "M10 200Q120 150 220 210T402 190M40 90L150 240M70 90L170 230",
        "M244 212Q238 246 196 268M282 212Q288 242 338 256", "M80 410Q74 436 40 456M112 410Q118 436 156 456",
    ),
)

@Composable
fun LibraryScreen() {
    val shell = LocalShell.current
    val sources by LocalContext.current.lumi.sources.entries.collectAsStateWithLifecycle()
    val addSource = rememberAddSource()
    val count = sources?.count { it.on } ?: return
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(top = 14.dp)) {
        NameMark(Modifier.padding(start = 14.dp))
        if (count > 0) {
            EmptyPage(blankPage, "Nothing on the page yet", "${if (count == 1) "1 source" else "$count sources"} ready. Search ${if (count == 1) "it" else "them"} and open something to read.") {
                SlantButton("Find a series", { shell.openTab(Screen.Search) }, icon = Icons.Search)
            }
        } else {
            EmptyPage(blankPage, "Your library starts blank", "Lumi comes without any sources. Add one, and Lumi can search it and load chapters from it.") {
                SlantButton("Add a source", addSource, icon = Icons.Plus)
            }
        }
    }
}

/** Lumi's name in its white box. */
@Composable
private fun NameMark(modifier: Modifier = Modifier) = Box(
    modifier.height(46.dp).background(Color.White).border(LumiShape.border, Ink).padding(start = 14.dp, end = 14.dp, top = 2.dp),
    contentAlignment = Alignment.Center,
) { Txt("Lumi", Modifier.semantics { heading() }, LumiType.mark, Ink) }
