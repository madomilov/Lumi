package app.lumi.novels

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** A piece of a chapter, from top to bottom. */
sealed interface Block {
    /** A paragraph. */
    data class Words(val text: AnnotatedString, val kind: Kind = Kind.Body, val centred: Boolean = false) : Block
    /** Time passes, or somebody else tells on. */
    data object Break : Block
    data class Picture(val address: String, val about: String) : Block

    enum class Kind { Body, Heading, Quote }

    /** How much there is to read, in characters. For how far somebody is. */
    val weight: Int
        get() = when (this) {
            is Words -> text.length + 20
            Break -> 20
            is Picture -> 300
        }
}

/** Where a picture is, or null for the empty dots that sites count visitors with. */
fun pictureAddress(img: Element): String? {
    if (img.attr("width") == "1" || img.attr("height") == "1") return null
    // Sites that load pictures late keep the real address somewhere else.
    return listOf("data-src", "data-lazy-src", "data-original", "src").firstNotNullOfOrNull { name ->
        img.attr(name).takeIf { it.isNotBlank() && !it.startsWith("data:") }?.let { if (it.startsWith("lumi:") || it.startsWith(BOOK)) it else img.absUrl(name).ifEmpty { null } }
    }
}

/** The address of a picture inside a book file starts with this. */
const val BOOK = "book:"

/**
 * Turns a chapter as sites and books write it into plain paragraphs. Fonts, colours and sizes go, because the reader
 * decides those. So does a title on top, because the reader shows its own.
 *
 * @param name the chapter's name, to know its title by
 * @param base the site, for pictures without a full address
 */
fun blocksOf(html: String, name: String, base: String): List<Block> {
    val page = Jsoup.parseBodyFragment(html, base).body()
    page.select("script, style, noscript, iframe, form, button, input, select, textarea, nav, svg, video, audio, object, rp, [hidden], [aria-hidden=true]").remove()
    page.select("[style]").filter { HIDDEN.containsMatchIn(it.attr("style")) }.forEach { it.remove() }
    val blocks = Reading(page).blocks
    // A few sites say the title twice, in a heading and in the first line.
    val from = blocks.take(3).indexOfLast { it is Block.Words && it.isTitle(name) } + 1
    return blocks.drop(from).dropWhile { it == Block.Break }.dropLastWhile { it == Block.Break }.filterIndexed { i, b -> b != Block.Break || i == 0 || blocks.getOrNull(from + i - 1) != Block.Break }
}

private fun Block.Words.isTitle(name: String): Boolean {
    fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
    val here = plain(text.text)
    val title = plain(name)
    if (here.isEmpty() || text.length > 160) return false
    if (here == title || title.length > 3 && here.endsWith(title) || kind == Block.Kind.Heading && here.length > 3 && title.endsWith(here)) return true
    // "Chapter 12 - A Light Left On" when the list calls it "Chapter 12: a light, left on".
    val number = CHAPTER.find(text.text)?.groupValues?.get(1)
    return number != null && number == CHAPTER.find(name)?.groupValues?.get(1)
}

private class Reading(page: Element) {
    val blocks = mutableListOf<Block>()
    private var line = AnnotatedString.Builder()
    private var kind = Block.Kind.Body
    private var centred = false
    /** With hardly any paragraphs, a line break is how this chapter ends one. */
    private val breaksEndParagraphs = page.select("p").size < 4
    /** Some sources send bare text. */
    private val bare = page.children().isEmpty()

    init {
        page.childNodes().forEach { read(it, SpanStyle()) }
        end()
    }

    private fun read(node: Node, style: SpanStyle) {
        if (node is TextNode) return words(node.wholeText, style)
        if (node !is Element) return
        when (val tag = node.normalName()) {
            "br" -> if (breaksEndParagraphs || line.toAnnotatedString().text.trimEnd(' ').endsWith('\n')) end() else line.append("\n")
            "hr" -> { end(); blocks += Block.Break }
            "img", "image" -> pictureAddress(node)?.let { end(); blocks += Block.Picture(it, node.attr("alt").trim()) }
            "h1", "h2", "h3", "h4", "h5", "h6" -> own(Block.Kind.Heading, node, SpanStyle())
            "blockquote" -> own(Block.Kind.Quote, node, style)
            "tr" -> { end(); node.children().forEachIndexed { i, cell -> if (i > 0) line.append("   "); cell.childNodes().forEach { read(it, style) } }; end() }
            "li" -> { end(); line.append("•  "); node.childNodes().forEach { read(it, style) }; end() }
            "rt" -> { line.append(" ("); node.childNodes().forEach { read(it, style) }; line.append(")") }
            else -> {
                val own = node.styled(tag, style)
                if (!node.isBlock && tag !in ALSO_BLOCKS) return node.childNodes().forEach { read(it, own) }
                end()
                val was = centred
                centred = was || tag == "center" || node.attr("align") == "center" || CENTRE.containsMatchIn(node.attr("style"))
                node.childNodes().forEach { read(it, own) }
                end()
                centred = was
            }
        }
    }

