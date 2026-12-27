package app.lumi.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.core.view.WindowInsetsCompat
import androidx.navigation.NavBackStackEntry
import app.lumi.ui.components.clockInsets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import app.lumi.updates.Alerts
import app.lumi.lumi
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import app.lumi.settings.SettingsScreen
import app.lumi.downloads.DownloadsScreen
import app.lumi.sources.SiteScreen
import app.lumi.sources.PickScreen
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.BoxScope
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import app.lumi.ui.components.buttonRoom
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.lumi.library.DroppedScreen
import app.lumi.library.Leaving
import app.lumi.library.LibraryScreen
import app.lumi.library.FinishedScreen
import app.lumi.library.LaterScreen
import app.lumi.library.MarinatingScreen
import app.lumi.reader.ReaderScreen
import app.lumi.search.SearchScreen
import app.lumi.series.SeriesScreen
import app.lumi.settings.TellAboutNewVersion
import app.lumi.sources.SourceSettingsScreen
import app.lumi.sources.SourcesScreen
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LumiIcon
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

/** Every place in the app. */
sealed interface Screen {
    @Serializable data object Library : Screen
    @Serializable data object Search : Screen
    @Serializable data object Downloads : Screen
    @Serializable data object Sources : Screen
    @Serializable data object Settings : Screen
    @Serializable data class Series(val id: Long) : Screen
    /** The sources on a list, to pick from. */
    @Serializable data class Pick(val link: String) : Screen
    /** The website of a source. */
    @Serializable data class Site(val sourceId: Long) : Screen
    /** The settings that a source brings itself. */
    @Serializable data class SourceSettings(val sourceId: Long) : Screen
    @Serializable data class Reader(val chapterId: Long) : Screen
    /** The comics or [novels] whose chapters are piling up. */
    @Serializable data class Marinating(val novels: Boolean) : Screen
    /** The comics or [novels] that the user saved for one day. */
    @Serializable data class Later(val novels: Boolean) : Screen
    /** The comics that are read to the end. */
    @Serializable data object Finished : Screen
    /** The comics or [novels] that the user stopped reading. */
    @Serializable data class Dropped(val novels: Boolean) : Screen
}

/** What any screen can ask of the app around it. Get it with [LocalShell]. */
@Stable
class Shell(private val nav: NavHostController?) {
    internal var sheet by mutableStateOf<Sheet?>(null)
    internal var toast by mutableStateOf<Toast?>(null)

    /**
     * [clear] keeps what's behind it visible, and [low] leaves more of it. With [through], what's behind it can be touched as
     * well. A sheet that isn't [scrolling] by itself brings its own list.
     */
    internal class Sheet(val clear: Boolean, val low: Boolean, val scrolling: Boolean, val through: Boolean, val content: @Composable ColumnScope.() -> Unit)

    internal class Toast(val text: String, val action: String?, val onAction: () -> Unit)

    /** A novel that the shelf should open for changing how it looks. */
    var dress by mutableStateOf<Long?>(null)

    /** The series that's moving from the library page to Marinating or Dropped right now. */
    var leaving by mutableStateOf<Leaving?>(null)

    /** The screen that has art behind the status bar now, if any. The clock and battery are white then. */
    var artOnTop by mutableStateOf<Any?>(null)

    fun open(screen: Screen) {
        hideSheet()
        nav?.navigate(screen) { launchSingleTop = true }
    }

