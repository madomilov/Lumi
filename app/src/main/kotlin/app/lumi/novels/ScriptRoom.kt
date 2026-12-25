package app.lumi.novels

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.SandboxDeadException
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The part of Android that runs scripts is missing or too old. */
class NoScripts : IOException("Novel sources need a newer \"Android System WebView\". Update it in the Play Store.")

/**
 * Android's own sandbox for scripts: a separate locked process with no internet, no files and no view of Lumi.
 * A phone can have one per app, so everything here shares it.
 */
class ScriptRoom(private val context: Context) {
    private val lock = Mutex()
    private var sandbox: JavaScriptSandbox? = null
    private val runtime by lazy { asset("core") }
    private val more by lazy { asset("more") }

    /** A fresh, empty place to run one source in, with what sources need in it. Close it when done. */
    suspend fun enter(needsMore: Boolean): JavaScriptIsolate = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                make(needsMore)
            } catch (e: Exception) {
                // Android stops the process when the phone needs the memory. The next one starts anew.
                if (e !is SandboxDeadException && e !is IllegalStateException) throw e
                sandbox?.close()
                sandbox = null
                make(needsMore)
            }
        }
    }

    private suspend fun make(needsMore: Boolean): JavaScriptIsolate {
        val box = sandbox ?: connect().also { sandbox = it }
        val limits = IsolateStartupParameters().apply {
            if (box.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) maxHeapSizeBytes = MEMORY
        }
        val isolate = box.createIsolate(limits)
        try {
            isolate.run(runtime)
            if (needsMore) isolate.run(more)
        } catch (e: Throwable) {
            isolate.close()
            throw e
        }
        return isolate
    }

    private suspend fun connect(): JavaScriptSandbox {
        if (!JavaScriptSandbox.isSupported()) throw NoScripts()
        val box = JavaScriptSandbox.createConnectedInstanceAsync(context).await()
        if (NEEDED.any { !box.isFeatureSupported(it) }) {
            box.close()
            throw NoScripts()
        }
        return box
    }

    /** Lets go of the process while no novel is in use. */
    suspend fun leave() = lock.withLock {
        sandbox?.close()
        sandbox = null
    }

    private fun asset(name: String) = context.assets.open("novels/$name.js").use { it.readBytes().decodeToString() }

    private companion object {
        const val MEMORY = 192L * 1024 * 1024
        val NEEDED = listOf(
            JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN, JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT, JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION,
        )
    }
}

internal suspend fun JavaScriptIsolate.run(script: String): String = evaluateJavaScriptAsync(script).await()

/** Cancelling only stops the waiting. What was asked still happens. */
private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { go ->
    addListener({
        try {
            go.resume(get())
        } catch (e: ExecutionException) {
            go.resumeWithException(e.cause ?: e)
        } catch (e: Throwable) {
            go.resumeWithException(e)
        }
    }, Runnable::run)
}
