package app.lumi.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lumi.R
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class LumiColors(
    val night: Boolean,
    val paper: Color,
    val ink: Color,
    val ink2: Color,
    val line: Color,
    val wash: Color,
    val blueInk: Color,
    val hair: Color,
    val sheet: Color,
    val danger: Color,
    val pencil: Color,
) {
    /** Anything selected or switched on. The same by day and night, and text on it is always [onBlue]. */
    val blue: Color get() = Blue
    val onBlue: Color get() = Ink
    /** Text on [ink] and [danger]. */
    val onInk: Color get() = paper
    val onDanger: Color get() = if (night) paper else Color.White
}

/** Ink that stays dark at night, for art outlines, speech bubbles and white boxes. */
val Ink = Color(0xFF15131C)
val Blue = Color(0xFF9FD8EE)

val DayColors = LumiColors(
    night = false,
    paper = Color(0xFFFFFFFF), ink = Ink, ink2 = Color(0xFF5B5767), line = Ink,
    wash = Color(0xFFE6F3F9), blueInk = Color(0xFF17607F), hair = Color(0xFFD3DEE5),
    sheet = Color(0xFFFFFFFF), danger = Color(0xFFB01E24), pencil = Color(0xFF3F9FC4),
)

val NightColors = LumiColors(
    night = true,
    paper = Color(0xFF0E1929), ink = Color(0xFFEFF7FB), ink2 = Color(0xFFA6B8C8), line = Color(0xFF0E1929),
    wash = Color(0xFF1B2C42), blueInk = Blue, hair = Color(0xFF2C4058),
    sheet = Color(0xFF16243A), danger = Color(0xFFFF8F8A), pencil = Color(0xFF6FC0DE),
)

private val families = ConcurrentHashMap<String, FontFamily>()

@OptIn(ExperimentalTextApi::class)
private fun variable(font: Int, weight: Int, width: Float?): FontFamily =
    families.getOrPut("$font/$weight/$width") {
        val axes = listOfNotNull(FontVariation.weight(weight), width?.let { FontVariation.width(it) })
        FontFamily(Font(font, FontWeight(weight), variationSettings = FontVariation.Settings(*axes.toTypedArray())))
    }

/** For novels: a font made for books. */
val BookFont = FontFamily(
    Font(R.font.literata_regular), Font(R.font.literata_italic, style = FontStyle.Italic),
    Font(R.font.literata_bold, FontWeight.Bold), Font(R.font.literata_bold_italic, FontWeight.Bold, FontStyle.Italic),
)

/** For novels: a font made so that no two letters look alike. */
val ClearFont = FontFamily(
    Font(R.font.atkinson_regular), Font(R.font.atkinson_italic, style = FontStyle.Italic),
    Font(R.font.atkinson_bold, FontWeight.Bold), Font(R.font.atkinson_bold_italic, FontWeight.Bold, FontStyle.Italic),
)

/** For novels: Lumi's own font, at a weight that's good for long text. */
@OptIn(ExperimentalTextApi::class)
val PlainFont = FontFamily(
    Font(R.font.anek_latin, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(430))),
    Font(R.font.anek_latin, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(720))),
)

/** Anek Latin at any weight (100 to 800) and width (75 to 125). [lineHeight] is a multiple of [size]. */
fun anek(size: Float, weight: Int, width: Float = 100f, lineHeight: Float = 1.3f, spacing: Float = 0f) = TextStyle(
    fontFamily = variable(R.font.anek_latin, weight, width),
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = (size * lineHeight).sp,
    letterSpacing = spacing.em,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** The text styles of the design. For anything else, call [anek]. */
object LumiType {
    val pageTitle = anek(32f, 800, 118f, 1.08f, -.012f)
    val emptyTitle = anek(25f, 800, 118f, 1.08f, -.012f)
    val sheetTitle = anek(22f, 800, 118f, 1.08f, -.012f)
    val heading = anek(21f, 800, 118f, 1.08f, -.012f)
    val section = anek(20f, 800, 118f, 1.08f, -.012f)
    val mark = anek(23f, 800, 125f, 1f, -.03f)
    val body = anek(16f, 450, lineHeight = 1.4f)
    val row = anek(17f, 650, lineHeight = 1.25f)
    val small = anek(14.5f, 450, lineHeight = 1.35f)
    val button = anek(17f, 700, lineHeight = 1.2f)
    val tab = anek(13f, 550, lineHeight = 1.2f)
    val chapterNumber = anek(25f, 800, 85f, 1f).copy(fontFeatureSettings = "tnum")
    /** Only inside speech bubbles. */
    val bubble = TextStyle(
        fontFamily = variable(R.font.shantell_sans, 750, null),
        fontWeight = FontWeight(750),
        fontSize = 16.sp,
        lineHeight = 16.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
}

object LumiShape {
    val border = 2.5.dp
    val artLine = 3.dp
    /** Slant on the right edge of buttons. */
    val buttonSlant = 11.dp
    val sheetSlant = 24.dp
    val gutter = 7.dp
    val margin = 18.dp
}

object LumiMotion {
    val ease = CubicBezierEasing(.2f, .8f, .2f, 1f)
    const val CONTROL = 220
    const val SHEET = 280
    /** A page that opens, and one that closes. Going back should feel like nothing. */
    const val OPEN = 160
    const val CLOSE = 100
    const val COVER = 260
    const val COVER_BACK = 180
    /** Ink turning into colour, and back. */
    const val INK = 1100
}

private val LocalColors = staticCompositionLocalOf { DayColors }
private val LocalCalm = staticCompositionLocalOf { false }

object Lumi {
    val colors: LumiColors
        @Composable @ReadOnlyComposable get() = LocalColors.current

    /** True when the phone is set to remove animations. Then nothing should move, only change. */
    val calm: Boolean
        @Composable @ReadOnlyComposable get() = LocalCalm.current
}

enum class ThemeChoice { Day, Night, MatchPhone }

@Composable
fun LumiTheme(choice: ThemeChoice = ThemeChoice.MatchPhone, content: @Composable () -> Unit) {
    val night = when (choice) {
        ThemeChoice.Day -> false
        ThemeChoice.Night -> true
        ThemeChoice.MatchPhone -> isSystemInDarkTheme()
    }
    val resolver = LocalContext.current.contentResolver
    val calm = remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    CompositionLocalProvider(
        LocalColors provides if (night) NightColors else DayColors,
        LocalCalm provides calm,
        content = content,
    )
}
