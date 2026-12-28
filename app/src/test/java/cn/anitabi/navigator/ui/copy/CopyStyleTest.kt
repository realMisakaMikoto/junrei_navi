package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.network.QuotaStop
import cn.anitabi.navigator.security.KeyFormatProblem
import cn.anitabi.navigator.security.KeyService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Modifier
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Keeps UI copy plain: no jargon, no exclamation, no emoji, no chatty particles. */
class CopyStyleTest {
    private val objects: List<Any> = listOf(
        CommonCopy, HomeCopy, SearchCopy, WorkCopy, ScopeCopy, PointCopy, TripCopy, TripsCopy,
        PlannerCopy, PreviewCopy, OrderCopy, RouteMapCopy, NavigationCopy, GuidanceCopy, FutureStopsCopy, SavedTripCopy, SettingsCopy, UpdateCopy, WelcomeCopy, PermissionCopy,
        KeyCopy, MessageCopy, RouteErrorCopy, DraftCopy, ImageCopy, MapCopy, TransitCopy, ExternalMapCopy,
        NavigationMessageCopy, RouteTextCopy, SheetCopy,
    )

    private fun constants(): Map<String, String> = objects.flatMap { obj ->
        obj.javaClass.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .map { field -> field.isAccessible = true; "${obj.javaClass.simpleName}.${field.name}" to field.get(null) as String }
    }.toMap()

