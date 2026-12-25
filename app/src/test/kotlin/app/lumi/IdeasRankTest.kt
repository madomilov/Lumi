package app.lumi

import app.lumi.library.ReadSeries
import app.lumi.library.Tip
import app.lumi.library.rankTips
import org.junit.Assert.assertEquals
import org.junit.Test

class IdeasRankTest {
    private fun tip(id: Long, votes: Int, vararg names: String = arrayOf("Tip $id")) = Tip(id, names.toList(), null, votes)
    private fun rank(read: List<ReadSeries>, tips: Map<String, List<Tip>>, known: Set<String> = emptySet(), not: Set<Long> = emptySet()) =
        rankTips(read, tips, known, not).map { it.tip.id to it.because }

    @Test fun aHugeSeriesDoesntDrownOutTheOthers() {
        val read = listOf(ReadSeries("Huge", 200), ReadSeries("Small", 200))
        val tips = mapOf("huge" to listOf(tip(1, 1400), tip(2, 300)), "small" to listOf(tip(3, 9)))
        assertEquals(listOf(1L to "Huge", 3L to "Small", 2L to "Huge"), rank(read, tips))
    }

    @Test fun whatSeveralSeriesAgreeOnComesFirst() {
        val read = listOf(ReadSeries("A", 50), ReadSeries("B", 50))
        val tips = mapOf("a" to listOf(tip(1, 100), tip(2, 60)), "b" to listOf(tip(3, 100), tip(2, 70)))
        assertEquals(2L to "B", rank(read, tips).first())
    }

    @Test fun aSeriesThatWasBarelyStartedCountsLess() {
        val read = listOf(ReadSeries("Tried", 1), ReadSeries("Loved", 90))
        assertEquals(listOf(2L, 1L), rank(read, mapOf("tried" to listOf(tip(1, 50)), "loved" to listOf(tip(2, 5)))).map { it.first })
    }

    @Test fun nothingTheUserHasOrDoesntWant() {
        val read = listOf(ReadSeries("Solo Leveling!", 50))
        val tips = mapOf("sololeveling" to listOf(tip(1, 90, "Omniscient Reader", "Jeonjijeok Dokja Sijeom"), tip(2, 80), tip(3, 70), tip(4, 0)))
        // Known under another name than the first one.
        assertEquals(listOf(3L to "Solo Leveling!"), rank(read, tips, known = setOf("jeonjijeokdokjasijeom"), not = setOf(2)))
    }

    @Test fun nothingReadMeansNothingToSay() = assertEquals(emptyList<Any>(), rank(emptyList(), emptyMap()))
}
