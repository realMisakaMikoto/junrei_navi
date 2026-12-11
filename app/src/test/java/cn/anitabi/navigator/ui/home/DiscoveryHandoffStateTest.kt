package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryDeparted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryHandoffStateTest {
    private val tokyo = GeoPoint(35.68, 139.77)
    private val shanghai = GeoPoint(31.23, 121.47)
    private val request = HandoffRequest(MapProvider.GOOGLE, MapProvider.AMAP, fromShowing = true, toAvailable = true,
        motionEnabled = true, destination = HandoffDestination(shanghai, 16f))
    private val bridge = DiscoveryCameraPosition(GeoPoint(33.0, 130.0), 5f)

    @Test fun aSwitchAnimatesOnlyBetweenTwoLiveMapsTowardsAPlaceWithMotionOn() {
        assertNotNull(startHandoff(1, request))
        assertNull(startHandoff(1, request.copy(destination = null)))
        assertNull(startHandoff(1, request.copy(to = MapProvider.GOOGLE)))
        assertNull(startHandoff(1, request.copy(fromShowing = false)))
        assertNull(startHandoff(1, request.copy(toAvailable = false)))
        assertNull(startHandoff(1, request.copy(motionEnabled = false)))
    }

    @Test fun theLeavingMapShowsUntilItHasReportedAndTheCommandWaitsForTheNewMap() {
        val departing = requireNotNull(startHandoff(7, request))
        assertEquals(MapProvider.GOOGLE, departing.shownProvider)
        assertTrue(!departing.releasesCommand)
        val covering = requireNotNull(departing.departed(7, bridge))
        assertEquals(HandoffStage.COVERING, covering.stage)
        assertEquals(MapProvider.AMAP, covering.shownProvider)
        assertEquals(bridge, covering.bridge)
        assertTrue(!covering.releasesCommand)
        val revealing = covering.arrived(7)
        assertEquals(HandoffStage.REVEALING, revealing.stage)
        assertTrue(revealing.releasesCommand)
        assertNull(revealing.revealed(7))
    }

    @Test fun lateOrForeignReportsChangeNothing() {
        val departing = requireNotNull(startHandoff(7, request))
        assertSame(departing, departing.departed(6, bridge))
        assertSame(departing, departing.arrived(7))
        assertSame(departing, departing.revealed(7))
        val covering = requireNotNull(departing.departed(7, bridge))
        assertSame(covering, covering.departed(7, bridge))
        assertSame(covering, covering.arrived(8))
    }

    @Test fun aDepartureWithoutAPlaceToOpenAtEndsTheSwitch() {
        assertNull(requireNotNull(startHandoff(3, request)).departed(3, null))
    }

    @Test fun destinationsFollowTheCommand() {
        val places = mapOf("a" to tokyo, "b" to GeoPoint(34.69, 135.50))
        val lookup = { id: String -> places[id] }
        val every = { places.values.toList() }
        assertEquals(HandoffDestination(shanghai, 14f),
            handoffDestination(DiscoveryCameraCommand.Locate(1, shanghai, zoom = 14f, animate = true), lookup, every))
        assertEquals(15f, handoffDestination(DiscoveryCameraCommand.Locate(1, shanghai), lookup, every)?.zoom)
        assertEquals(HandoffDestination(tokyo, 15f), handoffDestination(DiscoveryCameraCommand.Focus(1, "a"), lookup, every))
        assertNull(handoffDestination(DiscoveryCameraCommand.Focus(1, "missing"), lookup, every))
        val fitSome = requireNotNull(handoffDestination(DiscoveryCameraCommand.FitAll(1, setOf("a", "b")), lookup, every))
        val fitAll = requireNotNull(handoffDestination(DiscoveryCameraCommand.FitAll(1, null), lookup, every))
        assertEquals(fitSome, fitAll)
        assertEquals((139.77 + 135.50) / 2, fitAll.coordinate.longitude, 1e-9)
        assertNull(handoffDestination(DiscoveryCameraCommand.FitAll(1, setOf("missing")), lookup, every))
        assertNull(handoffDestination(DiscoveryCameraCommand.Restore(1, bridge), lookup, every))
        assertNull(handoffDestination(DiscoveryCameraCommand.ResetBearing(1), lookup, every))
        assertNull(handoffDestination(null, lookup, every))
    }

    @Test fun boundsCentresAreTakenOnTheMapPlane() {
        val centre = requireNotNull(centreOf(listOf(GeoPoint(0.0, 110.0), GeoPoint(60.0, 120.0))))
        assertEquals(115.0, centre.longitude, 1e-9)
        // Mercator stretches the north, so the plane's centre lies north of the mean latitude.
        assertTrue(centre.latitude > 30.0 && centre.latitude < 60.0)
        assertNull(centreOf(emptyList()))
    }

    @Test fun theControllerShowsTheLeavingMapThenTheNewOneAndSettles() {
        val controller = ProviderHandoffController(MapProvider.GOOGLE)
        assertEquals(MapProvider.GOOGLE, controller.follow(MapProvider.GOOGLE) { error("No switch") })
        assertEquals(MapProvider.GOOGLE, controller.follow(MapProvider.AMAP) { request })
        val sequence = requireNotNull(controller.handoff).sequence
        val departure = requireNotNull(controller.mapPart()?.departure)
        assertEquals(shanghai, departure.destination)
        assertNull(controller.mapPart()?.arrival)
        controller.departed(DiscoveryDeparted(sequence, bridge, null))
        assertEquals(MapProvider.AMAP, controller.follow(MapProvider.AMAP) { error("No switch") })
        assertEquals(bridge, controller.mapPart()?.arrival?.camera)
        assertNull(controller.mapPart()?.departure)
        controller.arrived(sequence)
        controller.revealed(sequence)
        assertNull(controller.handoff)
        assertNull(controller.mapPart())
    }

    @Test fun aGestureOrASecondSwitchGoesStraightToTheMapAskedFor() {
        val controller = ProviderHandoffController(MapProvider.GOOGLE)
        controller.follow(MapProvider.AMAP) { request }
        assertEquals(MapProvider.GOOGLE, controller.follow(MapProvider.GOOGLE) { error("Must not animate a second switch") })
        assertNull(controller.handoff)
        controller.follow(MapProvider.AMAP) { request }
        controller.abandon(sequence = 99)
        assertNotNull("Another switch's timer leaves this one running", controller.handoff)
        controller.abandon()
        assertNull(controller.handoff)
        assertEquals(MapProvider.AMAP, controller.follow(MapProvider.AMAP) { error("No switch") })
    }

    @Test fun aSwitchThatCannotAnimateIsImmediate() {
        val controller = ProviderHandoffController(MapProvider.GOOGLE)
        assertEquals(MapProvider.AMAP, controller.follow(MapProvider.AMAP) { request.copy(motionEnabled = false) })
        assertNull(controller.handoff)
    }
}
