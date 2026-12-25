package eu.kanade.tachiyomi.network

import android.content.Context
import app.cash.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs JavaScript for sources that need it. From Mihon, without its dependency injection.
 */
@Suppress("UNUSED", "UNUSED_PARAMETER", "UNCHECKED_CAST")
class JavaScriptEngine(context: Context) {

    /**
     * @since extensions-lib 1.4
     * @return the result of [script] as a primitive type, such as String or Int.
     */
    suspend fun <T> evaluate(script: String): T = withContext(Dispatchers.Default) {
        QuickJs.create().use { it.evaluate(script) as T }
    }
}
