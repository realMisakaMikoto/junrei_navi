package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TripRecord
import cn.anitabi.navigator.ui.discovery.DiscoveryCity
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyEntry
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyKey
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyResult
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryPanelState
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.PanelPresentation
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPoint
import cn.anitabi.navigator.ui.map.steadyHeading
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.sheet.SheetRatios
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic works and spots only; no real titles or coordinates. */
class HomeModelTest {
    private fun subject(id: Long, city: String? = null, points: List<String> = emptyList()) =
        DiscoverySubject(Anime(id, "W$id"), city = city, pointIds = points)

    private fun point(subject: Long, raw: String, episode: String? = null, group: String? = null, time: Double? = null) =
        DiscoveryPoint(subject, raw, GeoPoint(1.0, 2.0), episode = episode, groupName = group, timecodeSeconds = time)

    @Test fun aScrolledListDoesNotUndoTheStageASwipeJustChose() {
        val open = DiscoveryPanelState().open(DiscoveryPanel.Subject(1))
        // The list was last drawn in a half-open card; the swipe has opened it since.
        val swiped = open.remember(PanelPresentation(PanelDetent.EXPANDED))
        val reported = PanelPresentation(PanelDetent.HALF, firstVisibleItem = 4, scrollOffset = 12)
        assertEquals(PanelPresentation(PanelDetent.EXPANDED, 4, 12), swiped.withListPosition("subject:1", reported))
        // A layer whose stage was never changed keeps the one it reports, its own default.
        assertEquals(reported, open.withListPosition("subject:1", reported))
        assertEquals(reported, swiped.withListPosition("subject:2", reported))
    }

    @Test fun aCardSaysHowManyPlacesAreInTheTripWhileItCoversThePillThatDoes() {
        fun card(panel: DiscoveryPanel, detent: PanelDetent) =
            DiscoveryPanelState().open(panel).let { it.remember(it.presentation.copy(detent = detent)) }
        val work = DiscoveryPanel.Subject(1)
        assertTrue(showsTripRow(card(work, PanelDetent.EXPANDED), wide = false))
        assertFalse(showsTripRow(card(work, PanelDetent.HALF), wide = false))
        assertFalse(showsTripRow(card(work, PanelDetent.COLLAPSED), wide = false))
        assertFalse("a panel stands beside the map", showsTripRow(card(work, PanelDetent.EXPANDED), wide = true))
        assertTrue("search opens at its full height", showsTripRow(DiscoveryPanelState().open(DiscoveryPanel.Search), wide = false))
        listOf(DiscoveryPanel.Trip, DiscoveryPanel.Trips).forEach {
            assertFalse(it.key, showsTripRow(card(it, PanelDetent.EXPANDED), wide = false))
        }
    }

    @Test fun onlyACardThatCoversTheMapIsTuckedAwayWhenTheMapIsDragged() {
        val card = { detent: PanelDetent -> DiscoveryPanelState().remember(PanelPresentation(detent)) }
        assertTrue(makesWayForDrag(card(PanelDetent.HALF), wide = false))
        // On its side the phone shows map and card beside each other. Turned back it has the card as it was before.
        PanelDetent.entries.forEach { assertFalse(it.name, makesWayForDrag(card(it), wide = true)) }
        // What is left of the map above a fully open card is no map to look at, and a small card has made way.
        assertFalse(makesWayForDrag(card(PanelDetent.EXPANDED), wide = false))
        assertFalse(makesWayForDrag(card(PanelDetent.COLLAPSED), wide = false))
    }

    @Test fun backLowersTheFirstCardOnlyWhereItCoversTheMap() {
        val first = { detent: PanelDetent -> DiscoveryPanelState().remember(PanelPresentation(detent)) }
        assertTrue(isLoweredByBack(first(PanelDetent.EXPANDED), wide = false))
        // The map is in sight already, so Back leaves the app.
        assertFalse(isLoweredByBack(first(PanelDetent.HALF), wide = false))
        assertFalse(isLoweredByBack(first(PanelDetent.COLLAPSED), wide = false))
        assertFalse("a panel stands beside the map", isLoweredByBack(first(PanelDetent.EXPANDED), wide = true))
        // Search opens at its full height, and Back closes it like every card that lies on another one.
        assertFalse(isLoweredByBack(first(PanelDetent.EXPANDED).open(DiscoveryPanel.Search), wide = false))
    }

