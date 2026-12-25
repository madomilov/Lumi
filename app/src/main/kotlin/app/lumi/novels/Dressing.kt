package app.lumi.novels

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lumi.data.CoverKind
import app.lumi.data.OwnLook
import app.lumi.data.Series
import app.lumi.data.SpineKind
import app.lumi.data.friendlyMessage
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Segments
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Where a picture ends up when it's dragged and pinched inside [box]. [x], [y] and [zoom] mean the same as in [OwnLook]. */
internal data class Moved(val x: Float, val y: Float, val zoom: Float) {
    /** [picture] fills the box at zoom 1. Zooming keeps the middle where it is. */
    fun by(drag: Offset, pinch: Float, picture: Size, box: Size, zooms: ClosedFloatingPointRange<Float>): Moved {
        if (picture.minDimension <= 0f || box.minDimension <= 0f) return this
        val fill = maxOf(box.width / picture.width, box.height / picture.height)
        val next = (zoom * pinch).coerceIn(zooms)
        fun side(at: Float, drag: Float, whole: Float, room: Float): Float {
            val before = whole * fill * zoom
            val after = whole * fill * next
            val middle = ((before - room) * at + room / 2) / before
            val spare = after - room
            return if (spare < 1f) at else ((middle * after - room / 2 - drag) / spare).coerceIn(0f, 1f)
        }
        return Moved(side(x, drag.x, picture.width, box.width), side(y, drag.y, picture.height, box.height), next)
    }
}

/** A book whose looks are being changed. The shelf shows it like this while the sheet is open. */
@Stable
internal class Dressing(val id: Long, first: OwnLook) {
    var look by mutableStateOf(first)

    /** The front book shows its spine while that's what is being changed. */
    var spine by mutableStateOf(false)

    /** The sizes of the pictures on it, once they're there. */
    var coverSize = Size.Zero
    var spineSize = Size.Zero

    /** Dragging on the shelf. [cover] and [back] are the sizes of the book's sides. */
    fun drag(by: Offset, pinch: Float, cover: Size, back: Size) {
        val l = look
        if (spine) {
            if (l.spine != SpineKind.Strip && l.spine != SpineKind.Own) return
            Moved(l.spineX, l.spineY, l.spineZoom).by(by, pinch, spineSize, back, 1f..8f).let { look = l.copy(spineX = it.x, spineY = it.y, spineZoom = it.zoom) }
        } else if (l.cover != CoverKind.Cloth) {
            Moved(l.x, l.y, 1f).by(by, 1f, coverSize, cover, 1f..1f).let { look = l.copy(x = it.x, y = it.y) }
        }
    }
}

/** How close the strip of the cover starts, so that it shows more than a sliver of everything. */
private const val STRIP_ZOOM = 1.8f

/** Each kind of spine starts in its own place. A picture of a real spine has its name on it, so Lumi leaves its own off. */
internal fun OwnLook.withSpine(kind: SpineKind) = copy(
    spine = kind, colour = colour ?: CLOTH[1].toArgb(),
    spineX = .5f, spineY = if (kind == SpineKind.Strip) .66f else .5f, spineZoom = if (kind == SpineKind.Strip) STRIP_ZOOM else 1f,
    named = if (kind == spine) named else kind != SpineKind.Own,
)

