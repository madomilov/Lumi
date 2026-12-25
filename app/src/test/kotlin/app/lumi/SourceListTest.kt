package app.lumi

import app.lumi.engine.NotAList
import app.lumi.engine.SourceList
import app.lumi.engine.SourceListReader
import app.lumi.engine.SourceLists
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class SourceListTest {
    private val key = "AB".repeat(32)
    private val oldPlugins = """[{"name":"Tachiyomi: Moon","pkg":"a.moon","apk":"moon-v1.4.3.apk","lang":"en","code":3,"version":"1.4.3","nsfw":0,
        "sources":[{"name":"Moon","lang":"en","id":"6247824327199706550","baseUrl":"https://moon.example"}]},
        {"name":"Tachiyomi: Old","pkg":"a.old","apk":"old.apk","lang":"es","code":1,"version":"1.2.1","nsfw":1}]"""
    private val oldAbout = """{"meta":{"name":"Moon list","website":"https://moon.example","signingKeyFingerprint":"$key"}}"""
    private val newJson = """{"name":"New list","badgeLabel":"NL","signingKey":"$key","contact":{"website":"https://new.example"},"extensionList":{"extensions":[
        {"name":"Moon","packageName":"a.moon","resources":{"apkUrl":"files/moon.apk","iconUrl":"https://new.example/i.png"},"extensionLib":"1.6","versionCode":"7",
         "versionName":"1.6.7","contentWarning":"CONTENT_WARNING_NSFW","sources":[{"id":"1","name":"Moon A","language":"en"},{"id":"2","name":"Moon B","language":"pt-BR"}]}]}}"""

    private fun read(link: String, vararg files: Pair<String, ByteArray>): SourceList = runBlocking {
        val all = files.toMap()
        SourceListReader { all[it] ?: throw java.io.IOException("404 $it") }.read(link, all.getValue(link))
    }

    @Test fun theOldFormat() {
        val list = read(
            "https://x.example/repo/index.min.json",
            "https://x.example/repo/index.min.json" to oldPlugins.toByteArray(), "https://x.example/repo/repo.json" to oldAbout.toByteArray(),
        )
        assertEquals("Moon list", list.name)
        assertEquals(key.lowercase(), list.signer)
        val (moon, old) = list.plugins
        assertEquals("Moon", moon.name)
        assertEquals("https://x.example/repo/apk/moon-v1.4.3.apk", moon.file)
        assertEquals(3L, moon.versionCode)
        assertTrue(moon.works)
        assertFalse("1.2 is too old", old.works)
        assertTrue(old.adult)
        assertEquals(listOf("es"), old.languages)
    }

    @Test fun theOldFormatWithoutItsSecondFile() {
        val list = read("https://x.example/index.min.json", "https://x.example/index.min.json" to oldPlugins.toByteArray())
        assertEquals("x.example", list.name)
        assertNull(list.signer)
        assertEquals(2, list.plugins.size)
    }

    @Test fun theOldFormatThroughItsSecondFile() {
        val list = read("https://x.example/repo.json", "https://x.example/repo.json" to oldAbout.toByteArray(), "https://x.example/index.min.json" to oldPlugins.toByteArray())
        assertEquals(2, list.plugins.size)
    }

    @Test fun anOldListThatMovedToTheNewFormat() {
        val moved = """{"index_v2":"https://y.example/index.json","meta":{"name":"Moon list","website":"","signingKeyFingerprint":"$key"}}"""
        val list = read("https://x.example/repo.json", "https://x.example/repo.json" to moved.toByteArray(), "https://y.example/index.json" to newJson.toByteArray())
        assertEquals("New list", list.name)
        assertEquals("https://y.example/files/moon.apk", list.plugins.single().file)
    }

    @Test fun theNewFormatAsJson() {
        val p = read("https://y.example/index.json", "https://y.example/index.json" to newJson.toByteArray()).plugins.single()
        assertEquals(7L, p.versionCode)
        assertEquals(1.6, p.libVersion!!, 0.0)
        assertEquals(listOf("en", "pt-BR"), p.languages)
        assertEquals(listOf("Moon A", "Moon B"), p.sourceNames)
        assertTrue(p.adult && p.works)
    }

    /** Protobuf written by hand, field by field from index.proto, so it doesn't depend on the classes that read it. */
    @Test fun theNewFormatAsZippedProtobuf() {
        val plugin = text(1, "Moon") + text(2, "a.moon") + part(3, text(1, "https://y.example/moon.apk") + text(2, "https://y.example/i.png")) +
            text(4, "1.6") + number(5, 300) + text(6, "1.6.300") + number(7, 1) + part(8, number(1, 99) + text(2, "Moon") + text(3, "ko") + text(4, "https://moon.example"))
        val plugins = part(1, plugin)
        val head = text(1, "Proto list") + text(2, "PL") + text(3, key) + part(4, text(1, "https://y.example"))
        val inside = read("https://y.example/index.pb", "https://y.example/index.pb" to zip(head + part(101, plugins)))
        val apart = read("https://y.example/index.pb", "https://y.example/index.pb" to zip(head + text(102, "https://y.example/all.pb")), "https://y.example/all.pb" to zip(plugins))
        for (list in listOf(inside, apart)) {
            assertEquals("Proto list", list.name)
            val p = list.plugins.single()
            assertEquals(300L, p.versionCode)
            assertEquals(listOf("ko"), p.languages)
            assertFalse(p.adult)
            assertEquals(emptyList<String>(), p.sourceNames)
        }
    }

    @Test fun anythingElseIsRefused() {
        for (bad in listOf("<!DOCTYPE html><html></html>", "", "{}", "[1,2]", "hello there", "{\"name\":\"x\"}")) {
            assertThrows("“$bad” was accepted", NotAList::class.java) { read("https://z.example/a", "https://z.example/a" to bad.toByteArray()) }
        }
    }

    @Test fun onlySafeLinks() {
        assertNull(SourceLists.problemWith("https://x.example/index.min.json"))
        for (bad in listOf("", "http://x.example/index.min.json", "x.example", "https://a b", "ftp://x.example")) assertNotNull(bad, SourceLists.problemWith(bad))
    }

    private fun varint(n: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = n
        while (v >= 0x80) { out.write((v and 0x7f or 0x80).toInt()); v = v shr 7 }
        out.write(v.toInt())
        return out.toByteArray()
    }

    private fun number(field: Int, value: Long) = varint(field.toLong() shl 3) + varint(value)
    private fun part(field: Int, value: ByteArray) = varint(field.toLong() shl 3 or 2) + varint(value.size.toLong()) + value
    private fun text(field: Int, value: String) = part(field, value.toByteArray())
    private fun zip(bytes: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(bytes) } }.toByteArray()
}