    @Test fun areaWorksCountsVisibleSpotsPerWorkMostFirst() {
        val points = listOf(point(1, "a"), point(1, "b"), point(2, "c"), point(2, "d"), point(2, "e"), point(3, "f"))
        val byId = points.associateBy { it.id }
        val subjects = listOf(subject(1), subject(2), subject(3)).associateBy { it.id }
        val visible = setOf("1::a", "1::b", "2::c", "2::d", "2::e", "9::unknown")
        val works = areaWorks(visible, byId, subjects)
        assertEquals(listOf(2L to 3, 1L to 2), works.map { it.subject.id to it.count })
        assertEquals(listOf(2L), areaWorks(visible, byId, subjects, limit = 1).map { it.subject.id })
    }

    @Test fun areaWorksBreaksTiesByWorkId() {
        val points = listOf(point(5, "a"), point(4, "b"))
        val works = areaWorks(setOf("5::a", "4::b"), points.associateBy { it.id }, listOf(subject(4), subject(5)).associateBy { it.id })
        assertEquals(listOf(4L, 5L), works.map { it.subject.id })
    }

    @Test fun theWorksToChooseAreGroupedWithoutRepeats() {
        val near = GeoPoint(35.0, 135.0)
        val far = GeoPoint(43.0, 141.0)
        val points = listOf(1L to near, 2L to near, 3L to far, 4L to far, 5L to near)
            .map { (work, at) -> DiscoveryPoint(work, "a", at) }
        val subjects = (1L..5L).map { subject(it, points = listOf("$it::a")) }.associateBy { it.id }
        val state = DiscoveryUiState(
            mapPoints = points.map { DiscoveryMapPoint(it.id, it.subjectId, it.coordinate, "S", 0) },
            pointsById = points.associateBy { it.id },
            pinnedSubjectIds = listOf(3, 1, 99),
            recentSubjectIds = listOf(5, 4, 3),
            camera = DiscoveryCameraPosition(near, 12f),
        )
        // Only pinned works are drawn now, and those around the camera are still offered.
        val rows = shownRows(state, subjects)
        assertEquals(listOf(3L, 1L), rows.pinned.map { it.id })
        assertEquals(listOf(2L, 5L), rows.area.map { it.id })
        assertEquals(listOf(4L), rows.recent.map { it.id })
        assertFalse(rows.isEmpty)
        assertTrue(shownRows(DiscoveryUiState(), subjects).isEmpty)
    }

    @Test fun citiesGroupWorksAndSkipBlankOrEmpty() {
        val cities = homeCities(listOf(
            subject(1, "CityA", listOf("1::a")),
            subject(2, " CityA ", listOf("2::b")),
            subject(3, "CityB", listOf("3::c")),
            subject(4, "", listOf("4::d")),
            subject(5, null, listOf("5::e")),
            subject(6, "CityC"),
        ))
        assertEquals(listOf("CityA" to 2, "CityB" to 1), cities.map { it.name to it.workCount })
        assertEquals(setOf("1::a", "2::b"), cities.first().pointIds)
        assertEquals(DiscoveryCity("CityA", setOf("1::a", "2::b"), workCount = 2), cities.first().toDiscoveryCity())
    }

    @Test fun aCityWrittenInTwoWaysIsOneCityUnderItsUsualName() {
        val works = listOf(
            subject(1, "City-A", listOf("1::a")),
            subject(2, "CityA", listOf("2::b")),
            subject(3, "CityB", listOf("3::c")),
            subject(4, "CityA ", listOf("4::d")),
        )
        val cities = homeCities(works, fold = { it.replace("-", "") })
        assertEquals(listOf("CityA" to 3, "CityB" to 1), cities.map { it.name to it.workCount })
        assertEquals(setOf("1::a", "2::b", "4::d"), cities.first().pointIds)
        assertEquals("nothing is taken for the same", listOf("CityA", "City-A", "CityB"), homeCities(works).map { it.name })
    }

