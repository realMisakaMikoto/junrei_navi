package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import org.junit.Assert.*
import org.junit.Test

class OutingTest {
    private val start = GeoPoint(35.0, 139.0)
    private val hotel = personalPlace("Hotel", start)
    private val work = DiscoverySubject(Anime(11, "Fiction"))
    private val other = DiscoverySubject(Anime(12, "Other"))
    private val day = JournalDay("2030-05-01", zone = "Asia/Tokyo", start = hotel)
    private fun point(id: Int, name: String, offset: Double, show: Long = 11) =
        DiscoveryPoint(show, "$id", GeoPoint(35.0 + offset, 139.0), name = name, detailsVersion = "v")
    private val a = point(1, "Example Stage", .0009)
    private val b = point(2, "Example Stage", .0010)
    private val c = point(3, "Little Bridge", .0010)
    private val d = point(4, "Example Stage", .0040, 12)
    private val index = DiscoverySnapshot("v", 1, 20, listOf(work, other), listOf(a, b, c, d))

    @Test fun anEstimateUsesTheLivePositionWithoutSavingItAsAStop() {
        val settings = OutingRequest(day.copy(start = null).add(listOf(a.asScene(work))), works = setOf(11))
        assertNull(settings.forEstimate(null))
        val estimate = requireNotNull(settings.forEstimate(start))
        assertEquals(start, estimate.day.start?.point?.coordinate)
        assertEquals("当前位置", estimate.day.start?.name)
        val changed = GeoPoint(35.002, 139.0)
        assertEquals(changed, settings.forEstimate(changed)?.day?.start?.point?.coordinate)
        assertNull(settings.day.start)
        val draft = settings.day.draft("Day")
        assertTrue(draft.useCurrentLocation)
        assertNull(draft.startPointId)
        assertEquals(listOf(a.id), draft.selectedPoints.map { it.id })
    }

    @Test fun anExplicitStartingPointIsNotReplacedByLocation() {
        val settings = OutingRequest(day)
        assertSame(settings, settings.forEstimate(GeoPoint(35.002, 139.0)))
        assertEquals(hotel, settings.forEstimate(null)?.day?.start)
    }

    @Test fun sameVenueNeedsBothNameAndCoordinatesAndNeverChains() {
        val chain = listOf(a, a.copy(rawId = "5", coordinate = GeoPoint(35.0012,139.0)),
            a.copy(rawId = "6", coordinate = GeoPoint(35.0015,139.0)))
        assertEquals(listOf(2, 1), venueShots(chain).map { it.size })
        assertEquals(listOf(2, 1, 1), venueShots(index.points).map { it.size })
        val unknown = a.copy(name = null)
        assertEquals(2, venueShots(listOf(unknown, unknown.copy(rawId = "x"))).size)
        val crossing = a.copy(name = "交差点")
        assertEquals(2, venueShots(listOf(crossing, crossing.copy(rawId = "y"))).size)
    }

    @Test fun splittingRestoresEachShotAndSharingNeverHidesTheNextUnvisitedFrame() {
        val stops = listOf(DayStop(a.asScene(work), 10), DayStop(b.asScene(work), 25), DayStop(c.asScene(work), 8))
        val shared = day.copy(stops = stops, shareVenueTime = true)
        assertEquals(33, shared.dwell)
        assertEquals(listOf(25, 0, 8), shared.timedStops().map { it.minutes })
        val draft = shared.draft("Day")
        assertEquals(3, draft.selectedPoints.count { !it.id.startsWith("-1::") })
        assertEquals(0, draft.schedule!!.stay(b.id, 15))
        assertEquals(43, shared.copy(shareVenueTime = false).dwell)
        assertEquals(33, shared.copy(stops = listOf(stops.first().copy(status = StopStatus.REACHED)) + stops.drop(1)).dwell)
        assertEquals(43, shared.copy(stops = listOf(stops[0], stops[2], stops[1])).dwell)
        assertEquals(3, stops.map { it.id }.distinct().size)
    }

    @Test fun personalStartIsNotAWorkEvenInAMixedSelection() {
        val plan = day.add(listOf(a.asScene(work), d.asScene(other))).draft("Day")
        assertEquals("《Fiction》等 2 部作品", plan.displayAnime.nameCn)
        assertEquals("Fiction", day.add(listOf(a.asScene(work))).draft("Day").displayAnime.name)
        assertEquals("Fiction", cn.anitabi.navigator.core.model.jointWorkOf(listOf(Anime(-1,"Hotel"), work.anime)).nameCn)
    }

    @Test fun halfDayPicksNearbyDraftStopsWithoutTurningTheWholeWorkIntoRequiredVisits() {
        val far = List(112) { i -> point(200 + i, "Far $i", 4.0 + i * .01).asScene(work) }
        val draft = day.copy(stops = (far + listOf(a.asScene(work), c.asScene(work))).map { DayStop(it, required = false) })
        val request = OutingRequest(draft, available = 240, minutes = 20, includeMore = false, fromDraft = true)
        val preview = suggest(request, Journal(), index, emptyMap())
        assertTrue(preview.remaining >= 0)
        assertEquals(setOf(a.id, c.id), preview.chosen.map { it.stop.scene.id }.toSet())
        assertEquals(40, preview.day.dwell)
        assertEquals(114, preview.request.day.next.size)
        assertEquals(draft.stops.takeLast(2).map { it.id }.toSet(), preview.day.next.map { it.id }.toSet())
        val more = suggest(request.copy(includeMore = true), Journal(), index, emptyMap())
        assertTrue(more.remaining >= 0)
        assertEquals(3, more.chosen.size)
        assertEquals(3, more.chosen.distinctBy { it.stop.scene.id }.size)
        assertEquals(114, draft.next.size)
    }