    /** Goes to one of the tabs and keeps each tab's place. */
    fun openTab(screen: Screen) {
        hideSheet()
        nav?.navigate(screen) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    /** Closes everything on top of the library. [openTab] would bring this very screen back, because tabs remember what was open in them. */
    fun backToLibrary() {
        hideSheet()
        nav?.run { popBackStack(graph.findStartDestination().id, inclusive = false) }
    }

    /** Opens a screen in place of the one on top. */
    fun swap(screen: Screen) {
        hideSheet()
        nav?.navigate(screen) {
            nav.currentDestination?.id?.let { popUpTo(it) { inclusive = true } }
            launchSingleTop = true
        }
    }

    /** Whether the screen below this one is the page of [seriesId]. */
    fun comesFrom(seriesId: Long): Boolean {
        val below = nav?.previousBackStackEntry ?: return false
        return below.destination.hasRoute(Screen.Series::class) && below.toRoute<Screen.Series>().id == seriesId
    }

    fun back() {
        nav?.popBackStack()
    }

    /** Slides up a sheet. Content scrolls by itself and brings its own side padding of 18. */
    fun showSheet(clear: Boolean = false, low: Boolean = false, scrolling: Boolean = true, through: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
        sheet = Sheet(clear, low, scrolling, through, content)
    }

    val sheetOpen: Boolean get() = sheet != null

    fun hideSheet() {
        sheet = null
    }

    /** A short message at the bottom, with room for one action such as "Undo". */
    fun say(text: String, action: String? = null, onAction: () -> Unit = {}) {
        toast = Toast(text, action, onAction)
    }
}

val LocalShell = staticCompositionLocalOf { Shell(null) }

@OptIn(ExperimentalSharedTransitionApi::class)
private val LocalShared = compositionLocalOf<Pair<SharedTransitionScope, AnimatedVisibilityScope>?> { null }

/** Put this on a cover, and it grows into the same series' cover on the next screen. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedCover(seriesId: Long): Modifier {
    val (shared, visibility) = LocalShared.current ?: return this
    if (Lumi.calm) return this
    return with(shared) {
        this@sharedCover.sharedElement(
            rememberSharedContentState("cover-$seriesId"),
            visibility,
            // Going back is quicker than going in, and then the cover gets smaller.
            boundsTransform = { from, to -> tween(if (to.height < from.height) LumiMotion.COVER_BACK else LumiMotion.COVER, easing = LumiMotion.ease) },
        )
    }
}

/** Tells the app whether the art of this screen is behind the status bar. Draws a strip of paper there when it isn't. */
@Composable
fun BoxScope.StatusStrip(art: () -> Boolean) {
    val shell = LocalShell.current
    val me = remember { Any() }
    val on by remember { derivedStateOf(art) }
    DisposableEffect(on) {
        if (on) shell.artOnTop = me
        onDispose { if (shell.artOnTop === me) shell.artOnTop = null }
    }
    val paper = Lumi.colors.paper
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsTopHeight(clockInsets)
            .background(if (on) Brush.verticalGradient(listOf(Color(0x7315131C), Color.Transparent)) else SolidColor(paper)),
    )
}

/** A page without art at the top: what scrolls goes under a strip of paper instead of under the clock. */
@Composable
private fun Page(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    content()
    StatusStrip { false }
}

/** One of the four tabs. The bar lies on top of all pages, so that none of them changes its size when it comes and goes. */
@Composable
private fun AboveTabs(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().buttonRoom().padding(bottom = TAB_BAR)) { content() }

private val TAB_BAR = 68.dp

private fun NavBackStackEntry.isTab() = tabs.any { destination.hasRoute(it.screen::class) }

private class Tab(val screen: Screen, val name: String, val icon: LumiIcon)

