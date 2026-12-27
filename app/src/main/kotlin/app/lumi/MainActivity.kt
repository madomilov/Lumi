package app.lumi

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import app.lumi.ui.Screen
import android.content.Intent
import android.content.Context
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
        if (savedInstanceState == null) goTo.value = placeIn(intent)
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
                    // On phones with three buttons at the bottom, Android puts a plain strip behind them. Gestures don't get one.
                    window.isNavigationBarContrastEnforced = true
                }
                Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) { LumiRoot(goTo) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lumi.scope.launch { lumi.downloads.hurry() }
    }

    /** An alert was tapped while Lumi was open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        goTo.value = placeIn(intent)
    }

    /** Where an alert wants to go. The screen takes it from here once it's ready. */
    private val goTo = MutableStateFlow<Screen?>(null)

    private fun placeIn(intent: Intent): Screen? = when {
        intent.hasExtra(CHAPTER) -> Screen.Reader(intent.getLongExtra(CHAPTER, 0))
        intent.hasExtra(SERIES) -> Screen.Series(intent.getLongExtra(SERIES, 0))
        intent.hasExtra(LIBRARY) -> Screen.Library
        else -> null
    }

    companion object {
        private const val CHAPTER = "chapter"
        private const val SERIES = "series"
        private const val LIBRARY = "library"

        /** For alerts. */
        fun opening(context: Context, screen: Screen): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply {
                if (screen is Screen.Reader) putExtra(CHAPTER, screen.chapterId)
                if (screen is Screen.Series) putExtra(SERIES, screen.id)
                if (screen == Screen.Library) putExtra(LIBRARY, true)
            }
    }
}
