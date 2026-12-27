package app.lumi

import app.lumi.data.Series
import app.lumi.library.Idea
import app.lumi.library.PanelKind
import app.lumi.library.layOutIdeas
import app.lumi.library.layOutLibrary
import app.lumi.library.layOutPlaces
import app.lumi.library.room
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageLayoutTest {
    private class S(val name: Int, val unread: Int, val fresh: Int = 0, val begun: Boolean = true)

    private fun page(items: List<S>) = layOutLibrary(items, 360f, 700f, { it.unread }, { it.fresh }, { it.begun })

    @Test fun everySeriesGetsExactlyOnePanel() {
        for (lit in 0..12) for (done in 0..12) {
            val all = List(lit) { S(it, 3) } + List(done) { S(100 + it, 0) }
            val p = page(all)
            assertEquals(all.map { it.name }.toSet(), (p.lit + p.ink).flatMap { r -> r.panels.map { it.item.name } }.toSet())
            assertEquals(all.size, (p.lit + p.ink).sumOf { it.panels.size })
        }
    }

    @Test fun everyPlaceAtTheEndGetsAPanel() {
        for (n in 0..4) {
            val all = layOutPlaces(n, 360f)
            assertEquals(n, all.quads.size)
            assertTrue(all.quads.all { it.x >= -.01f && it.x + it.width <= 360.01f && it.width > 170f })
            assertTrue(all.quads.all { it.y >= -.01f && it.y + it.height <= all.height })
            val last = all.quads.lastOrNull() ?: continue
            assertEquals("the page ends straight", last.bottomLeft.y, last.bottomRight.y, .01f)
        }
    }

    @Test fun ofThreePlacesTheFirstIsAsTallAsTheOthersTogether() {
        val (tall, high, low) = layOutPlaces(3, 360f).quads
        assertEquals(tall.y, high.y, .01f)
        assertEquals(tall.y + tall.height, low.y + low.height, .01f)
        assertTrue(high.bottomLeft.y < low.topLeft.y && high.bottomRight.y < low.topRight.y)
        assertTrue(listOf(high, low).all { it.topLeft.x > tall.bottomRight.x && it.width > 170f })
    }

    @Test fun panelsStayOnThePageAndKeepTheirSize() {
        val p = page(List(9) { S(it, 3) } + List(7) { S(100 + it, 0) })
        (p.lit + p.ink).flatMap { it.panels }.forEach {
            assertTrue(it.quad.x >= -.01f && it.quad.x + it.quad.width <= 360.01f)
            assertTrue(it.quad.width > 80f && it.quad.height > 100f)
            assertTrue("hangs out too far", it.quad.y >= -24f)
        }
    }

    @Test fun wordsStayInsideLeaningPanels() {
        val p = page(List(9) { S(it, 3) } + List(9) { S(100 + it, 0) })
        (p.lit + p.ink).flatMap { it.panels }.filter { it.kind != PanelKind.Hero }.forEach {
            val (tl, tr, br, bl) = it.quad.local
            val from = maxOf(tl.x, bl.x) + 11
            assertTrue(it.quad.room > 60f)
            // Both at the middle of the panel and at its lower edge.
            assertTrue(from + it.quad.room <= minOf((tr.x + br.x) / 2, br.x) - 7.9f)
        }
    }

    @Test fun theLastOneReadThatHasMoreIsOnTop() {
        val p = page(listOf(S(1, 0), S(2, 5, begun = false), S(3, 5), S(4, 1, fresh = 1)))
        assertEquals(3, p.lit[0].panels[0].item.name)
        assertEquals(PanelKind.Hero, p.lit[0].panels[0].kind)
        // Then new chapters first.
        assertEquals(listOf(4, 2), p.lit[1].panels.map { it.item.name })
        assertEquals(listOf(1), p.ink.flatMap { r -> r.panels.map { it.item.name } })
    }

    @Test fun withEverythingReadNoneOfThemStaysOnTop() {
        val p = page(listOf(S(1, 0), S(2, 0)))
        assertEquals(emptyList<Any>(), p.lit)
        assertEquals(listOf(1, 2), p.ink.single().panels.map { it.item.name })
        assertEquals(0f, p.overhang)
    }

    @Test fun suggestionsAreCutLikeTheRestOfThePage() {
        fun rows(n: Int) = layOutIdeas(List(n) { Idea(it + 1L, Series(sourceId = 1, url = "$it", title = "$it"), "Rust") }, 360f, 700f).lit.map { r -> r.panels.map { it.kind } }
        assertEquals(emptyList<Any>(), rows(0))
        assertEquals(listOf(listOf(PanelKind.Hero)), rows(1))
        assertEquals(listOf(listOf(PanelKind.Hero), listOf(PanelKind.Wide)), rows(2))
        assertEquals(listOf(listOf(PanelKind.Hero), listOf(PanelKind.Pair, PanelKind.Pair)), rows(3))
    }
}