    private fun formatted(): Map<String, String> = mapOf(
        "points" to CommonCopy.points(12),
        "works" to CommonCopy.works(3),
        "trips" to CommonCopy.trips(2),
        "episode" to CommonCopy.episode(3),
        "straight" to CommonCopy.straightDistance(1_234.0),
        "duration" to CommonCopy.duration(130),
        "bangumi" to SearchCopy.searchBangumi("海街"),
        "empty" to SearchCopy.empty("海街"),
        "searchWorks" to SearchCopy.works(2),
        "searchCities" to SearchCopy.cities(1),
        "searchPoints" to SearchCopy.points(12),
        "searchAllWorks" to SearchCopy.allWorks(12),
        "searchAllCities" to SearchCopy.allCities(12),
        "searchAllPoints" to SearchCopy.allPoints(12),
        "searchFound" to SearchCopy.found(2, 1, 12),
        "searchBangumiWorks" to SearchCopy.bangumiWorks(2),
        "searchBangumiEmpty" to SearchCopy.bangumiEmpty("海街"),
        "searchBangumiFound" to SearchCopy.bangumiFound(2),
        "addedAll" to WorkCopy.addedAll(9),
        "removedAll" to WorkCopy.removedAll(9),
        "series" to ScopeCopy.series(4),
        "scopePill" to ScopeCopy.pill(3),
        "source" to PointCopy.source("anitabi"),
        "overlap" to PointCopy.overlap(2),
        "clearBody" to TripCopy.clearBody(3),
        "pill" to TripCopy.pill(3),
        "tripsProgress" to TripsCopy.progress(3, 7),
        "tripsUnreadable" to TripsCopy.unreadable(2),
        "tripsReplace" to SavedTripCopy.replaceBody(4),
        "stay" to PlannerCopy.stay(15),
        "noStay" to PlannerCopy.stay(0),
        "orderPosition" to OrderCopy.position(3, 7),
        "departAt" to PlannerCopy.departAt("明天 09:00"),
        "arriveBefore" to PlannerCopy.arriveBefore("明天 09:00"),
        "passed" to PlannerCopy.passed("今天 09:00 出发"),
        "lookingUp" to PlannerCopy.lookingUp(1, 3),
        "rideGone" to PreviewCopy.rideGone("09:12"),
        "navLeg" to NavigationCopy.leg(2, 5),
        "navRemainingRoute" to NavigationCopy.remainingRoute(CommonCopy.distance(850.0)),
        "navPlatform" to NavigationCopy.platform("A"),
        "navBusArrival" to NavigationCopy.busArrival(3),
        "navBusArrivalSoon" to NavigationCopy.busArrival(null),
        "navUpdatedAt" to NavigationCopy.updatedAt("09:04"),
        "navProgress" to NavigationCopy.progress(1, 3),
        "navArrivedAt" to NavigationCopy.arrivedAt("海港站"),
        "navNextStop" to NavigationCopy.nextStop("海港站"),
        "navArrival" to NavigationCopy.arrival("12:27"),
        "navLocalTime" to NavigationCopy.localTime("12:27"),
        "navAbout" to NavigationCopy.about(CommonCopy.duration(35)),
        "navBoardAt" to NavigationCopy.boardAt("海港站"),
        "navDone" to NavigationCopy.done(1, 3),
        "editFromRoute" to FutureStopsCopy.fromRoute(CommonCopy.distance(320.0)),
        "guideArrive" to GuidanceCopy.arriveAt("海港站"),
        "guideWalk" to GuidanceCopy.walkTo("海港站"),
        "guideHead" to GuidanceCopy.headTo("海港站"),
        "guideTaxi" to GuidanceCopy.taxiTo("海港站"),
        "guideRide" to GuidanceCopy.ride(TransitCopy.towards("灯塔"), TransitCopy.rideStops(4), "海港站"),
        "guideRideOnly" to GuidanceCopy.ride(null, null, "海港站"),
        "guideDeparts" to GuidanceCopy.departs("10:27"),
        "segment" to RouteErrorCopy.segment(2, 5),
        "segmentMissing" to RouteErrorCopy.segmentMissing(2, 5),
        "latitude" to RouteErrorCopy.latitude("35.000000"),
        "longitude" to RouteErrorCopy.longitude("139.000000"),
        "transitLeaves" to TransitCopy.leaves("10:27"),
        "transitCount" to TransitCopy.count(4),
        "transitRides" to TransitCopy.rides(2),
        "transitMore" to TransitCopy.moreRides(7),
        "transitGoTo" to TransitCopy.goTo("海港站"),
        "transitAbout" to TransitCopy.about(CommonCopy.duration(8), CommonCopy.distance(600.0)),
        "transitTowards" to TransitCopy.towards("海港站"),
        "transitRideStops" to TransitCopy.rideStops(4),
        "transitLate" to TransitCopy.late(3, "08:37"),
        "transitEarly" to TransitCopy.early(1, "08:37"),
        "transitLateBy" to TransitCopy.lateBy(3),
        "transitEarlyBy" to TransitCopy.earlyBy(1),
        "transitLater" to TransitCopy.later("08:55、09:10"),
        "transitWait" to TransitCopy.waitAtMost("9 分"),
        "transitEntrance" to TransitCopy.entrance("中央口"),
        "transitExit" to TransitCopy.exit("南口"),
        "transitUpdated" to TransitCopy.updated("08:37"),
        "placesCurrent" to SettingsCopy.placesCurrent("今天 14:05"),
        "aboutVersion" to SettingsCopy.version("0.4.2"),
        "updateAvailable" to UpdateCopy.available("0.4.2", 53),
        "updateDownloading" to UpdateCopy.downloading(42),
        "updateReady" to UpdateCopy.ready("0.4.2"),
    ) + TurnKind.entries.flatMap { turn ->
        listOf(
            "turn$turn" to GuidanceCopy.turn(turn),
            "then$turn" to GuidanceCopy.then(turn),
            "inDistance$turn" to GuidanceCopy.inDistance(CommonCopy.distance(120.0), GuidanceCopy.turn(turn)),
        )
    } + ExternalMapApp.entries.flatMap { app ->
        listOf(
            "externalName$app" to ExternalMapCopy.name(app),
            "externalPreview$app" to ExternalMapCopy.preview(app),
            "externalOpenIn$app" to ExternalMapCopy.openIn(app),
            "externalPlannedBy$app" to ExternalMapCopy.plannedBy(app),
            "externalFailed$app" to ExternalMapCopy.failed(app),
            "externalHeading$app" to ExternalMapCopy.heading("海港站", app),
        )
    } + mapOf(
        "externalArriving" to ExternalMapCopy.arriving("海港站"),
        "externalWasNear" to ExternalMapCopy.wasNear("海港站"),
        "externalStaying" to ExternalMapCopy.staying("海港站"),
        "externalReached" to ExternalMapCopy.reached("海港站"),
        "externalTarget" to ExternalMapCopy.overlayTarget("海港站"),
        "externalSummary" to ExternalMapCopy.overlaySummary(1, 3, CommonCopy.distance(850.0)),
    ) + days() + routeService() + navigationMessages()

