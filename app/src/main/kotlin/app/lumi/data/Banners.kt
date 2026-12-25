package app.lumi.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.Normalizer

/**
 * Wide art for library series, from AniList's public search. Only the title is sent, and only for
 * series in the library. A wrong picture is worse than none, so the title has to match exactly.
 */
class Banners(private val db: LumiDatabase, private val client: OkHttpClient, private val address: String = "https://graphql.anilist.co") {
    private val json = Json { ignoreUnknownKeys = true }

    fun start(scope: CoroutineScope) = scope.launch {
        while (true) {
            val next = db.series().withoutBanner(System.currentTimeMillis() - ASK_AGAIN).first { it.isNotEmpty() }.first()
            try {
                db.series().setBanner(next.id, find(next.title), System.currentTimeMillis())
                delay(PAUSE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No connection, or asked too often. Nothing waits for this, so try much later.
                delay(5 * 60_000L)
            }
        }
    }

    suspend fun find(title: String): String? = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("query", QUERY)
            put("variables", buildJsonObject { put("title", title) })
        }.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(address).post(body).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("AniList answered ${response.code}")
            val wanted = plain(title)
            json.decodeFromString<Answer>(response.body.string()).data.Page.media
                .firstOrNull { m -> m.bannerImage != null && (m.synonyms + listOfNotNull(m.title.english, m.title.romaji)).any { plain(it) == wanted } }
                ?.bannerImage
        }
    }

    @Serializable private class Answer(val data: Data)
    @Suppress("PropertyName") @Serializable private class Data(val Page: Found)
    @Serializable private class Found(val media: List<Media>)
    @Serializable private class Media(val title: Title, val synonyms: List<String> = emptyList(), val bannerImage: String? = null)
    @Serializable private class Title(val english: String? = null, val romaji: String? = null)

    companion object {
        private const val PAUSE = 2500L
        private const val ASK_AGAIN = 30L * 24 * 3_600_000
        private const val QUERY = "query(\$title: String) { Page(perPage: 6) { media(search: \$title, type: MANGA) { title { english romaji } synonyms bannerImage } } }"

        /** A title without capitals, accents, spaces and signs. */
        fun plain(title: String): String =
            Normalizer.normalize(title, Normalizer.Form.NFD).lowercase().filter { it.isLetterOrDigit() }
    }
}
