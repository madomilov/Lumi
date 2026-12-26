package app.lumi.library

import androidx.datastore.core.DataStore
import app.lumi.data.AniList
import app.lumi.data.AniTitle
import app.lumi.data.Banners.Companion.plain
import app.lumi.data.LumiDatabase
import app.lumi.data.LumiSettings
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.data.toSeries
import app.lumi.engine.Turns
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import kotlin.math.sqrt

/** A series the user doesn't have yet, from one of their own sources. [id] is AniList's. */
@Serializable
data class Idea(val id: Long, val series: Series, /** The title of the library series it goes with. */ val because: String)

/** [looking] is true while more may turn up. */
data class IdeasNow(val ideas: List<Idea> = emptyList(), val looking: Boolean = false)

/** What AniList's readers recommend to someone who liked a series. */
@Serializable
class Tip(val id: Long, val names: List<String>, val banner: String? = null, val votes: Int)

/** A library series and how many of its chapters were read. */
data class ReadSeries(val title: String, val chapters: Int)

class RankedTip(val tip: Tip, val because: String, val score: Double)

/**
 * The best tips first. Each library series has one voice, so a hugely popular one doesn't drown out
 * the others, and one that was barely started counts less. What several of them agree on goes to the top.
 *
 * @param tips by the plain title of the library series they belong to
 * @param known plain titles that are already in the library or were read
 */
fun rankTips(read: List<ReadSeries>, tips: Map<String, List<Tip>>, known: Set<String>, not: Set<Long>): List<RankedTip> = read
    .flatMap { s ->
        val some = tips[plain(s.title)].orEmpty()
        val most = some.maxOfOrNull { it.votes } ?: 0
        val voice = minOf(1.0, (s.chapters + 5) / 30.0)
        some.filter { it.votes > 0 }.map { RankedTip(it, s.title, voice * sqrt(it.votes / most.toDouble())) }
    }
    .filter { it.tip.id !in not && it.tip.names.none { name -> plain(name) in known } }
    .groupBy { it.tip.id }.values
    .map { same -> same.maxBy { it.score }.let { best -> RankedTip(best.tip, best.because, same.sumOf { it.score }) } }
    .sortedByDescending { it.score }

/**
 * Suggestions for when everything is read. AniList's readers say what goes with the library, and only
 * what one of the user's own sources has gets shown. It starts looking when just a few chapters are left,
 * so that they're there in time.
 */
