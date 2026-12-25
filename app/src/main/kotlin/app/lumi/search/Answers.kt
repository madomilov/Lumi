package app.lumi.search

/** What sources answered lately, so that going back to a search shows it at once. */
class Answers(private val clock: () -> Long = System::currentTimeMillis) {
    private class Answer(val found: List<Found>, val at: Long)

    private val saved = object : LinkedHashMap<Pair<Long, String>, Answer>(16, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Pair<Long, String>, Answer>) = size > MOST
    }

    /** Null if this source wasn't asked, or too long ago. */
    fun of(source: Long, text: String): List<Found>? = saved[key(source, text)]?.takeIf { clock() - it.at < KEEP }?.found

    fun keep(source: Long, text: String, found: List<Found>) {
        saved[key(source, text)] = Answer(found, clock())
    }

    fun forget(source: Long) {
        saved.keys.removeAll { it.first == source }
    }

    private fun key(source: Long, text: String) = source to text.trim().lowercase()

    private companion object {
        const val KEEP = 10 * 60_000L
        const val MOST = 300
    }
}