private val tabs = listOf(
    Tab(Screen.Library, "Library", Icons.Library),
    Tab(Screen.Search, "Search", Icons.Search),
    Tab(Screen.Downloads, "Downloads", Icons.Download),
    Tab(Screen.Sources, "Sources", Icons.Source),
)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LumiRoot(goTo: MutableStateFlow<Screen?> = MutableStateFlow(null), nav: NavHostController = rememberNavController()) {
    val shell = remember(nav) { Shell(nav) }
    val place by goTo.collectAsStateWithLifecycle()
    LaunchedEffect(place) {
        val to = place ?: return@LaunchedEffect
        goTo.value = null
        if (to == Screen.Library) return@LaunchedEffect shell.backToLibrary()
        // From one open chapter to another there's nothing to go back to in between.
        if (nav.currentDestination?.hasRoute(Screen.Reader::class) == true) shell.swap(to) else shell.open(to)
    }
    AskAboutAlerts()
    TellAboutNewVersion(shell)
    val entry by nav.currentBackStackEntryAsState()
    val tab = tabs.find { t -> entry?.destination?.hasRoute(t.screen::class) == true }

    val night = Lumi.colors.night
    val art = shell.artOnTop != null
    val window = LocalActivity.current?.window
    val view = LocalView.current
    LaunchedEffect(night, art) {
        if (window != null) WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !night && !art
    }

    // The clock and Android's buttons come back the moment a chapter is left, and not once it's out of sight.
    val reading = entry?.destination?.hasRoute(Screen.Reader::class) == true
    LaunchedEffect(reading) {
        if (!reading && window != null) WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
    }

    CompositionLocalProvider(LocalShell provides shell) {
        Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) {
            Box(Modifier.fillMaxSize()) {
                val calm = Lumi.calm
                SharedTransitionLayout(Modifier.fillMaxSize()) {
                    val shared = this
                    @Composable
                    fun AnimatedVisibilityScope.Place(content: @Composable () -> Unit) =
                        CompositionLocalProvider(LocalShared provides (shared to this)) {
                            // Its own paper, because the page below stays until this one is all there.
                            Box(Modifier.fillMaxSize().background(Lumi.colors.paper)) { content() }
                        }
                    NavHost(
                        nav,
                        Screen.Library,
                        // A page appears on top of the one below, and goes away from on top of it. Tabs change at once.
                        enterTransition = { if (calm || initialState.isTab() && targetState.isTab()) EnterTransition.None else fadeIn(tween(LumiMotion.OPEN)) },
                        exitTransition = { if (calm || initialState.isTab() && targetState.isTab()) ExitTransition.None else ExitTransition.KeepUntilTransitionsFinished },
                        popEnterTransition = { EnterTransition.None },
                        popExitTransition = { if (calm || initialState.isTab() && targetState.isTab()) ExitTransition.None else fadeOut(tween(LumiMotion.CLOSE)) },
                    ) {
                        composable<Screen.Library> { Place { AboveTabs { LibraryScreen() } } }
                        composable<Screen.Search> { Place { AboveTabs { Page { SearchScreen() } } } }
                        composable<Screen.Sources> { Place { AboveTabs { Page { SourcesScreen() } } } }
                        composable<Screen.Downloads> { Place { AboveTabs { Page { DownloadsScreen() } } } }
                        composable<Screen.Settings> { Place { Page { SettingsScreen() } } }
                        composable<Screen.Marinating> { Place { Page { MarinatingScreen(it.toRoute<Screen.Marinating>().novels) } } }
                        composable<Screen.Later> { Place { Page { LaterScreen(it.toRoute<Screen.Later>().novels) } } }
                        composable<Screen.Finished> { Place { Page { FinishedScreen() } } }
                        composable<Screen.Dropped> { Place { Page { DroppedScreen(it.toRoute<Screen.Dropped>().novels) } } }
                        composable<Screen.Pick> { Place { Page { PickScreen(it.toRoute<Screen.Pick>().link) } } }
                        composable<Screen.SourceSettings> { Place { Page { SourceSettingsScreen(it.toRoute<Screen.SourceSettings>().sourceId) } } }
                        composable<Screen.Site> { Place { SiteScreen(it.toRoute<Screen.Site>().sourceId) } }
                        composable<Screen.Series> { Place { SeriesScreen(it.toRoute<Screen.Series>().id) } }
                        composable<Screen.Reader> { Place { ReaderScreen(it.toRoute<Screen.Reader>().chapterId) } }
                    }
                }
                var last by remember { mutableStateOf<Screen>(Screen.Library) }
                if (tab != null) last = tab.screen
                AnimatedVisibility(tab != null, Modifier.align(Alignment.BottomCenter), enter = EnterTransition.None, exit = fadeOut(tween(if (calm) 0 else LumiMotion.OPEN))) {
                    TabBar(last, shell::openTab)
                }
            }
            ToastHost(shell, Modifier.align(Alignment.BottomCenter).padding(bottom = if (tab != null) TAB_BAR else 0.dp))
            SheetHost(shell)
        }
    }
}