class Ideas(
    private val db: LumiDatabase,
    private val settings: DataStore<LumiSettings>,
    private val aniList: AniList,
    private val turns: Turns,
    private val file: File,
    /** The ones that are switched on. */
    private val sources: Flow<List<Source>>,
    private val online: Flow<Boolean>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _now = MutableStateFlow<IdeasNow?>(null)

    /** Null until what's saved is read. */
    val now: StateFlow<IdeasNow?> = _now.asStateFlow()

    @Serializable
    private data class Saved(
        val shown: List<Idea> = emptyList(),
        /** What AniList said, by the plain title of the library series. */
        val tips: Map<String, Tips> = emptyMap(),
        /** What the sources said, by AniList's id. */
        val places: Map<Long, Place> = emptyMap(),
        /** The sources that were asked for [places]. */
        val sources: Set<Long> = emptySet(),
    )

    @Serializable private class Tips(val at: Long, val tips: List<Tip>)
    /** [series] is null when no source has it. */
    @Serializable private class Place(val at: Long, val series: Series? = null)

    private data class Want(
        val on: Boolean, val read: List<ReadSeries>, val known: Set<String>, val not: Set<Long>,
        /** Only few chapters are left. */
        val soon: Boolean,
        /** The ones the library uses most first. */
        val sources: List<Long>, val online: Boolean,
    )

    private var saved = Saved()
    private var byId = emptyMap<Long, Source>()

    fun start(scope: CoroutineScope) = scope.launch {
        saved = withContext(Dispatchers.IO) { runCatching { json.decodeFromString<Saved>(file.readText()) }.getOrDefault(Saved()) }
        _now.value = IdeasNow(saved.shown)
        // AniList knows few novels, and a comic with the same name is another story.
        val library = db.series().library().map { cards -> cards.filter { !it.series.novel } to db.series().known().filter { !it.novel } }
        combine(library, settings.data, sources, online) { (cards, known), s, on, net ->
            byId = on.associateBy { it.id }
            want(cards, known, s, on, net)
        }.distinctUntilChanged().collectLatest { want ->
            show(want, looking = want.on && want.soon && want.online, wait = true)
            if (!want.on || !want.soon || !want.online) return@collectLatest
            var wait = 5 * 60_000L
            while (true) {
                try {
                    look(want)
                    return@collectLatest
                } catch (e: IOException) {
                    show(want, looking = false)
                    delay(wait)
                    wait = minOf(wait * 2, 60 * 60_000L)
                }
            }
        }
    }

    private fun want(cards: List<SeriesCard>, known: List<Series>, s: LumiSettings, on: List<Source>, net: Boolean): Want {
        val use = cards.groupingBy { it.series.sourceId }.eachCount()
        // Many plugins bring one source per language. Only the ones the user reads in make sense.
        val languages = on.filter { it.id in use }.mapTo(HashSet()) { it.lang } + "all"
        val mine = on.filter { it.lang in languages }.ifEmpty { on }.sortedByDescending { use[it.id] ?: 0 }
        return Want(
            on = s.suggest && mine.isNotEmpty(),
            // Someone who dropped a series doesn't want more like it.
            read = cards.filter { it.begun && !it.series.dropped }.take(MOST_SERIES).map { ReadSeries(it.series.title, it.total - it.unread) },
            known = known.mapTo(HashSet()) { plain(it.title) }, not = s.notForMe,
            soon = cards.isNotEmpty() && cards.filter { it.series.onPage }.sumOf { it.unread } <= FEW_CHAPTERS,
            sources = mine.take(MOST_SOURCES).map { it.id }, online = net,
        )
    }

    private fun rank(want: Want) = rankTips(want.read, saved.tips.mapValues { it.value.tips }, want.known, want.not)

    /** With [wait], a page that's still empty stays that way until it can be filled, so it isn't cut anew for each one. */
    private suspend fun show(want: Want, looking: Boolean, wait: Boolean = false): List<Idea> {
        val ideas = if (!want.on) emptyList() else rank(want)
            .mapNotNull { r -> saved.places[r.tip.id]?.series?.let { Idea(r.tip.id, it, r.because) } }
            .filter { it.series.sourceId in want.sources }.take(READY)
        val more = looking && ideas.size < SHOWN
        if (ideas != saved.shown) save(saved.copy(shown = ideas))
        _now.value = IdeasNow(if (more && wait && _now.value?.ideas.isNullOrEmpty()) emptyList() else ideas, more)
        return ideas
    }

    private suspend fun look(want: Want) {
        val old = clock() - WEEK
        val titles = want.read.associateBy { plain(it.title) }.filterKeys { it.isNotEmpty() }
        for (some in titles.filterKeys { (saved.tips[it]?.at ?: 0) < old }.entries.chunked(AT_ONCE)) {
            val answers = tips(some.map { it.value.title })
            val new = some.zip(answers).associate { (s, tips) -> s.key to Tips(clock(), tips) }
            save(saved.copy(tips = saved.tips.filterKeys { it in titles } + new))
        }
        if (saved.sources != want.sources.toSet()) save(saved.copy(sources = want.sources.toSet(), places = saved.places.filterValues { it.series != null }))
        val start = clock()
        var ideas = show(want, looking = true, wait = true)
        val down = HashSet<Long>()
        val open = rank(want).filter { (saved.places[it.tip.id]?.at ?: 0) < old }.take(MOST_TIPS)
        for (r in open) {
            if (ideas.size >= READY) break
            val place = find(r.tip, want.sources, down) ?: continue
            save(saved.copy(places = saved.places.filterValues { it.at >= old } + (r.tip.id to place)))
            ideas = show(want, looking = true, wait = clock() - start < PATIENCE)
        }
        show(want, looking = false)
        if (ideas.size < SHOWN && down.isNotEmpty()) throw IOException("Some sources didn't answer")
    }

    /** Null when it can't be said, because a source that may have it didn't answer. */
    private suspend fun find(tip: Tip, sources: List<Long>, down: MutableSet<Long>): Place? {
        val names = tip.names.mapTo(HashSet(), ::plain)
        for (id in sources) {
            val source = byId[id]?.takeIf { id !in down } ?: continue
            try {
                val found = turns.later(id) {
                    withContext(Dispatchers.IO) { withTimeout(20_000) { source.getSearchManga(1, tip.names.first(), source.getFilterList()) } }
                }.mangas.map(source::toSeries).find { plain(it.title) in names } ?: continue
                return Place(clock(), found.copy(bannerUrl = tip.banner, bannerCheckedAt = clock()))
            } catch (e: TimeoutCancellationException) {
                down += id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                down += id
            }
        }
        return if (down.isEmpty()) Place(clock()) else null
    }

    /** What goes with each of [titles], in the same order. */
    private suspend fun tips(titles: List<String>): List<List<Tip>> {
        val names = titles.indices.joinToString { "\$t$it: String" }
        val parts = titles.indices.joinToString(" ") { "a$it: Page(perPage: 5) { media(search: \$t$it, type: MANGA, format_not: NOVEL) { ...m } }" }
        val data = aniList.ask("query($names) { $parts } $FIELDS", titles.withIndex().associate { (i, t) -> "t$i" to t }, Answer.serializer()).data
        return titles.mapIndexed { i, title ->
            val wanted = plain(title)
            // Side stories often share a title with the real one, and have far fewer tips.
            data["a$i"]?.media.orEmpty().filter { m -> m.names.any { plain(it) == wanted } }
                .maxByOrNull { m -> m.recommendations.nodes.sumOf { it.rating } }
                ?.recommendations?.nodes.orEmpty().mapNotNull { n ->
                    n.mediaRecommendation?.takeIf { it.type == "MANGA" && it.format != "NOVEL" && !it.isAdult && it.names.isNotEmpty() }
                        ?.let { Tip(it.id, it.names, it.bannerImage, n.rating) }
                }
        }
    }

    private suspend fun save(new: Saved) {
        saved = new
        withContext(Dispatchers.IO) {
            runCatching {
                val next = File(file.path + ".new")
                next.writeText(json.encodeToString(Saved.serializer(), new))
                next.renameTo(file)
            }
        }
    }

    @Serializable private class Answer(val data: Map<String, Found>)
    @Serializable private class Found(val media: List<Media>)
    @Serializable private class Media(
        val id: Long = 0, val type: String? = null, val format: String? = null, val isAdult: Boolean = false,
        val title: AniTitle, val synonyms: List<String> = emptyList(), val bannerImage: String? = null, val recommendations: Nodes = Nodes(),
    ) {
        /** The English one first, because that's what most sources call it. */
        val names get() = (listOfNotNull(title.english, title.romaji) + synonyms).filter { plain(it).isNotEmpty() }
    }
    @Serializable private class Nodes(val nodes: List<Node> = emptyList())
    @Serializable private class Node(val rating: Int = 0, val mediaRecommendation: Media? = null)

    companion object {
        /** How many are on the page. */
        const val SHOWN = 3
        /** With two spare ones, so there's another one at once after "Not for me". */
        private const val READY = SHOWN + 2
        private const val FEW_CHAPTERS = 3
        private const val PATIENCE = 8_000L
        private const val MOST_SERIES = 20
        private const val MOST_SOURCES = 4
        private const val MOST_TIPS = 15
        private const val AT_ONCE = 5
        private const val WEEK = 7 * 24 * 3_600_000L
        private const val FIELDS = "fragment m on Media { title { english romaji } synonyms recommendations(sort: RATING_DESC, perPage: 12) { nodes { rating " +
            "mediaRecommendation { id type format isAdult title { english romaji } synonyms bannerImage } } } }"
    }
}
