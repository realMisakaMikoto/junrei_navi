package cn.anitabi.navigator.data.series

/** A small synthetic Bangumi. Every list asked for is written down, so tests can count requests. */
internal class FakeSeriesSource : SeriesSource {
    private val entries = linkedMapOf<Long, SeriesEntry>()
    private val links = hashMapOf<Long, MutableList<SeriesLink>>()
    val asked = mutableListOf<Long>()

    /** Runs before each list is answered; a test throws or waits here. */
    var beforeLinks: suspend (Long) -> Unit = {}

    fun work(id: Long, name: String = "作品$id", type: Int = ANIME) {
        entries[id] = SeriesEntry(id, type, listOf(name))
    }

    /** [from] lists [to] under [label]; the other direction is its own call, as on Bangumi. */
    fun link(from: Long, label: String, to: Long) {
        links.getOrPut(from) { mutableListOf() } += SeriesLink(entries.getValue(to), label)
    }

    fun catalogue(vararg missing: Long): SeriesCatalogue =
        SeriesCatalogue((entries - missing.toSet()).mapValues { it.value.names })

    override suspend fun entry(id: Long): SeriesEntry? = entries[id]

    override suspend fun links(id: Long): List<SeriesLink>? {
        asked += id
        beforeLinks(id)
        return if (id in entries) links[id].orEmpty() else null
    }

    companion object {
        const val BOOK = 1
        const val ANIME = 2
        const val GAME = 4
    }
}