    private fun own(new: Block.Kind, node: Element, style: SpanStyle) {
        end()
        val was = kind
        kind = new
        node.childNodes().forEach { read(it, style) }
        end()
        kind = was
    }

    private fun words(text: String, style: SpanStyle) {
        if (bare) {
            text.lines().forEach { one -> line.append(one); end() }
            return
        }
        val clean = SPACES.replace(text, " ")
        if (style == SpanStyle()) line.append(clean) else { line.pushStyle(style); line.append(clean); line.pop() }
    }

    private fun end() {
        val all = line.toAnnotatedString()
        line = AnnotatedString.Builder()
        val from = all.text.indexOfFirst { !it.isWhitespace() }
        if (from < 0) return
        val text = all.subSequence(from, all.text.indexOfLast { !it.isWhitespace() } + 1).withoutDoubleSpaces()
        blocks += if (kind != Block.Kind.Heading && BREAK.matches(text.text)) Block.Break else Block.Words(text, kind, centred)
    }

    private fun Element.styled(tag: String, style: SpanStyle): SpanStyle {
        var now = when (tag) {
            "b", "strong" -> style.copy(fontWeight = FontWeight.Bold)
            "i", "em", "cite", "dfn" -> style.copy(fontStyle = if (style.fontStyle == FontStyle.Italic) FontStyle.Normal else FontStyle.Italic)
            "u", "ins" -> style.copy(textDecoration = TextDecoration.Underline)
            "s", "del", "strike" -> style.copy(textDecoration = TextDecoration.LineThrough)
            "sup" -> style.copy(fontSize = .7.em, baselineShift = BaselineShift.Superscript)
            "sub" -> style.copy(fontSize = .7.em, baselineShift = BaselineShift.Subscript)
            else -> style
        }
        val css = attr("style")
        if (css.isNotEmpty()) {
            if (ITALIC.containsMatchIn(css)) now = now.copy(fontStyle = FontStyle.Italic)
            if (BOLD.containsMatchIn(css)) now = now.copy(fontWeight = FontWeight.Bold)
        }
        return now
    }
}

/** Two pieces that each end or begin with a space leave two of them. */
private fun AnnotatedString.withoutDoubleSpaces(): AnnotatedString {
    if (!DOUBLE.containsMatchIn(text)) return this
    val all = this
    return buildAnnotatedString {
        var at = 0
        for (m in DOUBLE.findAll(all.text)) {
            append(all.subSequence(at, m.range.first + if (m.value.length > 1 && all.text.getOrNull(m.range.first - 1) != '\n') 1 else 0))
            at = m.range.last + 1
        }
        append(all.subSequence(at, all.length))
    }
}

private val SPACES = Regex("[ \\t\\r\\n\\u00a0\\u200b\\ufeff]+")
private val DOUBLE = Regex("(?<![•\\s]) {2}(?! )|(?<=\\n) +")
private val BREAK = Regex("[\\s*＊•·~～\\-–—―_=#◇◆☆★♦○●◎□■△▲▽▼※+x×⁂❖✦✧]*[*＊~～\\-–—―_=#◇◆☆★♦○●◎□■△▲▽▼※⁂❖✦✧][\\s*＊•·~～\\-–—―_=#◇◆☆★♦○●◎□■△▲▽▼※+x×⁂❖✦✧]*")
private val HIDDEN = Regex("display\\s*:\\s*none|visibility\\s*:\\s*hidden|font-size\\s*:\\s*0(?![.\\d])|(?<![\\w-])opacity\\s*:\\s*0(?![.\\d])", RegexOption.IGNORE_CASE)
private val CENTRE = Regex("text-align\\s*:\\s*center", RegexOption.IGNORE_CASE)
private val ITALIC = Regex("font-style\\s*:\\s*italic", RegexOption.IGNORE_CASE)
private val BOLD = Regex("font-weight\\s*:\\s*(bold|[6-9]00)", RegexOption.IGNORE_CASE)
private val CHAPTER = Regex("^\\W*(?:chapter|chap|ch)\\.?\\s*0*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
private val ALSO_BLOCKS = setOf("center", "section", "article", "figure", "figcaption", "main", "header", "footer", "aside")