    @Test fun recentWorksKeepOrderAndDropUnknown() {
        val subjects = listOf(subject(1), subject(2), subject(3)).associateBy { it.id }
        assertEquals(listOf(3L, 1L), recentWorks(listOf(3, 9, 1, 3), subjects).map { it.id })
    }

    @Test fun pushRecentMovesToFrontAndCaps() {
        assertEquals(listOf(5L, 1L, 2L, 3L, 4L), pushRecent(listOf(1, 2, 3, 4, 5), 5))
        val full = (1L..RECENT_SUBJECT_LIMIT).toList()
        val pushed = pushRecent(full, 99)
        assertEquals(RECENT_SUBJECT_LIMIT, pushed.size)
        assertEquals(99L, pushed.first())
        assertFalse(full.last() in pushed)
    }

    @Test fun tripGroupsKeepOnlySelectedSpotsPerWork() {
        fun spot(id: String) = PilgrimagePoint(id, "S-$id", GeoPoint(1.0, 2.0))
        val selection = SearchUiState(
            selectedAnimeData = linkedMapOf(
                1L to PilgrimageData(Anime(1, "One", nameCn = "Work one"), listOf(spot("a"), spot("b")), 2),
                2L to PilgrimageData(Anime(2, "Two"), listOf(spot("c")), 1),
                3L to PilgrimageData(Anime(3, "Three"), listOf(spot("d")), 1),
            ),
            selectedPointIds = setOf("1::a", "2::c"),
        )
        val groups = tripGroups(selection, onMap = emptyMap())
        assertEquals(listOf(1L, 2L), groups.map { it.subjectId })
        assertEquals("Work one", groups[0].title)
        assertEquals("Two", groups[1].title)
        assertEquals(listOf("1::a"), groups[0].points.map { it.id })
        assertEquals("S-a", groups[0].points.single().name)
    }

    @Test fun theShotsOfOnePlaceAreToldApartInTheTrip() {
        val chosen = listOf("a", "b", "c", "d", "gone").map { PilgrimagePoint(it, "Pier", GeoPoint(1.0, 2.0)) }
        val selection = SearchUiState(
            selectedAnimeData = mapOf(1L to PilgrimageData(Anime(1, "One"), chosen, chosen.size)),
            selectedPointIds = chosen.mapTo(linkedSetOf()) { "1::${it.id}" },
        )
        val onMap = listOf(
            point(1, "a", episode = "3", time = 492.0), point(1, "b", episode = "4"), point(1, "c", group = "Opening"),
            // Nobody takes this one for another, so the part of the work it is from is not named.
            point(1, "d", group = "Opening").copy(name = "Bench"),
        ).associateBy { it.id }
        val rows = tripGroups(selection, onMap).single().points
        // Nothing more is known of a place that has left the public data, and of those of a work from Bangumi.
        assertEquals(listOf("第 3 话 · 08:12", "第 4 话", "Opening", null, null), rows.map { it.shot })
    }

    @Test fun tripCheckNeedsSpotsOnOneMap() {
        val classify: (GeoPoint) -> TerritoryRegion? = { when {
            it.latitude < 10 -> TerritoryRegion.JAPAN
            it.latitude < 20 -> TerritoryRegion.MAINLAND_CHINA
            else -> null
        } }
        fun trip(vararg latitudes: Double) = latitudes.mapIndexed { i, lat -> TripPoint("1::$i", "S$i", null, GeoPoint(lat, 2.0)) }
        assertFalse(tripCheck(emptyList(), classify).canPlan)
        // One place is planned from where the user is.
        assertTrue(tripCheck(trip(1.0), classify).canPlan)
        assertTrue(tripCheck(trip(1.0, 2.0), classify).canPlan)
        assertTrue(tripCheck(trip(11.0, 12.0), classify).canPlan)
        val mixed = tripCheck(trip(1.0, 11.0), classify)
        assertTrue(mixed.mixedRegions)
        assertFalse(mixed.canPlan)
        // A spot that can not be placed is never planned together with placed ones.
        assertTrue(tripCheck(trip(1.0, 30.0), classify).mixedRegions)
        assertEquals(0, tripCheck(emptyList(), classify).count)
    }

