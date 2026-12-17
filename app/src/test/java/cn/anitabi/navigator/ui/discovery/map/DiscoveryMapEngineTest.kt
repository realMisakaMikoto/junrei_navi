package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.system.measureNanoTime
import java.util.concurrent.CancellationException

/** All coordinates, subjects and identities here are synthetic fixtures. */
class DiscoveryMapEngineTest {
    private val key = DiscoveryIndexKey("synthetic-v1")

    @Test fun dateLineQueryReturnsBothSidesWithoutDuplicates() {
        val fixtures = listOf(
            IndexedDiscoveryPoint("1::a", GeoPoint(1.0, 179.9)),
            IndexedDiscoveryPoint("1::b", GeoPoint(1.0, -179.9)),
            IndexedDiscoveryPoint("2::a", GeoPoint(1.0, 0.0)),
        )
        val index = DiscoverySpatialIndex(key, fixtures)
        assertEquals(setOf("1::a", "1::b"), index.query(DiscoveryGeoBounds(-2.0, 170.0, 2.0, -170.0)).map { it.id }.toSet())
        assertEquals(3, index.query(DiscoveryGeoBounds(-90.0, -180.0, 90.0, 180.0)).size)
    }

    @Test fun visibleRegionPastTheDateLineQueriesBothSides() {
        // MapLibre reports a view across the date line with a longitude past 180.
        val fixtures = listOf(
            IndexedDiscoveryPoint("1::a", GeoPoint(1.0, 179.9)),
            IndexedDiscoveryPoint("1::b", GeoPoint(1.0, -179.9)),
            IndexedDiscoveryPoint("2::a", GeoPoint(1.0, 0.0)),
        )
        val index = DiscoverySpatialIndex(key, fixtures)
        assertEquals(DiscoveryGeoBounds(-2.0, 170.0, 2.0, -170.0), visibleGeoBounds(-2.0, 170.0, 2.0, 190.0))
        assertEquals(DiscoveryGeoBounds(-2.0, 170.0, 2.0, -170.0), visibleGeoBounds(-2.0, -190.0, 2.0, -170.0))
        assertEquals(setOf("1::a", "1::b"), index.query(visibleGeoBounds(-2.0, 170.0, 2.0, 190.0)).map { it.id }.toSet())
        // A view of the whole world and more, and an ordinary one.
        assertEquals(3, index.query(visibleGeoBounds(-2.0, -200.0, 2.0, 400.0)).size)
        assertEquals(DiscoveryGeoBounds(-2.0, 10.0, 2.0, 20.0), visibleGeoBounds(-2.0, 10.0, 2.0, 20.0))
    }

    @Test fun indexMatchesBruteForceForWrappedAndOrdinaryQueries() {
        val random = Random(2718)
        val fixtures = List(10_000) { IndexedDiscoveryPoint("synthetic::$it", GeoPoint(random.nextDouble(-89.0, 89.0), random.nextDouble(-180.0, 180.0))) }
        val index = DiscoverySpatialIndex(key, fixtures)
        repeat(100) {
            val south = random.nextDouble(-89.0, 80.0)
            val north = (south + random.nextDouble(0.0, 9.0)).coerceAtMost(90.0)
            val bounds = DiscoveryGeoBounds(south, random.nextDouble(-180.0, 180.0), north, random.nextDouble(-180.0, 180.0))
            assertEquals(fixtures.filter { bounds.contains(it.coordinate) }.map { it.id }.toSet(), index.query(bounds).map { it.id }.toSet())
        }
    }

    @Test(expected = IllegalArgumentException::class) fun duplicateCompositeIdentityIsRejected() {
        DiscoverySpatialIndex(key, List(2) { IndexedDiscoveryPoint("1::same", GeoPoint(0.0, 0.0)) })
    }

    @Test fun sameBarePointIdInDifferentSubjectsIsPreserved() {
        val entries = listOf("1::same", "2::same").map { IndexedDiscoveryPoint(it, GeoPoint(0.0, 0.0)) }
        assertEquals(2, DiscoverySpatialIndex(key, entries).size)
    }

    @Test fun cameraAndDataGenerationsRejectOldResults() {
        val generation = DiscoveryRequestGeneration()
        val first = generation.next(key)
        val moved = generation.next(key)
        assertFalse(generation.accepts(first))
        assertTrue(generation.accepts(moved))
        val changedData = generation.next(key.copy(dataVersion = "synthetic-v2"))
        assertFalse(generation.accepts(moved))
        assertTrue(generation.accepts(changedData))
        generation.invalidate()
        assertFalse(generation.accepts(changedData))
    }

