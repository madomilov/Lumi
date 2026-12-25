package app.lumi.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import app.lumi.engine.Choices
import app.lumi.ui.theme.ThemeChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

@Serializable
data class LumiSettings(
    val theme: ThemeChoice = ThemeChoice.MatchPhone,
    val reader: ReaderSettings = ReaderSettings(),
    /** The main switch. Each series has its own as well. */
    val alerts: Boolean = true,
    val checkEveryHours: Int = 6,
    val lastCheckAt: Long = 0,
    /** Lumi asks once whether it may show alerts. After that it's up to Settings. */
    val askedAboutAlerts: Boolean = false,
    val downloadsPaused: Boolean = false,
    val wifiOnly: Boolean = true,
    val keepAhead: Int = 5,
    val dailyBackup: Boolean = true,
    /** The folder the user picked, as a content address. Null until they pick one. */
    val backupFolder: String? = null,
    val lastBackupAt: Long = 0,
    /** Set when a backup failed, so Settings can say so. */
    val backupProblem: String? = null,
    /** Sources that are switched off, by id. */
    val sourcesOff: Set<Long> = emptySet(),
    /** Links the user added that list sources to pick from. */
    val sourceLists: List<String> = emptyList(),
    /** What the user chose in a source's own settings. The plugin reads its own copy, and this one is for backups. */
    val sourceSettings: Choices = emptyMap(),
    /** The newest version of Lumi that the user was told about. */
    val newVersionSeen: String? = null,
    /** Suggests series once everything is read. */
    val suggest: Boolean = true,
    /** What the user doesn't want suggested again, by AniList's ids. */
    val notForMe: Set<Long> = emptySet(),
)

@Serializable
data class ReaderSettings(
    val background: ReaderBackground = ReaderBackground.White,
    /** From .3 to 1. 1 means the phone's own brightness. */
    val brightness: Float = 1f,
    /** From 0 to 1. */
    val warmth: Float = 0f,
    /** Part of the screen's width, from .6 to 1. */
    val stripWidth: Float = 1f,
    /** In dp per second. */
    val autoScrollSpeed: Float = 90f,
    val flowIntoNext: Boolean = true,
    val tapToMove: Boolean = false,
    val keepScreenOn: Boolean = true,
)

@Serializable
enum class ReaderBackground { White, Grey, Black }

object LumiSettingsSerializer : Serializer<LumiSettings> {
    private val json = Json { ignoreUnknownKeys = true }
    override val defaultValue = LumiSettings()

    override suspend fun readFrom(input: InputStream): LumiSettings = try {
        json.decodeFromString(input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Settings can't be read", e)
    }

    override suspend fun writeTo(t: LumiSettings, output: OutputStream) =
        output.write(json.encodeToString(LumiSettings.serializer(), t).encodeToByteArray())
}

/**
 * Reader settings that change at once while a slider moves, and are saved a moment later.
 * Null while they load.
 */
class ReaderPrefs(private val store: DataStore<LumiSettings>, private val scope: CoroutineScope) {
    private val _now = MutableStateFlow<ReaderSettings?>(null)
    val now: StateFlow<ReaderSettings?> = _now.asStateFlow()
    private var saving: Job? = null

    init {
        // Also picks up what a restored backup brings.
        scope.launch { store.data.map { it.reader }.distinctUntilChanged().collect { if (saving?.isActive != true) _now.value = it } }
    }

    fun change(block: (ReaderSettings) -> ReaderSettings) {
        val next = block(_now.value ?: return)
        _now.value = next
        saving?.cancel()
        saving = scope.launch {
            delay(250)
            withContext(NonCancellable) { store.updateData { it.copy(reader = next) } }
        }
    }
}

fun settingsStore(context: Context): DataStore<LumiSettings> = DataStoreFactory.create(
    LumiSettingsSerializer,
    corruptionHandler = ReplaceFileCorruptionHandler { LumiSettings() },
) { context.dataStoreFile("settings.json") }