    @Test fun groupsFollowDataOrderOrEpisodeThenTime() {
        val points = listOf(
            point(1, "a", episode = "2", group = "G2", time = 30.0),
            point(1, "b", episode = "1", group = "G1", time = 50.0),
            point(1, "c", episode = "1", group = "G2", time = 10.0),
            point(1, "d", episode = null, group = null),
            point(1, "e", episode = "SP", group = "G1"),
        )
        val byGroup = subjectGroups(points, byEpisode = false, ungrouped = "U", episodeLabel = { "E$it" })
        assertEquals(listOf("G2", "G1", "U"), byGroup.map { it.first })
        assertEquals(listOf("1::a", "1::c"), byGroup[0].second.map { it.id })
        val byEpisode = subjectGroups(points, byEpisode = true, ungrouped = "U", episodeLabel = { "E$it" })
        assertEquals(listOf("E1", "E2", "U", "SP"), byEpisode.map { it.first })
        assertEquals(listOf("1::c", "1::b"), byEpisode[0].second.map { it.id })
    }

    @Test fun episodesAreReadOnlyFromPlainNumbers() {
        assertEquals(3, episodeNumber(" 3 "))
        assertEquals(null, episodeNumber("SP"))
        assertEquals(null, episodeNumber("-1"))
        assertEquals(null, episodeNumber(null))
        assertTrue(hasEpisodes(listOf(point(1, "a", episode = "SP"))))
        assertFalse(hasEpisodes(listOf(point(1, "a", episode = " "))))
    }

    @Test fun addAllSkipsSpotsAlreadyInTheTrip() {
        val points = listOf(PilgrimagePoint("a", "A", GeoPoint(1.0, 2.0)), PilgrimagePoint("b", "B", GeoPoint(1.0, 2.0)))
        assertEquals(listOf("b"), unselectedPoints(points, 7, setOf("7::a", "8::b")).map { it.id })
    }

    @Test fun takingAWorkOutFindsAllItsSpotsAndNoneOfAnotherWork() {
        // Work 17 only ends like work 7, and "gone" is no longer in the public data.
        val selected = setOf("7::a", "17::a", "7::gone", "8::7::b")
        assertEquals(setOf("7::a", "7::gone"), chosenPointIds(7, selected))
        assertTrue(chosenPointIds(9, selected).isEmpty())
    }

    @Test fun dataStatusSaysOneThingAtATime() {
        assertEquals(HomeDataStatus.LOADING, homeDataStatus(DiscoveryState()))
        assertEquals(HomeDataStatus.LOADING, homeDataStatus(DiscoveryState(initialized = true, refreshing = true)))
        assertEquals(HomeDataStatus.FAILED, homeDataStatus(DiscoveryState(initialized = true, error = DiscoveryError.NETWORK)))
        val partial = DiscoverySnapshot("v1", 1, 10, listOf(subject(1, points = listOf("1::a"))), listOf(point(1, "a")))
        assertEquals(HomeDataStatus.OFFLINE, homeDataStatus(DiscoveryState(partial, initialized = true, error = DiscoveryError.NETWORK)))
        assertEquals(HomeDataStatus.PARTIAL, homeDataStatus(DiscoveryState(partial, initialized = true, refreshing = true)))
        assertEquals(HomeDataStatus.READY, homeDataStatus(DiscoveryState(partial.copy(endVersionVerified = true), initialized = true)))
    }

