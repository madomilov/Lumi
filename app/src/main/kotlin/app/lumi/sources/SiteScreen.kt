package app.lumi.sources

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.lumi.engine.SourceListReader
import app.lumi.lumi
import kotlinx.serialization.json.Json
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import eu.kanade.tachiyomi.source.Source
import app.lumi.novels.NovelSource
import app.lumi.ui.LocalShell
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import eu.kanade.tachiyomi.source.online.HttpSource

/** The address of its website, or null for one that isn't a website. */
val Source.siteAddress: String?
    get() = when (this) {
        is HttpSource -> baseUrl
        is NovelSource -> site
        else -> null
    }

/**
 * The website of a source, for sites that want to see a person before they let an app in. Cookies are
 * shared with the source, so once the user has passed the check here, the source gets through too.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteScreen(sourceId: Long) {
    val c = Lumi.colors
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val source by produceState<Source?>(null) { value = parts.sources.get(sourceId) }
    var web by remember { mutableStateOf<WebView?>(null) }
    fun done() {
        CookieManager.getInstance().flush()
        shell.back()
        parts.visited.tryEmit(sourceId)
    }
    fun leave() {
        val novels = (source as? NovelSource)?.takeIf { it.about.webStorage }
        val page = web
        // Some sites remember who's signed in here instead of in cookies. Only what the source's own site saved is for the source.
        if (novels == null || page == null || page.url?.let(SourceListReader::hostOf) != SourceListReader.hostOf(novels.site)) return done()
        page.evaluateJavascript("JSON.stringify({ local: { ...localStorage }, session: { ...sessionStorage } })") { answer ->
            parts.scope.launch {
                runCatching { parts.novels.visited(novels, Json.decodeFromString<String>(answer)) }
                withContext(Dispatchers.Main) { done() }
            }
        }
    }
    BackHandler { if (web?.canGoBack() == true) web?.goBack() else leave() }

    Column(Modifier.fillMaxSize().background(c.paper).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(Icons.Back, "Back", ::leave)
            Column(Modifier.weight(1f)) {
                Txt(source?.let { SourceListReader.hostOf(it.siteAddress.orEmpty()) } ?: "", style = LumiType.row, maxLines = 1)
                Txt("Tap Done when you're through", style = LumiType.small, color = c.ink2)
            }
            SlantButton("Done", ::leave, compact = true)
        }
        Box(Modifier.fillMaxWidth().height(LumiShape.border).background(c.ink))
        val s = source ?: return@Column
        AndroidView(
            { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    // A passed check only counts for the browser name it was passed with, and some sources use their own.
                    settings.userAgentString = runCatching { (s as? HttpSource)?.headers?.get("User-Agent") }.getOrNull() ?: parts.network.defaultUserAgentProvider()
                    webViewClient = object : WebViewClient() {
                        // Sites can't open other apps from here.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme !in setOf("https", "http")
                    }
                    web = this
                    loadUrl(s.siteAddress ?: return@apply)
                }
            },
            Modifier.fillMaxSize(),
            onRelease = { web = null; it.destroy() },
        )
    }
}
