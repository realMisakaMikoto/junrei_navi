package cn.anitabi.navigator.data.discovery

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverySnapshotTest {
    /** The home card asks at every position and at every touch of the map, and there are 50,000 places. */
    @Test
    fun `asking whether every place has its details does not walk through them`() {
        val places = WalkedList(listOf(place("a"), place("b")))
        val state = DiscoveryState(snapshot = snapshot(places))
        places.walks = 0

        repeat(3) { assertTrue(state.detailsCurrent) }

        assertEquals(0, places.walks)
    }

    @Test
    fun `a changed copy has its own answer`() {
        val complete = snapshot(listOf(place("a"), place("b")))

        assertTrue(complete.copy(checkedAtMillis = 5).detailsCurrent)
        assertFalse(complete.copy(endVersionVerified = false).detailsCurrent)
        assertFalse(complete.copy(loadedPages = emptySet()).detailsCurrent)
        assertFalse(complete.copy(version = "200:new").detailsCurrent)
        assertFalse(complete.copy(points = listOf(place("a"), place("b").copy(detailsVersion = null))).detailsCurrent)
    }

    @Test
    fun `the answer is worked out again for what was read back and is not stored`() {
        val json = Json { encodeDefaults = true }
        val complete = snapshot(listOf(place("a"), place("b")))
        val stored = json.encodeToString(DiscoverySnapshot.serializer(), complete)

        val restored = json.decodeFromString(DiscoverySnapshot.serializer(), stored)

        assertEquals(complete, restored)
        assertTrue(restored.detailsCurrent)
        assertFalse("detailsCurrent" in stored)
    }

    private fun place(id: String) = DiscoveryPoint(1, id, GeoPoint(35.0, 139.0), detailsVersion = VERSION)

    private fun snapshot(places: List<DiscoveryPoint>) = DiscoverySnapshot(
        version = VERSION,
        modified = 100,
        pageSize = 1,
        subjects = listOf(DiscoverySubject(Anime(1, "Work"), pointIds = places.map { it.id })),
        points = places,
        loadedPages = setOf(0),
        endVersionVerified = true,
    )

    private class WalkedList(private val places: List<DiscoveryPoint>) : List<DiscoveryPoint> by places {
        var walks = 0
        override fun iterator(): Iterator<DiscoveryPoint> = places.iterator().also { walks++ }
    }

    private companion object {
        const val VERSION = "100:test"
    }
}