    @Test fun placesThatDidNotAllComeAreMissedAlsoWhenNothingIsWrongAnyMore() {
        val unfinished = DiscoverySnapshot("v1", 2, 1, listOf(subject(1, points = listOf("1::a"))), listOf(point(1, "a")), loadedPages = setOf(0))
        assertEquals(HomeDataStatus.INCOMPLETE, homeDataStatus(DiscoveryState(unfinished, initialized = true)))
        assertEquals(HomeDataStatus.INCOMPLETE, homeDataStatus(DiscoveryState(unfinished, initialized = true, error = DiscoveryError.CACHE)))
        // Back on the screen the update goes on at once, so its row is there from the first moment.
        assertEquals(HomeDataStatus.PARTIAL, homeDataStatus(DiscoveryState(unfinished, initialized = true, paused = true)))
    }

    @Test fun aFailedUpdateSaysWhetherThereWasAnAnswer() {
        val places = DiscoverySnapshot("v1", 1, 10, listOf(subject(1, points = listOf("1::a"))), listOf(point(1, "a")), endVersionVerified = true)
        DiscoveryError.entries.forEach { error ->
            val expected = when (error) {
                DiscoveryError.NETWORK -> HomeDataStatus.OFFLINE
                // The new places are there, they only could not be kept.
                DiscoveryError.CACHE -> HomeDataStatus.READY
                else -> HomeDataStatus.STALE
            }
            assertEquals(error.name, expected, homeDataStatus(DiscoveryState(places, initialized = true, error = error)))
        }
        val goingOn = DiscoveryState(places, initialized = true, refreshing = true, error = DiscoveryError.INVALID_DATA)
        assertEquals("one page failed, the others are still coming", HomeDataStatus.PARTIAL, homeDataStatus(goingOn))
    }

    @Test fun nearbySaysWhatIsMissingUntilThereArePlaces() {
        val here = GeoPoint(1.0, 2.0)
        val places = DiscoverySnapshot("v1", 1, 10, listOf(subject(1, points = listOf("1::a"))), listOf(point(1, "a")))
        val loaded = DiscoveryUiState(data = DiscoveryState(places, initialized = true))
        assertEquals(HomeNearby.Off, homeNearby(loaded))
        assertEquals("asked for", HomeNearby.Looking, homeNearby(loaded.copy(locating = true)))
        val found = loaded.copy(location = here)
        assertEquals("the list is not switched on yet", HomeNearby.Looking, homeNearby(found))
        assertEquals("nothing is measured yet", HomeNearby.Looking, homeNearby(found.copy(nearby = true)))
        assertEquals(HomeNearby.None, homeNearby(found.copy(nearby = true, nearbyResult = nothingNear(here))))
    }

    @Test fun nothingIsSaidAboutNearbyPlacesWhileThePhoneHasNone() {
        val here = GeoPoint(1.0, 2.0)
        val withoutPosition = DiscoveryUiState()
        val locating = withoutPosition.copy(locating = true)
        // Without places there is a result as well, and it says nothing about what is near.
        val located = withoutPosition.copy(location = here, nearby = true, nearbyResult = nothingNear(here))
        val data = mapOf(
            "read from the phone" to DiscoveryState(),
            "asked for" to DiscoveryState(initialized = true, refreshing = true),
            "without a network" to DiscoveryState(initialized = true, error = DiscoveryError.NETWORK),
        )
        data.forEach { (name, state) ->
            // Whoever switches the location on then would see the question go away and nothing come of it.
            listOf(withoutPosition, locating, located).forEach { assertEquals(name, null, homeNearby(it.copy(data = state))) }
        }
    }

    private fun nothingNear(here: GeoPoint) = DiscoveryNearbyResult(DiscoveryNearbyKey(0, here, emptySet()), emptyList())

