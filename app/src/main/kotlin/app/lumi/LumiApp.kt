package app.lumi

import app.lumi.data.OwnPictures
import app.lumi.data.ReadingNotes
import android.app.Application
import android.content.Context
import androidx.room.Room
import app.lumi.backup.BackupWorker
import app.lumi.backup.Backups
import app.lumi.data.AniList
import app.lumi.data.Banners
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.PageStore
import app.lumi.data.QuickSettings
import app.lumi.data.settingsStore
import app.lumi.downloads.Connection
import app.lumi.downloads.Downloads
import app.lumi.downloads.connection
import app.lumi.engine.PluginHost
import app.lumi.engine.SourceImage
import app.lumi.engine.SourceLists
import app.lumi.engine.SourceManager
import app.lumi.engine.Turns
import app.lumi.engine.picture
import app.lumi.library.Ideas
import app.lumi.novels.Books
import app.lumi.novels.NovelSources
import app.lumi.novels.isNovels
import app.lumi.updates.Alerts
import app.lumi.updates.CheckWorker
import app.lumi.updates.LumiUpdates
import app.lumi.updates.UpdateChecker
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.util.DebugLogger
import eu.kanade.tachiyomi.network.NetworkHelper
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
@OptIn(FlowPreview::class)
class AppParts(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val network = NetworkHelper(app)

    init {
        PluginHost.start(app, network, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
    }

    val settings = settingsStore(app)
    val reader = QuickSettings(settings, scope, { it.reader }) { copy(reader = it) }
    val text = QuickSettings(settings, scope, { it.text }) { copy(text = it) }
    val database = Room.databaseBuilder(app, LumiDatabase::class.java, "lumi.db").build()
    val novels = NovelSources(app, network)
    val books = Books(app)
    val sources = SourceManager(app, settings, scope, novels, books)
    val lists = SourceLists(app, network.client, settings, sources, scope)

    /** Sources whose website the user just visited, so that whatever failed can try again. */
    val visited = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val turns = Turns()
    val updates = LumiUpdates(app, network.client)
    val pages = PageStore(app, database, sources::get, turns) { source, url -> network.picture(sources.get(source), url) }
    val library = LibraryRepository(database, sources::get, { old, new -> pages.moveDownload(old, new, inUse = downloads.isOpen(old.id)) }, turns)
    val pictures = OwnPictures(app)
    val notes = ReadingNotes(database.notes(), scope)
    val checker = UpdateChecker(database, library, sources::get, settings)
    val alerts = Alerts(app)
    val downloads = Downloads(app, database, pages, sources, settings, scope)
    private val aniList = AniList(network.client)
    val ideas = Ideas(
        database, settings, aniList, turns, File(app.filesDir, "ideas.json"),
        sources = sources.entries.filterNotNull().map { all -> all.filter { it.on && !it.source.isNovels }.map { it.source } },
        online = connection(app).map { it != Connection.None },
    )
    val backups = Backups(app, database, settings, sources, downloads, pictures) { notes.replaced(); library.replaced(); alerts.clear() }

    init {
        Banners(database, aniList).start(scope)
        ideas.start(scope)
        downloads.start()
        CheckWorker.start(this)
        BackupWorker.start(this)
        scope.launch { pages.trimCache() }
        scope.launch { pictures.clean(library::ownPictures) }
        scope.launch {
            // Books that left the library, once nobody can undo that any more.
            books.clean { database.series().booksInLibrary().toSet() }
            database.series().watchBooksInLibrary().distinctUntilChanged().drop(1).debounce(UNDO).collect { books.clean { database.series().booksInLibrary().toSet() } }
        }
    }
}

/** A bit longer than the message with "Undo" is there. */
private const val UNDO = 8_000L

val Context.lumi: AppParts get() = (applicationContext as LumiApp).parts
