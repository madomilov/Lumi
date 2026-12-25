package app.lumi

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import app.lumi.engine.SourceListReader
import app.lumi.novels.Block
import app.lumi.novels.NovelHeader
import app.lumi.novels.blocksOf
import app.lumi.novels.chapterNumbers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelsTest {
    private fun read(html: String, name: String = "", site: String = "https://long.example/") = blocksOf(html, name, site)
    private fun List<Block>.words() = map { (it as? Block.Words)?.text?.text ?: if (it == Block.Break) "***" else "[${(it as Block.Picture).address}]" }

    @Test fun paragraphs() {
        assertEquals(listOf("One two.", "Three."), read("<div><p>One\n  two.</p>\n<p>&nbsp;</p><p> Three.</p></div>").words())
        assertEquals("line breaks between them", listOf("One.", "Two."), read("One.<br><br>Two.<br/>").words())
        assertEquals("a break inside a paragraph stays one", "Dear Ines,\nCome home.", read("<p>a</p><p>b</p><p>c</p><p>Dear Ines,<br> Come home.</p>").words().last())
        assertEquals("bare text", listOf("One.", "Two."), read("One.\n\nTwo.").words())
        assertEquals("text beside paragraphs", listOf("Before", "In", "After"), read("Before<p>In</p>After").words())
        assertEquals("lists and tables", listOf("•  Sword", "•  Rope", "Name   Rank"), read("<ul><li>Sword</li><li>Rope</li></ul><table><tr><td>Name</td><td>Rank</td></tr></table>").words())
    }

    @Test fun noiseGoes() {
        val html = """<style>p{}</style><script>x()</script><p>Good.</p><div style="display:none">stolen from</div><p hidden>x</p>
            <span style="font-size:0">x</span><button>Next</button><p>Also good.</p><!-- no --><iframe src="x"></iframe>"""
        assertEquals(listOf("Good.", "Also good."), read(html).words())
        assertEquals("a small font isn't a hidden one", listOf("Fine"), read("<p style='font-size:0.9em;opacity:0.8'>Fine</p>").words())
    }

    @Test fun styles() {
        val text = (read("<p>He <em>said</em> it <strong>was <i>so</i></strong>.</p>").single() as Block.Words).text
        assertEquals("He said it was so.", text.text)
        assertEquals(listOf("said"), text.spanStyles.filter { it.item.fontStyle == FontStyle.Italic && it.item.fontWeight == null }.map { text.text.substring(it.start, it.end) })
        assertEquals("was so", text.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.joinToString("") { text.text.substring(it.start, it.end) })
        assertTrue((read("<p style='text-align: center'>x</p>").single() as Block.Words).centred)
        assertEquals(Block.Kind.Quote, (read("<blockquote><p>x</p></blockquote>").single() as Block.Words).kind)
    }

    @Test fun pauses() {
        for (mark in listOf("<p>* * *</p>", "<p>***</p>", "<hr>", "<p>———</p>", "<p>◇ ◇ ◇</p>", "<p>~~~</p><p>~~~</p>")) {
            assertEquals(mark, listOf("A", "***", "B"), read("<p>A</p>$mark<p>B</p>").words())
        }
        assertEquals("silence is something else", listOf("A", "...", "B"), read("<p>A</p><p>...</p><p>B</p>").words())
        assertEquals("none at the ends", listOf("A"), read("<hr><p>A</p><p>***</p>").words())
    }

    @Test fun theTitleIsntSaidTwice() {
        assertEquals(listOf("It rained."), read("<h3>Chapter 12: A Light Left On</h3><p>It rained.</p>", "Chapter 12: A Light Left On").words())
        assertEquals(listOf("It rained."), read("<h1>The Lamplighter</h1><p>Chapter 12 - A light, left on</p><p>It rained.</p>", "Chapter 12: A Light Left On").words())
        assertEquals(listOf("It rained."), read("<h2>A Light Left On</h2><p>It rained.</p>", "12. A Light Left On").words())
        assertEquals("a story can start with any word", listOf("Rain.", "It rained."), read("<p>Rain.</p><p>It rained.</p>", "Chapter 3: Rainy Days").words())
        assertEquals("other headings stay", listOf("Part Two", "x"), read("<h2>Part Two</h2><p>x</p>", "Chapter 3").words())
    }

    @Test fun pictures() {
        assertEquals(listOf("A", "[https://long.example/a/1.png]"), read("<p>A</p><img src='/a/1.png'>").words())
        assertEquals("the real one of a late one", listOf("[https://cdn.example/2.jpg]"), read("<p><img src='data:image/gif;base64,R0' data-src='https://cdn.example/2.jpg'></p>").words())
        assertEquals("counters", emptyList<String>(), read("<img src='https://stats.example/x.gif' width='1' height='1'>").words())
        assertEquals("saved ones", listOf("[lumi:0000]"), read("<img src='lumi:0000'>", site = "").words())
    }

    @Test fun numbers() {
        fun of(vararg names: String) = chapterNumbers(names.map { it to null })
        assertEquals(listOf(1f, 2f, 3.5f), of("Chapter 1: Rain", "Ch. 2", "Chapter 3.5 - More rain"))
        assertEquals(listOf(-1f, 1f, 2f), of("Prologue", "1. Rain", "2 - More"))
        assertEquals("what the source says counts first", listOf(7f, 8f), chapterNumbers(listOf("Chapter 1" to 7f, "Chapter 2" to 8f)))
        assertEquals("two versions of one", listOf(1f, -1f, 2f), of("Chapter 1", "Chapter 1 (edited)", "Chapter 2"))
        val volumes = (1..3).flatMap { v -> (1..10).map { "Volume $v Chapter $it" } }
        assertEquals("starts again in every volume", (1..30).map { it.toFloat() }, chapterNumbers(volumes.map { it to null }))
        assertEquals("no numbers at all", listOf(1f, 2f, 3f), of("Rain", "More rain", "Sun"))
        assertEquals("numbers in a title are part of it", listOf(1f, 2f), of("Chapter 1: 100 Days", "Chapter 2: 7 Bells"))
    }

    @Test fun versions() {
        val order = listOf("1.0.0", "1.0.9", "1.0.10", "1.2", "2.0.0").map(NovelHeader::versionCode)
        assertEquals(order.sorted(), order)
        assertEquals(order.size, order.toSet().size)
        assertNotEquals("ids that look alike", NovelHeader.packageOf("long.shelf"), NovelHeader.packageOf("long-shelf"))
        assertEquals(listOf("en", "es", "zh", "all"), listOf("English", "Español", "中文, 汉语, 漢語", "Multi").map(NovelHeader::languageCode))
    }

    @Test fun aListOfNovelSources() = runBlocking {
        val reader = SourceListReader { error("nothing else to fetch") }
        val text = """[{"id":"long.shelf","name":"Long Shelf","site":"https://long.example/","lang":"English","version":"1.6.2","url":"plugins/english/shelf.js","iconUrl":"x.png"}]"""
        val list = reader.read("https://raw.githubusercontent.com/somebody/novels/main/plugins.min.json", text.toByteArray())
        assertEquals("somebody", list.name)
        val one = list.plugins.single()
        assertEquals(listOf("Long Shelf", "1.6.2", listOf("en"), true, true), listOf(one.name, one.versionName, one.languages, one.novels, one.works))
        assertEquals("https://raw.githubusercontent.com/somebody/novels/main/plugins/english/shelf.js", one.file)
    }

    @Test fun fileNamesWithBrackets() = runBlocking {
        val text = """[{"id":"a","name":"A","site":"https://a.example/","lang":"\u200eالعربية","version":"1.0.0","url":"https://files.example/v1/A[theme].js"}]"""
        val one = SourceListReader { error("nothing else to fetch") }.read("https://files.example/plugins.min.json", text.toByteArray()).plugins.single()
        assertEquals("https://files.example/v1/A[theme].js", one.file)
        assertEquals(listOf("ar"), one.languages)
    }
}