/** Asks Android for permission to show alerts, once, after the first series is in the library. */
@Composable
private fun AskAboutAlerts() {
    val parts = LocalContext.current.lumi
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        parts.library.library().first { it.isNotEmpty() }
        val s = parts.settings.data.first()
        if (s.askedAboutAlerts || !s.alerts || !Alerts.mustAsk(parts.app)) return@LaunchedEffect
        delay(1_500)
        parts.settings.updateData { it.copy(askedAboutAlerts = true) }
        ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
private fun TabBar(current: Screen, onOpen: (Screen) -> Unit) {
    val c = Lumi.colors
    Column(Modifier.fillMaxWidth().background(c.paper).buttonRoom()) {
        Box(Modifier.fillMaxWidth().height(LumiShape.border).background(c.ink))
        Row(Modifier.fillMaxWidth().height(65.5.dp).selectableGroup()) {
            tabs.forEach { t ->
                val on = t.screen == current
                val grow by animateFloatAsState(if (on) 1f else 0f, tween(if (Lumi.calm) 0 else LumiMotion.CONTROL, easing = LumiMotion.ease), label = "tab")
                Column(
                    Modifier.weight(1f).fillMaxSize()
                        .selectable(on, role = Role.Tab, interactionSource = null, indication = null) { onOpen(t.screen) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                ) {
                    Box(
                        Modifier.size(58.dp, 30.dp).drawBehind {
                            if (grow == 0f) return@drawBehind
                            val lean = size.height / 2 * .249f
                            val half = size.width / 2 * grow
                            val mid = size.width / 2
                            drawPath(
                                Path().apply {
                                    moveTo(mid - half + lean, 0f); lineTo(mid + half + lean, 0f)
                                    lineTo(mid + half - lean, size.height); lineTo(mid - half - lean, size.height); close()
                                },
                                c.blue,
                            )
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(t.icon, color = if (on) c.onBlue else c.ink2) }
                    Txt(t.name, style = if (on) anek(13f, 750, lineHeight = 1.2f) else LumiType.tab, color = if (on) c.ink else c.ink2, maxLines = 1)
                }
            }
        }
    }
}

private val SlantTop = GenericShape { size, _ ->
    moveTo(0f, size.width * 24f / 412f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(0f, size.height)
    close()
}

@Composable
private fun SheetHost(shell: Shell) {
    val c = Lumi.colors
    val content = shell.sheet
    // Keeps the last sheet around while it slides away.
    var shown by remember { mutableStateOf(content) }
    if (content != null) shown = content
    BackHandler(content != null) { shell.hideSheet() }
    // The keyboard goes with the sheet it was for.
    val focus = LocalFocusManager.current
    LaunchedEffect(content == null) { if (content == null && shown != null) focus.clearFocus() }
    val time = if (Lumi.calm) 0 else LumiMotion.SHEET

    AnimatedVisibility(content != null && !content.through, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(if (shown?.clear == true) Color.Transparent else Color(0x8C0A0812)).tap(label = "Close", role = null) { shell.hideSheet() })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            content != null,
            enter = slideInVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { it },
            exit = slideOutVertically(tween<IntOffset>(time, easing = LumiMotion.ease)) { it },
        ) {
            Box(Modifier.imePadding()) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * (if (shown?.low == true) .58f else .86f))
                        .clip(SlantTop).background(c.sheet).tap(role = null) {}.semantics { paneTitle = "Options" }
                        .then(if (shown?.scrolling != false) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(top = 40.dp, bottom = 18.dp).buttonRoom(),
                    content = { shown?.content?.invoke(this) },
                )
                Canvas(Modifier.fillMaxWidth().height(1.dp)) {
                    val w = LumiShape.border.toPx()
                    drawLine(c.ink, Offset(0f, size.width * 24f / 412f + w / 2), Offset(size.width, w / 2), w)
                }
            }
        }
    }
}

@Composable
private fun ToastHost(shell: Shell, modifier: Modifier) {
    val c = Lumi.colors
    val toast = shell.toast
    var shown by remember { mutableStateOf(toast) }
    if (toast != null) shown = toast
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(if (toast.action != null) 6000 else 3500)
            shell.toast = null
        }
    }
    AnimatedVisibility(toast != null, modifier.buttonRoom(), enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Row(
            Modifier.padding(14.dp).fillMaxWidth().background(c.ink).heightIn(min = 52.dp)
                .padding(start = 17.dp, end = 8.dp, top = 7.dp, bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val s = shown ?: return@Row
            Txt(s.text, Modifier.weight(1f), anek(15.5f, 550), c.onInk)
            if (s.action != null) {
                Box(
                    Modifier.heightIn(min = 44.dp).tap { shell.toast = null; s.onAction() }.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Txt(s.action, style = anek(15.5f, 750), color = if (c.night) Color(0xFF17607F) else c.blue) }
            }
        }
    }
}