    @Test fun nearbyListsTheNearestAndNothingFarAway() {
        val here = GeoPoint(1.0, 2.0)
        val places = DiscoverySnapshot("v1", 1, 10, listOf(subject(1, points = listOf("1::a"))), listOf(point(1, "a")))
        fun around(vararg meters: Double) = DiscoveryUiState(
            data = DiscoveryState(places, initialized = true),
            location = here,
            nearby = true,
            nearbyResult = DiscoveryNearbyResult(
                DiscoveryNearbyKey(0, here, emptySet()),
                meters.map { DiscoveryNearbyEntry("1::$it", it) },
            ),
        )
        fun distances(nearby: HomeNearby?) = (nearby as HomeNearby.Found).entries.map { it.distanceMeters }
        assertEquals(listOf(10.0, 20.0, 30.0), distances(homeNearby(around(10.0, 20.0, 30.0, 40.0))))
        assertEquals(listOf(10.0, HOME_NEARBY_METERS), distances(homeNearby(around(10.0, HOME_NEARBY_METERS, HOME_NEARBY_METERS + 1))))
        assertEquals(HomeNearby.None, homeNearby(around(2_000_000.0)))
    }

    @Test fun everyLayerHasItsOwnCardRatio() {
        val panels = listOf(
            DiscoveryPanel.Overview, DiscoveryPanel.Search, DiscoveryPanel.Subject(1), DiscoveryPanel.RemoteWork(1),
            DiscoveryPanel.Point("1::a"), DiscoveryPanel.Overlap, DiscoveryPanel.Trip, DiscoveryPanel.Trips,
            DiscoveryPanel.Shown,
        )
        panels.forEach { assertTrue(it.key, SheetRatios.of(it.layerKind()) != SheetRatios.DEFAULT) }
    }

    @Test fun ongoingTripShowsRunningProgressAndHidesFinishedOnes() {
        val stops = listOf("a", "b", "c").map { PilgrimagePoint(it, "S-$it", GeoPoint(1.0, 2.0)) }
        val plan = TourPlan(
            id = "t", anime = Anime(7, "W7", nameCn = "W7-cn"), selectedPoints = stops, orderedPoints = stops,
            legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
            endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(),
        )
        fun progress(state: NavigationState) = NavigationProgress("t", completedPointIds = setOf("a"), state = state)

        assertEquals(null, ongoingTrip(NavigationRuntimeState()))
        assertEquals(OngoingTrip("t", "W7-cn", done = 1, total = 3),
            ongoingTrip(NavigationRuntimeState(plan = plan, progress = progress(NavigationState.NAVIGATING), isRunning = true)))
        assertEquals(
            OngoingTrip("t", "W7-cn", done = 0, total = 3, isUnderWay = false, isUnstarted = true),
            ongoingTrip(NavigationRuntimeState(plan = plan)),
        )
        assertEquals(null, ongoingTrip(NavigationRuntimeState(plan = plan, progress = progress(NavigationState.COMPLETED))))
        assertEquals(null, ongoingTrip(NavigationRuntimeState(plan = plan, progress = progress(NavigationState.ENDED))))
        assertEquals("W7", ongoingTrip(NavigationRuntimeState(plan = plan.copy(anime = Anime(7, "W7"))))?.title)
    }

    @Test fun aTripEndedOnItsScreenLeavesTheHomeScreen() {
        val stops = listOf("a", "b").map { PilgrimagePoint(it, "S-$it", GeoPoint(1.0, 2.0)) }
        val plan = TourPlan(
            id = "t", anime = Anime(7, "W7"), selectedPoints = stops, orderedPoints = stops,
            legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
            endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(),
        )
        val stopped = NavigationRuntimeState(
            plan = plan,
            // What "结束" leaves: the progress is saved as planned, with the place reached.
            progress = NavigationProgress("t", completedPointIds = setOf("a"), state = NavigationState.PLANNED),
            isRunning = false,
        )

        // "结束" keeps the trip in 我的行程 to go on later; home no longer calls it under way.
        assertEquals(null, ongoingTrip(stopped))
        // A trip that could not be saved or restored still leads back to its message.
        assertEquals("W7", ongoingTrip(stopped.copy(errorMessage = "x"))?.title)
        // One that is about to go on is under way again, and its page can not start it a second time.
        assertEquals(OngoingTrip("t", "W7", done = 1, total = 2), ongoingTrip(stopped.copy(isPreparing = true)))
        // A new route is being asked for: guidance goes on.
        assertEquals(OngoingTrip("t", "W7", done = 1, total = 2), ongoingTrip(stopped.copy(isRerouting = true)))
        // A trip in a map app is ended the same way. A paused one waits on its own card.
        val inMapApp = stopped.copy(plan = plan.copy(externalMap = ExternalMapApp.AMAP))
        assertEquals(null, ongoingTrip(inMapApp))
        val paused = NavigationProgress("t", completedPointIds = setOf("a"), state = NavigationState.NAVIGATING, isPaused = true)
        assertEquals(OngoingTrip("t", "W7", done = 1, total = 2, isPaused = true), ongoingTrip(inMapApp.copy(progress = paused)))
    }