/** What can be changed about a book. It stands below the shelf, so that every change shows there. */
@Composable
internal fun DressSheet(dress: Dressing, series: Series, room: Dp, onDone: () -> Unit) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val scope = rememberCoroutineScope()
    val look = dress.look
    var forSpine by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val spine = forSpine
        scope.launch {
            try {
                val (name, picture) = parts.pictures.keep(uri)
                val l = dress.look
                dress.look = if (spine) l.withSpine(SpineKind.Own).copy(spinePicture = name)
                else l.copy(cover = CoverKind.Own, picture = name, pictureColour = spineOf(sample(picture))?.toArgb(), x = .5f, y = .5f)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shell.say(friendlyMessage(e))
            }
        }
    }
    fun pickFor(spine: Boolean) {
        forSpine = spine
        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Column(Modifier.fillMaxWidth().heightIn(min = room).padding(horizontal = LumiShape.margin), verticalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.fillMaxWidth()) {
            Segments(listOf(false to "Cover", true to "Spine"), dress.spine, { dress.spine = it })
            Spacer(Modifier.height(10.dp))
            if (!dress.spine) {
                Options(listOf(CoverKind.Original to "Original", CoverKind.Own to "Your picture", CoverKind.Cloth to "Plain cloth"), look.cover) { kind ->
                    if (kind == CoverKind.Own && (look.picture == null || look.cover == CoverKind.Own)) return@Options pickFor(spine = false)
                    dress.look = look.copy(
                        cover = kind, x = .5f, y = .5f, cloth = look.cloth ?: CLOTH.first().toArgb(),
                        spine = if (kind == CoverKind.Cloth && look.spine == SpineKind.Strip) SpineKind.Automatic else look.spine,
                    )
                }
                More {
                    when (look.cover) {
                        CoverKind.Original -> Say("The cover it came with.")
                        CoverKind.Own -> Say("Drag it on the shelf to move it. Tap \u201CYour picture\u201D again for another one.")
                        CoverKind.Cloth -> Colours(CLOTH.take(7), look.cloth) { dress.look = look.copy(cloth = it) }
                    }
                }
            } else {
                val plain = look.cover == CoverKind.Cloth || look.cover == CoverKind.Original && series.coverUrl == null
                Options(
                    listOfNotNull(SpineKind.Automatic to "Automatic", SpineKind.Colour to "Colour", (SpineKind.Strip to "Strip").takeIf { !plain }, SpineKind.Own to "Picture"),
                    look.spine,
                ) { kind ->
                    if (kind == SpineKind.Own && (look.spinePicture == null || look.spine == SpineKind.Own)) return@Options pickFor(spine = true)
                    dress.look = look.withSpine(kind)
                }
                More {
                    when (look.spine) {
                        SpineKind.Automatic -> Say("Its colour comes from the cover.")
                        SpineKind.Colour -> {
                            val own = listOfNotNull(series.copy(look = look.copy(spine = SpineKind.Automatic)).cloth, accentOf(series.id).takeIf { !plain })
                            Colours((own + CLOTH).distinct().take(8), look.colour) { dress.look = look.copy(colour = it) }
                        }
                        SpineKind.Strip -> Say("A part of the cover. Drag it on the shelf to move it, and pinch to zoom.")
                        SpineKind.Own -> Say("Drag it on the shelf to move it, and pinch to zoom. Tap \u201CPicture\u201D again for another one.")
                    }
                }
                NameOnSpine(series.title, look) { dress.look = it }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SlantButton("Restore defaults", { dress.look = OwnLook() }, Modifier.weight(1.3f), kind = ButtonKind.Soft, compact = true, enabled = !look.untouched)
            SlantButton("Done", onDone, Modifier.weight(1f), compact = true)
        }
    }
}

@Composable
private fun <T> Options(all: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) = Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val c = Lumi.colors
    all.forEach { (value, name) ->
        val on = value == selected
        Box(
            Modifier.weight(1f).height(48.dp).background(if (on) c.blue else c.wash)
                .selectable(on, role = Role.RadioButton, interactionSource = null, indication = null) { onPick(value) }.padding(horizontal = 3.dp),
            contentAlignment = Alignment.Center,
        ) { Txt(name, Modifier.padding(top = 3.dp), anek(15f, 650, 92f, 1.1f).copy(textAlign = TextAlign.Center), if (on) c.onBlue else c.ink, maxLines = 1) }
    }
}

/** Below the options, always as high, so nothing jumps when another one is picked. */
@Composable
private fun More(content: @Composable () -> Unit) = Box(Modifier.fillMaxWidth().height(62.dp), contentAlignment = Alignment.CenterStart) { content() }

@Composable
private fun Say(text: String) = Txt(text, style = LumiType.small, color = Lumi.colors.ink2, maxLines = 3)

@Composable
private fun Colours(all: List<Color>, selected: Int?, onPick: (Int) -> Unit) = Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val c = Lumi.colors
    all.forEachIndexed { i, colour ->
        val on = colour.toArgb() == selected
        Box(
            Modifier.weight(1f).height(44.dp).background(colour)
                .then(if (on) Modifier.border(LumiShape.border, c.ink).padding(LumiShape.border).border(3.dp, c.sheet) else Modifier)
                .selectable(on, role = Role.RadioButton, interactionSource = null, indication = null) { onPick(colour.toArgb()) }
                .semantics { contentDescription = "Colour ${i + 1}" },
        )
    }
}

/** A shorter name, or none, because a picture of a real spine already has one. */
@Composable
private fun NameOnSpine(title: String, look: OwnLook, onChange: (OwnLook) -> Unit) {
    val c = Lumi.colors
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).height(46.dp).border(LumiShape.border, c.ink), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp, top = 3.dp), contentAlignment = Alignment.CenterStart) {
            val style = anek(16.5f, 600)
            if (!look.named) Txt("No name on the spine", style = style, color = c.ink2, maxLines = 1)
            else {
                if (look.name.isNullOrEmpty()) Txt(title, style = style, color = c.ink2, maxLines = 1)
                BasicTextField(
                    look.name.orEmpty(), { onChange(look.copy(name = it.take(60).ifEmpty { null })) },
                    Modifier.fillMaxWidth().semantics { contentDescription = "Name on the spine" },
                    textStyle = style.copy(color = c.ink), cursorBrush = SolidColor(c.blueInk), singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions { focus.clearFocus() },
                )
            }
        }
        Box(
            Modifier.height(46.dp).background(c.wash).border(LumiShape.border, c.ink).tap { focus.clearFocus(); onChange(look.copy(named = !look.named)) }.padding(start = 14.dp, end = 14.dp, top = 3.dp),
            contentAlignment = Alignment.Center,
        ) { Txt(if (look.named) "Hide name" else "Show name", style = anek(15f, 650, 92f), maxLines = 1) }
    }
}