    private fun days(): Map<String, String> {
        val today = LocalDate.of(2027, 1, 1)
        return listOf(today, today.minusDays(1), today.plusDays(1), today.plusMonths(1), today.plusYears(1))
            .associate { "day$it" to CommonCopy.day(it, today) }
    }

    private fun navigationMessages(): Map<String, String> = mapOf(
        "routeTake" to RouteTextCopy.take("山手线"),
        "routeTowards" to RouteTextCopy.towards("山手线", "海港站"),
        "messageWayToStart" to NavigationMessageCopy.planningWayTo("神社前"),
        "messageNoWayToStart" to NavigationMessageCopy.noWayTo("神社前"),
        "messageDistance" to NavigationMessageCopy.inDistance(CommonCopy.distance(120.0), GuidanceCopy.turn(TurnKind.LEFT)),
        "messageRide" to NavigationMessageCopy.ride("山手线", "海港站", "神社前"),
        "messageRideUnknown" to NavigationMessageCopy.ride(null, null, null),
        "messageGetOff" to NavigationMessageCopy.getOffAt("海港站"),
        "messageGetOffSomewhere" to NavigationMessageCopy.getOffAt(null),
    )

    private fun routeService(): Map<String, String> = mapOf(
        "keyFilled" to KeyCopy.filled("ab12"),
        "keyUsed" to KeyCopy.used(12, 9_000),
        "serverAll" to KeyCopy.serverWorks(MapProvider.entries.toSet()),
        "serverSome" to KeyCopy.serverWorks(setOf(MapProvider.AMAP)),
        "serverNone" to KeyCopy.serverWorks(emptySet()),
    ) + KeyService.entries.flatMap { service ->
        listOf(
            "keyUse$service" to KeyCopy.use(service),
            "keyDelete$service" to KeyCopy.deleteTitle(service),
            "keyDeleteBody$service" to KeyCopy.deleteBody(service),
            "keyUnreachable$service" to KeyCopy.unreachable(service),
            "keyMissing$service" to KeyCopy.missing(service),
        ) + KeyProblem.entries.map { "keyRejected$service$it" to KeyCopy.rejected(service, it) }
    } + OwnServerProblem.entries.flatMap { problem ->
        (MapProvider.entries + null).map { "ownServer$problem$it" to KeyCopy.ownServer(problem, it, RESETS) }
    } + (MapProvider.entries + null).map { "quota$it" to RouteErrorCopy.quota(it, RESETS) } + mapOf(
        "quotaGoogleMonth" to KeyCopy.googleMonthUsed(RESETS.googleMonth),
        "quotaTransitousDay" to KeyCopy.transitousDayUsed(RESETS.day),
    ) + RouteSource.entries.flatMap { listOf("source$it" to KeyCopy.name(it), "sourceUse$it" to KeyCopy.use(it)) } +
        KeyFormatProblem.entries.map { "keyRefused$it" to KeyCopy.refused(it) } + keyFailures()

    /** What is said in place of a route, and under a key that was tested, when something stopped the request. */
    private fun keyFailures(): Map<String, String> {
        val quotas = (MapProvider.entries + null).flatMap { provider -> QuotaStop.entries.map { ApiException.QuotaExhausted(provider, it) } }
        val others = listOf(
            ApiException.KeyMissing(KeyService.GOOGLE),
            ApiException.KeyRejected(KeyService.GOOGLE, KeyProblem.INVALID),
            ApiException.OwnServer(OwnServerProblem.QUOTA, MapProvider.GOOGLE),
            ApiException.Network(IOException()),
            ApiException.RateLimited(),
            ApiException.ClientUpgradeRequired(),
            ApiException.NoRoute(),
        )
        return (quotas + others).flatMapIndexed { index, failure ->
            listOfNotNull(
                keyFailureMessage(failure, NOW)?.let { "keyFailure$index" to it },
                "keyTest$index" to keyTestMessage(KeyService.GOOGLE, failure),
            )
        }.toMap()
    }

