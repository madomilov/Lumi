package app.lumi.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalContext
import app.lumi.lumi
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import kotlinx.coroutines.launch
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Blue
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.anek

/** Changes between Lumi's two halves. [at] is 0 for comics and 1 for novels, and the blue marker follows it. It can sit on top of art, so it's the same by day and night. */
@Composable
fun Sides(at: () -> Float, onTurn: (novels: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val novels by remember(at) { derivedStateOf { at() > .5f } }
    Row(
        modifier.height(46.dp).background(Color.White).border(LumiShape.border, Ink).padding(LumiShape.border)
            .drawBehind { drawRect(Blue, Offset(at() * size.width / 2, 0f), Size(size.width / 2, size.height)) }.selectableGroup(),
    ) {
        listOf(false to "Comics", true to "Novels").forEach { (side, name) ->
            if (side) Box(Modifier.width(LumiShape.border).fillMaxHeight().background(Ink))
            val on = side == novels
            Box(
                Modifier.weight(1f).fillMaxHeight().selectable(on, role = Role.RadioButton, interactionSource = null, indication = null) { onTurn(side) },
                contentAlignment = Alignment.Center,
            ) { Txt(name, Modifier.padding(top = 2.dp), anek(16f, 650), Ink, maxLines = 1) }
        }
    }
}

/** The same on a page that shows one half at a time. The library is on that side as well then. */
@Composable
fun Sides(novels: Boolean, modifier: Modifier = Modifier) {
    val parts = LocalContext.current.lumi
    val at by animateFloatAsState(if (novels) 1f else 0f, tween(if (Lumi.calm) 0 else LumiMotion.CONTROL, easing = LumiMotion.ease), label = "side")
    Sides({ at }, { side -> parts.scope.launch { parts.settings.updateData { it.copy(novels = side) } } }, modifier)
}
