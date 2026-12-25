package app.lumi.data

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * AniList's public list of comics, for wide pictures and suggestions. It only gets titles, never what
 * was read. It allows 30 questions a minute, so they go out one after the other with a pause between them.
 */
class AniList(private val client: OkHttpClient, private val address: String = "https://graphql.anilist.co", private val pause: Long = 2500) {
    private val json = Json { ignoreUnknownKeys = true }
    private val turn = Mutex()
    private var last = -pause

    /** @throws IOException when there's no connection, it was asked too often, or the answer makes no sense */
    suspend fun <T> ask(query: String, values: Map<String, String>, answer: DeserializationStrategy<T>): T = turn.withLock {
        delay(last + pause - SystemClock.elapsedRealtime())
        last = SystemClock.elapsedRealtime()
        withContext(Dispatchers.IO) {
            val body = buildJsonObject {
                put("query", query)
                put("variables", buildJsonObject { values.forEach { (name, value) -> put(name, value) } })
            }.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder().url(address).post(body).header("Accept", "application/json").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("AniList answered ${response.code}")
                try {
                    json.decodeFromString(answer, response.body.string())
                } catch (e: SerializationException) {
                    throw IOException("AniList's answer can't be read", e)
                }
            }
        }
    }
}

@Serializable
class AniTitle(val english: String? = null, val romaji: String? = null)
