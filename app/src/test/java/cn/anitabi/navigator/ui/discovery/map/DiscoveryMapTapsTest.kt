package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a tap on a mark or a dot opens, with made-up places on a flat map. */
class DiscoveryMapTapsTest {
    private val spot = GeoPoint(35.0, 139.0)
    private val map = FakeDiscoveryMap(DiscoveryCameraPosition(spot, 15f))
    private val session = DiscoveryMapSession(map) { 0L }
    private val opened = mutableListOf<Any>()
    private val events = DiscoveryMapEvents(
        onVisibleIdsChanged = {},
        onPointClick = { opened.add(it) }, onOverlapClick = { opened.add(it) }, onSubjectClick = { opened.add(it) },
        onCameraChanged = {}, onManualMove = {}, onUnavailable = { throw AssertionError("The map must not count as broken") },
        onCameraCommandApplied = { _, _ -> }, onViewportInvalidated = {}, onViewportCalculated = { _, _ -> false },
    )

    /** Draws a dot for each of [places]; of two on one spot the later id is on top. */
    private fun draw(vararg places: Pair<String, GeoPoint>): Map<String, GeoPoint> {
        val dots = DiscoveryDotSnapshot.build(places.map { (id, at) -> DiscoveryDotInput(id, 1, at, colorArgb = 1) })
        session.dots.show(DiscoveryDotSource(dots, strokeColor = 0), DiscoveryDotLayerKey(dots.signature, dark = false))
        return places.toMap()
    }

    private fun tapMark(id: String, places: Map<String, GeoPoint>) = session.openMarker(pointMarkerId(id), places, 1f, events)

    @Test fun theMarkOfAPlaceOnASharedSpotOffersAllOfThem() {
        val places = draw("1::a" to spot, "1::b" to spot, "2::c" to GeoPoint(35.0, 139.0005))
        tapMark("1::a", places)
        assertEquals("As a tap on their dots does", listOf(listOf("1::b", "1::a")), opened)
        session.openTap(map.project(spot), places, 1f, events)
        assertEquals(opened.first(), opened.last())
    }

    @Test fun theMarkOfAPlaceOfItsOwnOpensIt() {
        tapMark("1::a", draw("1::a" to spot, "2::c" to GeoPoint(35.0, 139.0005)))
        assertEquals(listOf("1::a"), opened)
    }

    @Test fun overlappingPinsAreOfferedTogetherEvenBeforeMaximumZoom() {
        // A pixel and a half apart at the closest zoom, far less than one before.
        val places = draw("1::a" to spot, "1::b" to GeoPoint(35.0, 139.000001))
        tapMark("1::a", places)
        assertEquals(setOf("1::a", "1::b"), (opened.single() as List<*>).toSet())
        opened.clear()
        map.view = map.view.copy(zoom = map.maxZoom)
        tapMark("1::a", places)
        assertEquals(setOf("1::a", "1::b"), (opened.single() as List<*>).toSet())
    }

    @Test fun aMarkWhoseDotIsNotDrawnYetOpensItsPlace() {
        tapMark("1::a", emptyMap())
        tapMark("1::a", mapOf("1::a" to spot))
        assertEquals(listOf("1::a", "1::a"), opened)
    }

    @Test fun theFirstThirtyTwoCandidatesCannotHideTheRestOfAStack() {
        val ids = List(180) { it.toString().padStart(3, '0') }
        val places = draw(*ids.map { it to spot }.toTypedArray())
        session.openTap(map.project(spot), places, 1f, events)
        tapMark(ids.first(), places)
        assertEquals(listOf(ids.reversed(), ids.reversed()), opened)
    }

    @Test fun theBatchIsAuthoritativeForHitsAndAReplacedBatchHasNoStaleHits() {
        val places = draw("a" to spot, "b" to spot)
        val dots = session.dots.snapshot
        val at = ScreenPoint(60f, 100f)
        var frame = DiscoveryDotFrame(dots, dots.ids.mapIndexed { i, id -> DiscoveryTapCandidate(id, at, i, spot) })
        val noInverse = object : DiscoveryMapAdapter by map {
            override val screenDots get() = frame
            override fun fromScreen(point: ScreenPoint): GeoPoint? = error("No supported inverse projection")
            override fun project(displayCoordinate: GeoPoint): ScreenPoint = error("Hit only the rendered frame")
        }
        val active = DiscoveryMapSession(noInverse) { 0L }
        active.dots.show(DiscoveryDotSource(dots, 0), DiscoveryDotLayerKey(dots.signature, false))
        fun both() {
            active.openTap(at, places, 2f, events)
            active.openMarker(pointMarkerId("a"), places, 2f, events)
        }
        both()
        frame = DiscoveryDotFrame.EMPTY
        both()
        assertEquals(listOf(listOf("b", "a"), listOf("b", "a")), opened)
    }

    @Test fun aCoverOpensItsWork() {
        session.openMarker(workMarkerId(7), draw("7::a" to spot), 1f, events)
        session.openMarker("something else", emptyMap(), 1f, events)
        assertEquals(listOf<Any>(7L), opened)
    }
}
