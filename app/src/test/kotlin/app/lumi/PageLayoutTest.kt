package app.lumi

import app.lumi.library.PanelKind
import app.lumi.library.layOutLibrary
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

    @Test fun panelsStayOnThePageAndKeepTheirSize() {
        val p = page(List(9) { S(it, 3) } + List(7) { S(100 + it, 0) })
        (p.lit + p.ink).flatMap { it.panels }.forEach {
            assertTrue(it.quad.x >= -.01f && it.quad.x + it.quad.width <= 360.01f)
            assertTrue(it.quad.width > 80f && it.quad.height > 100f)
            assertTrue("hangs out too far", it.quad.y >= -24f)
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

    @Test fun onlyCaughtUpSeriesStillFillTheTop() {
        val p = page(listOf(S(1, 0), S(2, 0)))
        assertEquals(1, p.lit.single().panels.single().item.name)
        assertEquals(2, p.ink.single().panels.single().item.name)
    }
}
