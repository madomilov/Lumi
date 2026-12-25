package app.lumi

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiTheme
import app.lumi.ui.theme.ThemeChoice
import java.io.File

/** Same size as the pictures in design/screenshots. Put it on a test class with @Config(qualifiers = SCREEN). */
const val SCREEN = "w412dp-h915dp-420dpi"

/**
 * Draws a screen without a phone and saves it to build/screenshots/<name>.png, by day or night.
 * Call it once per test, because a test can only set its content once.
 */
fun AndroidComposeTestRule<*, out ComponentActivity>.screenshot(name: String, night: Boolean = false, content: @Composable () -> Unit) {
    setContent {
        LumiTheme(if (night) ThemeChoice.Night else ThemeChoice.Day) {
            Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) { content() }
        }
    }
    save(name)
}

/** Saves what's on screen now, for example after a tap. */
fun AndroidComposeTestRule<*, out ComponentActivity>.save(name: String) {
    waitForIdle()
    val view = activity.window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    runOnUiThread { view.draw(Canvas(bitmap)) }
    val file = File(System.getProperty("lumi.screenshots")!!, "$name.png")
    file.parentFile!!.mkdirs()
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
