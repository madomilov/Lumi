package app.lumi

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.ui.LumiRoot
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by lumi.settings.data.collectAsStateWithLifecycle(null)
            // Settings load in a few milliseconds. Waiting for them avoids a white flash at night.
            val theme = settings?.theme ?: return@setContent
            LumiTheme(theme) {
                val night = Lumi.colors.night
                LaunchedEffect(night) {
                    val clear = android.graphics.Color.TRANSPARENT
                    val bars = if (night) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                    enableEdgeToEdge(bars, bars)
                }
                Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) { LumiRoot() }
            }
        }
    }
}
