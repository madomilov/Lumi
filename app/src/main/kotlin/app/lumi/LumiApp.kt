package app.lumi

import kotlinx.coroutines.launch
import app.lumi.updates.CheckWorker
import app.lumi.updates.LumiUpdates
import app.lumi.updates.Alerts
import app.lumi.downloads.Downloads
import app.lumi.backup.Backups
import app.lumi.backup.BackupWorker
import kotlinx.coroutines.flow.MutableSharedFlow
import app.lumi.engine.SourceLists
import android.app.Application
import android.content.Context
import androidx.room.Room
import app.lumi.data.AniList
import app.lumi.data.Banners
import app.lumi.downloads.Connection
import app.lumi.downloads.connection
import app.lumi.library.Ideas
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import java.io.File
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.PageStore
import app.lumi.data.ReaderPrefs
import app.lumi.data.settingsStore
import app.lumi.engine.PluginHost
import app.lumi.engine.SourceImage
import app.lumi.engine.SourceManager
import app.lumi.engine.Turns
import app.lumi.updates.UpdateChecker
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.util.DebugLogger
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class LumiApp : Application(), SingletonImageLoader.Factory {
    lateinit var parts: AppParts
        private set

    override fun onCreate() {
        super.onCreate()
        parts = AppParts(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(SourceImage.Key())
            add(SourceImage.Factory(parts.network, parts.sources::get, parts.turns))
            add(OkHttpNetworkFetcherFactory(callFactory = { parts.network.client }))
        }
        .crossfade(false)
        .logger(if (BuildConfig.DEBUG) DebugLogger() else null)
        .build()
}

/** Everything that lives as long as the app. */
class AppParts(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val network = NetworkHelper(app)

    init {
        PluginHost.start(app, network, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
    }

    val settings = settingsStore(app)
    val reader = ReaderPrefs(settings, scope)
    val database = Room.databaseBuilder(app, LumiDatabase::class.java, "lumi.db").build()
    val sources = SourceManager(app, settings, scope)
    val lists = SourceLists(app, network.client, settings, sources, scope)

    /** Sources whose website the user just visited, so that whatever failed can try again. */
    val visited = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val turns = Turns()
    val updates = LumiUpdates(app, network.client)
    val pages = PageStore(app, database, sources::get, turns)
    val library = LibraryRepository(database, sources::get, pages::moveDownload, turns)
    val checker = UpdateChecker(database, library, sources, settings)
    val alerts = Alerts(app)
    val downloads = Downloads(app, database, pages, sources, settings, scope)
    private val aniList = AniList(network.client)
    val ideas = Ideas(
        database, settings, aniList, turns, File(app.filesDir, "ideas.json"),
        sources = sources.entries.filterNotNull().map { all -> all.filter { it.on }.map { it.source } },
        online = connection(app).map { it != Connection.None },
    )
    val backups = Backups(app, database, settings, sources, downloads)

    init {
        Banners(database, aniList).start(scope)
        ideas.start(scope)
        downloads.start()
        CheckWorker.start(this)
        BackupWorker.start(this)
        scope.launch { pages.trimCache() }
    }
}

val Context.lumi: AppParts get() = (applicationContext as LumiApp).parts