    @Test fun theRowSaysWhatTheTripInHandIsAt() {
        val trip = OngoingTrip("t", "W7", done = 2, total = 6)
        assertEquals("正在巡礼 · 已到 2 / 6", ongoingStatus(trip))
        assertEquals("已暂停 · 已到 2 / 6", ongoingStatus(trip.copy(isPaused = true)))
        assertEquals("没走完 · 已到 2 / 6", ongoingStatus(trip.copy(isUnderWay = false)))
    }

    @Test fun aTripThatCouldNotBeginStillWaitsToBeStarted() {
        val stops = listOf("a", "b").mapIndexed { index, id -> PilgrimagePoint(id, "S-$id", GeoPoint(1.0, index.toDouble())) }
        val plan = TourPlan(
            id = "t", anime = Anime(7, "W7"), selectedPoints = stops, orderedPoints = stops,
            legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
            endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = stops[0].coordinate,
        )
        fun wordsFor(vararg reached: String): String? = ongoingTrip(
            NavigationRuntimeState(plan = plan, progress = NavigationProgress("t", completedPointIds = setOf(*reached)), errorMessage = "x"),
        )?.let(::ongoingStatus)

        assertEquals("待出发 · 2 个地点", wordsFor())
        // The service counts the start as reached while it gets ready, wherever the user is.
        assertEquals("待出发 · 2 个地点", wordsFor("a"))
        assertEquals("没走完 · 已到 2 / 2", wordsFor("a", "b"))
    }

    @Test fun theTripUnderWayIsListedOnce() {
        val trips = listOf("a", "b").map { id -> record(id) }
        val ongoing = OngoingTrip("a", "W7", done = 0, total = 1)

        assertEquals(trips, tripsBelow(null, trips))
        assertEquals(listOf(trips[1]), tripsBelow(ongoing, trips))
        assertEquals(listOf(trips[1]), tripsBelow(ongoing.copy(isPaused = true), trips))
        // One that could not go on has only a message there; its own page is the place to delete it.
        assertEquals(trips, tripsBelow(ongoing.copy(isUnderWay = false), trips))
    }

    private fun record(id: String): TripRecord {
        val stops = listOf(PilgrimagePoint("s", "S", GeoPoint(1.0, 2.0)))
        val plan = TourPlan(
            id = id, anime = Anime(7, "W7"), selectedPoints = stops, orderedPoints = stops,
            legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
            endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(),
        )
        return TripRecord(SavedTour(StoredTourV2.from(plan, null), plan, null, routeNeedsRefresh = true), savedAtEpochMillis = 0L)
    }

    @Test
    fun headingIgnoresSensorNoiseButFollowsRealTurns() {
        assertEquals(10f, steadyHeading(null, 10f))
        assertEquals(null, steadyHeading(10f, null))
        // A phone lying still: tiny changes keep the shown heading.
        assertEquals(352.667f, steadyHeading(352.667f, 352.668f))
        assertEquals(352.667f, steadyHeading(352.667f, 351.0f))
        // A real turn is shown.
        assertEquals(355f, steadyHeading(352.667f, 355f))
        // Across north the shorter way round counts.
        assertEquals(359.5f, steadyHeading(359.5f, 0.5f))
        assertEquals(3f, steadyHeading(359.5f, 3f))
    }
}