    @Test fun aManuallyRequiredDraftShotAndAnExistingDayAreKeptEvenWhenTooFar() {
        val far = DayStop(point(200, "Far", 4.0).asScene(work), required = true)
        val optional = DayStop(a.asScene(work), required = false)
        val draft = day.copy(stops = listOf(far, optional))
        val request = OutingRequest(draft, available = 20, minutes = 30, fromDraft = true)
        val preview = suggest(request, Journal(), index, emptyMap())
        assertEquals(far.copy(minutes = 30), preview.day.next.single())
        assertTrue(preview.remaining < 0)
        assertEquals(preview, preview.trim())
        val saved = suggest(request.copy(fromDraft = false), Journal(), index, emptyMap())
        assertEquals(draft, saved.day)
        val limited = suggest(request.copy(day = draft.copy(stops = listOf(optional)), includeMore = false),
            Journal(), index, emptyMap())
        assertTrue(limited.chosen.isEmpty())
        assertEquals(optional.id, limited.alternatives.single().stop.id)
    }

    @Test fun rankingUsesPersonalHistoryNotSharedVisitsAndReturnsOneAngleFirst() {
        val journal = Journal(favorites = listOf(Favorite(a.asScene(work))), visits = listOf(
            Visit(c.asScene(work), Shooting.RETAKE), Visit(d.asScene(other), Shooting.RETAKE, shared = true)))
        val ask = OutingRequest(day, available = 20)
        val retakes = suggest(ask.copy(interest = Interest.RETAKE), journal, index, emptyMap())
        assertEquals(c.id, retakes.chosen.single().stop.scene.id)
        val wishes = suggest(ask.copy(interest = Interest.WISH), journal, index, emptyMap())
        assertEquals(a.id, wishes.chosen.single().stop.scene.id)
        val all = suggest(ask.copy(available = 160), journal, index, emptyMap())
        assertEquals(3, all.chosen.size)
        assertEquals(b.id, all.alternatives.single().stop.scene.id)
        assertEquals(4, all.add(all.alternatives.single()).chosen.size)
        assertTrue(suggest(ask, journal, index, emptyMap(), { false }).chosen.isEmpty())
        assertTrue(suggest(ask.copy(interest = Interest.NEW), journal, index, emptyMap()).chosen.none { it.stop.scene.id == c.id })
        assertTrue(journal.journeys.isEmpty())
    }

    @Test fun worksAndDistrictAreRealConstraintsAndOfflineFavoritesStillWork() {
        val ask = OutingRequest(day, works = setOf(12), area = "金沢")
        assertTrue(suggest(ask, Journal(), index, emptyMap()).chosen.isEmpty())
        assertEquals(d.id, suggest(ask, Journal(), index, mapOf(d.id to "横滨市金泽区", a.id to "金泽")).chosen.single().stop.scene.id)
        val journal = Journal(favorites = listOf(Favorite(c.asScene(work))))
        assertEquals(c.id, suggest(OutingRequest(day), journal, null, emptyMap()).chosen.single().stop.scene.id)
    }

    @Test fun lateStartShortensRemainingTimeWithoutPushingReturnToTomorrow() {
        val timed = day.copy(station = hotel, startsAt = "09:00", returnBy = "10:30")
        val late = java.time.Instant.parse("2030-05-01T00:50:00Z")
        val current = timed.startingNoEarlierThan(late)
        assertEquals("09:50", current.startsAt)
        assertEquals(40, OutingRequest(current).budget)
        assertEquals(timed, timed.startingNoEarlierThan(late.minusSeconds(7200)))
        val missed = late.plusSeconds(3600)
        assertEquals(timed, timed.startingNoEarlierThan(missed))
        assertTrue(timed.returnElapsed(missed))
        assertEquals("09:00", timed.startsAt)
    }

    @Test fun timeIncludesReturnAndNeverDropsRequiredStopsEvenWhenOverBudget() {
        val required = DayStop(a.asScene(work), 25, required = true)
        val optional = DayStop(d.asScene(other), 30, required = false)
        val base = day.copy(stops = listOf(required, optional), station = personalPlace("End", start),
            startsAt = "23:40", returnBy = "00:02", mode = TravelMode.TRANSIT)
        val request = OutingRequest(base)
        assertEquals(22, request.budget)
        val preview = suggest(request, Journal(), index, emptyMap())
        val trimmed = preview.trim()
        assertEquals(required, trimmed.chosen.single().stop)
        assertEquals(trimmed, trimmed.remove(trimmed.chosen.first()))
        assertTrue(trimmed.total > required.minutes)
        assertTrue(trimmed.remaining < 0)
        assertEquals(base.station, trimmed.day.station)
        assertEquals(2, base.next.size)
        assertEquals(2, trimmed.add(trimmed.alternatives.first()).chosen.size)
        assertEquals(2, preview.move(1, -1).chosen.size)
    }
}