    @Test fun displayConversionRunsOnceAndDoesNotMutateCanonicalPrecision() {
        val source = GeoPoint(1.123456789123, 2.987654321987)
        val seen = mutableListOf<GeoPoint>()
        val cache = DiscoveryDisplayCoordinates { input ->
            seen += input
            GeoPoint(input.latitude + .01, input.longitude + .02)
        }
        val first = cache.get("synthetic::one", source)
        assertEquals(first, cache.get("synthetic::one", source.copy()))
        assertEquals(1, seen.size)
        assertEquals(source, seen.single())
        assertEquals(1.123456789123, source.latitude, 0.0)
        assertEquals(2.987654321987, source.longitude, 0.0)
        val moved = source.copy(latitude = source.latitude + .1)
        cache.get("synthetic::one", moved)
        assertEquals(2, seen.size)
        assertEquals(moved, seen.last())
        cache.retain(emptySet())
        cache.get("synthetic::one", moved)
        assertEquals(3, seen.size)
    }

    @Test fun largeIndexBuildCanBeCancelledBeforeConsumingAllEntries() {
        val source = List(100_000) { IndexedDiscoveryPoint("synthetic::$it", GeoPoint(0.0, 0.0)) }
        var checkpoints = 0
        var cancelled = false
        try {
            DiscoverySpatialIndex(key, source) {
                if (++checkpoints == 3) throw CancellationException()
            }
        } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
        assertEquals(3, checkpoints)
    }

    @Test fun tapUsesMinimumPanAndSearchUsesMeasuredVisibleCentre() {
        val content = DiscoveryMapPadding(left = 100, top = 90, right = 30, bottom = 310).content(1000, 800)
        val alreadyVisible = ScreenPoint(250f, 180f)
        assertEquals(ScreenPoint(0f, 0f), focusPan(alreadyVisible, content, true))
        assertEquals(ScreenPoint(0f, 210f), focusPan(ScreenPoint(300f, 700f), content, true))
        assertEquals(ScreenPoint(-285f, -110f), focusPan(alreadyVisible, content, false))
    }

    @Test fun oversizedPanelPaddingStillHasAValidVisibleArea() {
        val content = DiscoveryMapPadding(2000, 2000, 2000, 2000).content(400, 300)
        assertTrue(content.right > content.left)
        assertTrue(content.bottom > content.top)
        assertTrue(content.left >= 0 && content.right <= 400)
        assertTrue(content.top >= 0 && content.bottom <= 300)
    }

    @Test fun syntheticScaleBenchmarkDrawsEveryMemberIntoTiles() {
        for (size in listOf(1_000, 10_000, 100_000)) {
            val metadata = List(size) { point(it) }.associateBy { it.id }
            val source = metadata.values.map { IndexedDiscoveryPoint(it.id, it.coordinate) }
            val inputs = metadata.values.map { DiscoveryDotInput(it.id, it.subjectId, it.coordinate, it.colorArgb) }
            val runtime = Runtime.getRuntime()
            val heapBefore = runtime.totalMemory() - runtime.freeMemory()
            var index: DiscoverySpatialIndex? = null
            val indexNanos = measureNanoTime { index = DiscoverySpatialIndex(key, source) }
            var visible: List<IndexedDiscoveryPoint> = emptyList()
            val queryNanos = measureNanoTime { visible = requireNotNull(index).query(DiscoveryGeoBounds(-90.0, -180.0, 90.0, 180.0)) }
            var snapshot = DiscoveryDotSnapshot.EMPTY
            val snapshotNanos = measureNanoTime { snapshot = DiscoveryDotSnapshot.build(inputs) }
            // Zoom 3 has 64 tiles. Fixtures crowded into one cell draw as one dot.
            val dots = DiscoveryDotSource(snapshot, strokeColor = 0)
            var drawn = 0
            val tileNanos = measureNanoTime {
                for (x in 0 until 8) for (y in 0 until 8) {
                    drawn += dots.tile(x, y, 3)?.let { readDotTile(it).size } ?: 0
                }
            }
            assertEquals(size, visible.size)
            assertEquals(size, snapshot.size)
            assertTrue("every spot is drawn, none twice", drawn in 1..metadata.values.map { it.coordinate }.toSet().size)
            val heapAfter = runtime.totalMemory() - runtime.freeMemory()
            // Only aggregate synthetic metrics are emitted. JVM timings are not device frame evidence.
            println("Discovery synthetic size=$size indexMs=${indexNanos / 1_000_000} queryMs=${queryNanos / 1_000_000} snapshotMs=${snapshotNanos / 1_000_000} tilesMs=${tileNanos / 1_000_000} heapBeforeKiB=${heapBefore / 1024} heapAfterKiB=${heapAfter / 1024}")
        }
    }

    private fun point(index: Int): DiscoveryMapPoint = DiscoveryMapPoint(
        id = "subject::$index", subjectId = 1L,
        coordinate = GeoPoint((index % 170) - 85.0 + .25, (index % 350) - 175.0 + .25),
        title = "Synthetic point", colorArgb = 0xff426b62.toInt(),
        imageUrl = "https://image.anitabi.cn/synthetic-test-only.jpg",
    )
}
