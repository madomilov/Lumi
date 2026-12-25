package lumi.test14

import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.Button
import androidx.preference.CheckBoxPreference
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.ParsedHttpSource
import lumi.testsite.TestSeries
import lumi.testsite.TestSite
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Written the way sources for plugin version 1.4 are: one method makes a request, the next reads the page. */
class InkwellPress : ParsedHttpSource(), ConfigurableSource {
    override val name = "Inkwell Press"
    override val baseUrl = "https://${TestSite.HOST}"
    override val lang = "en"
    override val supportsLatest = true

    private val preferences: SharedPreferences by lazy { Injekt.get<Application>().getSharedPreferences("source_$id", 0x0000) }

    /** Read only once, like in many real sources. A new one counts after the source is started afresh. */
    private val mark = preferences.getString("mark", "").orEmpty()

    init {
        check(preferences.getString("address", "") != "https://broken.invalid") { "No such server" }
    }

    override val client: OkHttpClient = network.client.newBuilder().addInterceptor(TestSite("inkwell", series)).build()

    override fun popularMangaRequest(page: Int): Request = GET("$baseUrl/list?page=$page", headers)
    override fun popularMangaSelector() = "a.s"
    override fun popularMangaNextPageSelector() = "a.next"
    override fun popularMangaFromElement(element: Element): SManga = SManga.create().apply {
        title = mark + element.select("b").text()
        thumbnail_url = element.select("img").attr("abs:src")
        setUrlWithoutDomain(element.attr("abs:href"))
    }

    override fun latestUpdatesRequest(page: Int): Request = GET("$baseUrl/list?sort=new&page=$page", headers)
    override fun latestUpdatesSelector() = popularMangaSelector()
    override fun latestUpdatesNextPageSelector() = popularMangaNextPageSelector()
    override fun latestUpdatesFromElement(element: Element) = popularMangaFromElement(element)

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request = GET("$baseUrl/list?q=$query&page=$page", headers)
    override fun searchMangaSelector() = popularMangaSelector()
    override fun searchMangaNextPageSelector() = popularMangaNextPageSelector()
    override fun searchMangaFromElement(element: Element) = popularMangaFromElement(element)

    // Leaves the title out on purpose. Many real sources do, and reading it then throws.
    override fun mangaDetailsParse(document: Document): SManga = SManga.create().apply {
        author = document.select(".by").text()
        description = document.select(".about").text()
        thumbnail_url = document.select(".cover").attr("abs:src")
        status = if (document.select(".state").text() == "Finished") SManga.COMPLETED else SManga.ONGOING
    }

    override fun chapterListSelector() = "a.c"
    override fun chapterFromElement(element: Element): SChapter = SChapter.create().apply {
        name = element.text()
        chapter_number = element.attr("data-n").toFloat()
        date_upload = System.currentTimeMillis() - element.attr("data-day").toLong() * 7 * 24 * 3_600_000
        setUrlWithoutDomain(element.attr("abs:href"))
    }

    override fun pageListParse(document: Document): List<Page> =
        document.select("img.p").mapIndexed { i, img -> Page(i, "", img.attr("abs:src")) }

    override fun imageUrlParse(document: Document): String = throw UnsupportedOperationException()

    /** One of each kind, with the habits that real sources have. */
    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val context = screen.context
        SwitchPreferenceCompat(context).apply {
            key = "extras"
            title = "Hide extra chapters"
            summaryOn = "Notices and side stories are left out"
            summaryOff = "You see everything"
            setDefaultValue(true)
        }.let(screen::addPreference)
        ListPreference(context).apply {
            key = "quality"
            title = "Image quality"
            entries = arrayOf("High", "Medium", "Low")
            entryValues = arrayOf("90", "60", "30")
            summary = "%s"
            setDefaultValue("90")
        }.let(screen::addPreference)
        MultiSelectListPreference(context).apply {
            key = "skip"
            title = "Genres to leave out"
            entries = arrayOf("Drama", "Fantasy", "Horror", "Romance")
            entryValues = arrayOf("d", "f", "h", "r")
            setDefaultValue(emptySet<String>())
        }.let(screen::addPreference)
        EditTextPreference(context).apply {
            key = "mark"
            title = "Mark in front of titles"
            setDefaultValue("")
        }.let(screen::addPreference)

        // Checks the text on Android's own field, saves it itself in a tidier form, and then says no.
        EditTextPreference(context).apply {
            key = "address"
            title = "Server address"
            summary = preferences.getString(key, null) ?: "Where your server is"
            dialogMessage = "The address of your own server. Leave it empty to use the pretend one."
            setDefaultValue("")
            setOnBindEditTextListener { field ->
                field.hint = "https://"
                field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                field.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        val fine = s.isNullOrBlank() || s.startsWith("https://")
                        field.rootView.findViewById<Button>(android.R.id.button1)?.isEnabled = fine
                    }
                })
            }
            setOnPreferenceChangeListener { _, new ->
                val tidy = (new as String).trimEnd('/')
                if ("nowhere" in tidy) return@setOnPreferenceChangeListener false
                preferences.edit().putString("address", tidy).apply()
                text = tidy
                summary = tidy
                false
            }
        }.let(screen::addPreference)

        // Logging in takes a moment. What comes after it can only be set then.
        val shelf = ListPreference(context).apply {
            key = "shelf"
            title = "Shelf"
            summary = "Log in first"
            entries = emptyArray()
            entryValues = emptyArray()
            setEnabled(false)
        }
        EditTextPreference(context).apply {
            key = "code"
            title = "Password"
            summary = "Any word will do"
            setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
            setOnPreferenceChangeListener { _, new ->
                Handler(Looper.getMainLooper()).postDelayed({
                    shelf.entries = arrayOf("Mine", "Everyone's")
                    shelf.entryValues = arrayOf("me", "all")
                    shelf.summary = "Choose one"
                    shelf.setEnabled((new as String).isNotEmpty())
                }, 1_000)
                true
            }
        }.let(screen::addPreference)
        screen.addPreference(shelf)
        CheckBoxPreference(context).apply {
            key = "slow"
            title = "Load slowly"
            summary = "Kinder to small servers"
            setDefaultValue(false)
        }.let(screen::addPreference)
    }

    private companion object {
        val series = listOf(
            TestSeries(1, "Rust", "Ha Seoyeon", "A swordsmith inherits a blade that remembers everyone it has cut.", 48),
            TestSeries(2, "The Last Cartographer of the Drowned Provinces", "Lin Bowen", "The maps are right. The coast is wrong.", 112),
            TestSeries(3, "Lantern Tax", "Mo Rui", "Every light in the city is counted once a year. This year there is one too many.", 23),
            TestSeries(4, "I Was the Villain's Accountant and Now the Kingdom Gets Audited Every Spring", "Yoon Jiwoo", "Someone has to read the receipts.", 67),
            TestSeries(5, "Crane Season", "Bae Minseo", "Two rival inns, one frozen lake, forty days.", 40, finished = true),
            TestSeries(6, "Level One Janitor", "Seo Dahyun", "The dungeon is cleared. Now it needs mopping.", 156),
            TestSeries(7, "Salt Oath", "Gu Yunfei", "He promised the sea a favour. It has come to ask.", 9),
            TestSeries(8, "Midnight Dispatch", "Oh Taerin", "Letters for people who don't exist yet.", 31),
        )
    }
}