    private val banned = listOf(
        "索引", "核对", "发现数据", "提供方", "数据源", "缓存", "版本", "SDK",
        "智能", "一键", "轻松", "您", "哦", "呢", "啦", "成功", "!", "！",
    )

    /** The page about the app may name its version. */
    private val allowed = mapOf("aboutVersion" to "版本")

    @Test
    fun copyIsNotEmpty() {
        assertTrue(constants().size > 100)
    }

    @Test
    fun noBannedWordsOrPunctuation() {
        for ((key, text) in constants() + formatted()) {
            for (word in banned) assertTrue("$key contains '$word': $text", !text.contains(word) || allowed[key] == word)
            assertTrue("$key ends with a period: $text", !text.endsWith("。") && !text.endsWith("."))
            assertTrue("$key has surrounding spaces: '$text'", text == text.trim())
        }
    }

    @Test
    fun theServerTestReadsNaturally() {
        assertEquals("连上了，Google、高德、Transitous 都能用", KeyCopy.serverWorks(MapProvider.entries.toSet()))
        assertEquals("连上了，能用：高德；没开通：Google、Transitous", KeyCopy.serverWorks(setOf(MapProvider.AMAP)))
        assertEquals("连上了，能用：高德；没开通：Google、Transitous", KeyCopy.serverWorks(setOf(MapProvider.AMAP, MapProvider.BAIDU)))
        assertEquals("百度地图", KeyCopy.name(MapProvider.BAIDU))
        for ((key, text) in routeService()) {
            assertTrue("$key has a space before a mark: $text", !Regex(" [，；：、]").containsMatchIn(text))
        }
    }

    @Test
    fun noEmoji() {
        for ((key, text) in constants() + formatted()) {
            val emoji = text.codePoints().anyMatch { it >= 0x1F000 || it in 0x2600..0x27BF }
            assertTrue("$key contains emoji: $text", !emoji)
        }
    }

    @Test
    fun unitsReadNaturally() {
        assertEquals("800 米", CommonCopy.distance(796.0))
        assertEquals("1.2 公里", CommonCopy.distance(1_234.0))
        assertEquals("990 米", CommonCopy.distance(994.0))
        assertEquals("1.0 公里", CommonCopy.distance(996.0))
        assertEquals("120 公里", CommonCopy.distance(120_400.0))
        assertEquals("直线 1.2 公里", CommonCopy.straightDistance(1_234.0))
        assertEquals("8 分", CommonCopy.duration(8))
        assertEquals("1 分", CommonCopy.duration(0))
        assertEquals("1 小时 20 分", CommonCopy.travelTime(4_790.0))
        assertEquals("2 小时", CommonCopy.duration(120))
        assertEquals("2 小时 10 分", CommonCopy.duration(130))
        assertEquals("EP03 08:12", CommonCopy.episodeBadge(3, 492))
        assertEquals("EP03", CommonCopy.episodeBadge(3, null))
        assertEquals(null, CommonCopy.episodeBadge(null, null))
        assertEquals("1:02:03", CommonCopy.timecode(3_723))
    }

    @Test
    fun theLabelsCiLooksForStayAsTheyAre() {
        assertEquals("初次使用设置", WelcomeCopy.LABEL)
        assertTrue("Google Maps" in NavigationCopy.SOURCE_GOOGLE)
    }

    private companion object {
        val NOW: ZonedDateTime = ZonedDateTime.of(2027, 1, 1, 9, 0, 0, 0, ZoneOffset.ofHours(9))
        val RESETS = QuotaResets(day = "明天 09:00", month = "2027年1月1日", googleMonth = "2027年1月1日 17:00")
    }
}
