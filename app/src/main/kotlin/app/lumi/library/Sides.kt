package app.lumi.library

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lumi.lumi
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Blue
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.anek
import kotlinx.coroutines.launch

/** Changes between Lumi's two halves. It can sit on top of art, so it's the same by day and night. */
@Composable
fun Sides(novels: Boolean, modifier: Modifier = Modifier) {
    val parts = LocalContext.current.lumi
    Row(modifier.height(46.dp).background(Color.White).border(LumiShape.border, Ink).padding(LumiShape.border).selectableGroup()) {
        listOf(false to "Comics", true to "Novels").forEach { (side, name) ->
            if (side) Box(Modifier.width(LumiShape.border).fillMaxHeight().background(Ink))
            val on = side == novels
            Box(
                Modifier.weight(1f).fillMaxHeight().background(if (on) Blue else Color.White)
                    .selectable(on, role = Role.RadioButton, interactionSource = null, indication = null) {
                        parts.scope.launch { parts.settings.updateData { it.copy(novels = side) } }
                    },
                contentAlignment = Alignment.Center,
            ) { Txt(name, Modifier.padding(top = 2.dp), anek(16f, if (on) 750 else 600), Ink, maxLines = 1) }
        }
    }
}
