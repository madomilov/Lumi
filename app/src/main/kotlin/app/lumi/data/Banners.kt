package app.lumi.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.Normalizer

/**
 * Wide art for library series, from AniList's public search. Only the title is sent, and only for
 * series in the library. A wrong picture is worse than none, so the title has to match exactly.
 */
class Banners(private val db: LumiDatabase, private val aniList: AniList) {
    fun start(scope: CoroutineScope) = scope.launch {
        while (true) {
            val next = db.series().withoutBanner(System.currentTimeMillis() - ASK_AGAIN).first { it.isNotEmpty() }.first()
            try {
                db.series().setBanner(next.id, find(next.title), System.currentTimeMillis())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No connection, or asked too often. Nothing waits for this, so try much later.
                delay(5 * 60_000L)
            }
        }
    }

    suspend fun find(title: String): String? {
        val wanted = plain(title)
        return aniList.ask(QUERY, mapOf("title" to title), Answer.serializer()).data.Page.media
            .firstOrNull { m -> m.bannerImage != null && (m.synonyms + listOfNotNull(m.title.english, m.title.romaji)).any { plain(it) == wanted } }
            ?.bannerImage
    }

    @Serializable private class Answer(val data: Data)
    @Suppress("PropertyName") @Serializable private class Data(val Page: Found)
    @Serializable private class Found(val media: List<Media>)
    @Serializable private class Media(val title: AniTitle, val synonyms: List<String> = emptyList(), val bannerImage: String? = null)

    companion object {
        private const val ASK_AGAIN = 30L * 24 * 3_600_000
        private const val QUERY = "query(\$title: String) { Page(perPage: 6) { media(search: \$title, type: MANGA) { title { english romaji } synonyms bannerImage } } }"

        /** A title without capitals, accents, spaces and signs. */
        fun plain(title: String): String =
            Normalizer.normalize(title, Normalizer.Form.NFD).lowercase().filter { it.isLetterOrDigit() }
    }
}
