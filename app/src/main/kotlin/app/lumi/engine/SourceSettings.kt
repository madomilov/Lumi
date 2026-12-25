package app.lumi.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceDataStore
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.fieldSetup
import androidx.preference.onAnyChange
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.sourcePreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/** What the user chose for each source, by the source's id and the setting's key. */
typealias Choices = Map<Long, Map<String, JsonElement>>

/**
 * The settings of one source. Plugins put them on Android's own settings page. Lumi lets them build that
 * page, never shows it, and draws what's on it. Only for the main thread, like any page.
 *
 * [onChoice] hears what the user chose, for backups. Passwords and the like are left out.
 */
@SuppressLint("RestrictedApi")
class SourceSettings(private val context: Context, val source: ConfigurableSource, private val onChoice: (key: String, value: JsonElement?) -> Unit) {
    private val saved = source.sourcePreferences()
    private val before = saved.all.mapValues { (_, v) -> if (v is Set<*>) v.toSet() else v }
    private val fields = HashMap<Preference, Field>()
    private val page: PreferenceScreen
    private var ready = false

    /** Goes up when anything on the page changes. That can be later, such as when a login went through. */
    var version by mutableIntStateOf(0)
        private set

    val changed get() = saved.all != before

    init {
        val manager = PreferenceManager(context)
        manager.preferenceDataStore = Store()
        page = manager.createPreferenceScreen(context)
        source.setupPreferenceScreen(page)
        page.onAttached()
        ready = true
        watch()
    }

    /** What's on the page now, from top to bottom. The plugin format has no groups. */
    fun all(): List<Preference> = everything().filter { it.isVisible }

    private fun everything() = (0 until page.preferenceCount).map(page::getPreference)

    /** Again after every change, because that can be a new setting. */
    private fun watch() {
        (everything() + page).forEach { it.onAnyChange { version++; watch() } }
    }

    /** The text field for [setting], the way the plugin wants it. */
    fun field(setting: EditTextPreference): Field = fields.getOrPut(setting) { Field(context, setting) }

    /**
     * Does what Android's page does when the user changes something: asks the plugin, and saves it if that's fine.
     * Some plugins save it themselves and say no. False if really nothing changed.
     */
    fun <T : Any> change(setting: Preference, now: T?, new: T, save: (T) -> Unit): Boolean {
        val was = saved.all[setting.key]
        val yes = setting.callChangeListener(new)
        if (yes) save(new)
        version++
        val value = setting.key?.let { saved.all[it] }
        if (!yes && value == was && new != now) return false
        if (setting.key != null && !(setting is EditTextPreference && field(setting).secret)) onChoice(setting.key, value?.let(::toJson))
        return true
    }

    fun close() = page.onDetached()

    /** Everything as it was when the page opened. */
    fun putBack() {
        saved.edit().clear().also { e -> before.forEach { (k, v) -> e.putAny(k, v) } }.commit()
    }

    /** Keeps settings where the plugin looks for them. */
    private inner class Store : PreferenceDataStore() {
        // Android's page saves every default as soon as it opens. Then a plugin could never change one.
        private fun save(block: SharedPreferences.Editor.() -> Unit) {
            if (ready) saved.edit().apply(block).apply()
        }

        override fun getBoolean(key: String, defValue: Boolean) = saved.getBoolean(key, defValue)
        override fun getInt(key: String, defValue: Int) = saved.getInt(key, defValue)
        override fun getLong(key: String, defValue: Long) = saved.getLong(key, defValue)
        override fun getFloat(key: String, defValue: Float) = saved.getFloat(key, defValue)
        override fun getString(key: String, defValue: String?) = saved.getString(key, defValue)
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = saved.getStringSet(key, defValues)
        override fun putBoolean(key: String, value: Boolean) = save { putBoolean(key, value) }
        override fun putInt(key: String, value: Int) = save { putInt(key, value) }
        override fun putLong(key: String, value: Long) = save { putLong(key, value) }
        override fun putFloat(key: String, value: Float) = save { putFloat(key, value) }
        override fun putString(key: String, value: String?) = save { putString(key, value) }
        override fun putStringSet(key: String, values: Set<String>?) = save { putStringSet(key, values) }
    }

    /**
     * Plugins set up a text field and check what's typed on Android's own field, and switch off the OK button next to
     * it. So there is one, out of sight, that gets the same text as the one Lumi shows.
     */
    class Field internal constructor(context: Context, setting: EditTextPreference) {
        private val text = EditText(context)
        private val ok = Button(context).apply { id = android.R.id.button1 }

        init {
            FrameLayout(context).apply { addView(text); addView(ok) }
            text.setText(setting.text)
            runCatching { setting.fieldSetup()?.onBindEditText(text) }
        }

        val hint = text.hint?.toString().orEmpty()
        private val kind = text.inputType and InputType.TYPE_MASK_CLASS
        private val variation = text.inputType and InputType.TYPE_MASK_VARIATION
        val number = kind == InputType.TYPE_CLASS_NUMBER
        val address = kind == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_URI

        /** Hidden while typing, and never in a backup. */
        val secret = kind == InputType.TYPE_CLASS_TEXT && variation in PASSWORDS ||
            number && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD ||
            SECRET.containsMatchIn("${setting.key} ${setting.title}")

        /** Why the plugin doesn't want [new], or null if it does. */
        fun problemWith(new: String): String? = runCatching {
            text.error = null
            ok.isEnabled = true
            text.setText(new)
            text.error?.toString() ?: if (ok.isEnabled) null else "That doesn't look right."
        }.getOrNull()
    }

    companion object {
        private val PASSWORDS = setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        private val SECRET = Regex("passw|token|cookie|secret|api.?key", RegexOption.IGNORE_CASE)

        /** Puts the choices from a backup in place of the ones from [now]. */
        fun restore(context: Context, now: Choices, new: Choices) = (now.keys + new.keys).forEach { id ->
            val e = context.getSharedPreferences(preferenceKey(id), Context.MODE_PRIVATE).edit()
            now[id].orEmpty().keys.forEach(e::remove)
            new[id].orEmpty().forEach { (k, v) -> e.putAny(k, fromJson(v)) }
            e.commit()
        }

        private fun preferenceKey(id: Long) = "source_$id"

        private fun toJson(value: Any): JsonElement? = when (value) {
            is Boolean -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Set<*> -> JsonArray(value.map { JsonPrimitive(it.toString()) })
            else -> null
        }

        private fun fromJson(value: JsonElement): Any? = when (value) {
            is JsonArray -> value.mapTo(HashSet()) { it.jsonPrimitive.content }
            is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull
            else -> null
        }

        private fun SharedPreferences.Editor.putAny(key: String, value: Any?) {
            when (value) {
                is Boolean -> putBoolean(key, value)
                is String -> putString(key, value)
                is Int -> putInt(key, value)
                is Long -> putLong(key, value)
                is Float -> putFloat(key, value)
                is Set<*> -> putStringSet(key, value.mapTo(HashSet()) { it.toString() })
            }
        }
    }
}
