package cn.anitabi.navigator.data.network.baidu

import android.app.Application
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.region.FailClosedTerritoryClassifier
import cn.anitabi.navigator.core.routing.BackendRoadRoutingProvider
import cn.anitabi.navigator.core.routing.BackendTransitJourneyProvider
import cn.anitabi.navigator.core.routing.PolylineDecoder
import cn.anitabi.navigator.core.routing.RoadPlanRequest
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.TransitPlanRequest
import cn.anitabi.navigator.data.network.backend.SelectedRoutesApi
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.navigation.location.BaiduLocationEngine
import com.baidu.mapapi.RequestAuthResultListener
import com.baidu.mapapi.SDKInitializer
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in only, excluded from ordinary CI. Public test landmarks, no arbitrary user itinerary. */
class BaiduSdkLiveTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Suppress("DEPRECATION")
    private fun checkSetup(kind: String) {
        assumeTrue(!BuildConfig.BUILD_TYPE.startsWith("basemap"))
        assumeTrue(InstrumentationRegistry.getArguments().getString("baiduLive") == kind)
        assertTrue("Missing Android AK", BuildConfig.BAIDU_API_KEY_CONFIGURED)
        val info = app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        assertTrue("Missing manifest key", !info.metaData.getString("com.baidu.lbsapi.API_KEY").isNullOrBlank())
    }

    private fun report(text: String) {
        runner.sendStatus(2, Bundle().apply { putString("stream", "BAIDU_TEST $text\n") })
    }

    @Test fun routes() = runBlocking {
        checkSetup("routes")
        val auth = AtomicInteger(Int.MIN_VALUE)
        // Keep two listeners registered to exercise SDK listener iteration.
        val listener = RequestAuthResultListener { code, _ -> auth.set(code) }
        val consent = BaiduRouteConsent(true, { true }, {}, Dispatchers.Main.immediate)
        val sdk = BaiduAndroidSearch(BaiduSdkSession(AndroidBaiduInitializer(app)) { it == BaiduUse.ROUTE }) { report(it) }
        val api = BaiduSdkRoutesApi({ "test" }, true, consent, sdk::request)
        val mode = TravelMode.valueOf(InstrumentationRegistry.getArguments().getString("mode") ?: "WALK")
        val preference = TransitRoutingPreference.valueOf(
            InstrumentationRegistry.getArguments().getString("preference") ?: "RECOMMENDED",
        )
        // Beijing. A short public street route or a cross-town metro journey.
        val points = if (mode == TravelMode.TRANSIT) {
            listOf(GeoPoint(39.9918, 116.3002), GeoPoint(39.9082, 116.4548))
        } else {
            listOf(GeoPoint(39.9340, 116.3970), GeoPoint(39.9240, 116.4110))
        }
        try {
            withContext(Dispatchers.Main) {
                SDKInitializer.setAgreePrivacy(app, true)
                SDKInitializer.addAuthResultListener(listener)
            }
            val result = api.route(
                mode, points, departureTime = if (mode == TravelMode.TRANSIT) OffsetDateTime.now().toString() else null,
                transitRoutingPreference = preference, expectedProvider = MapProvider.BAIDU,
                expectedCoordinateSystem = CoordinateSystem.WGS84,
            )
            val leg = result.legs.single()
            val shape = PolylineDecoder.decode(requireNotNull(leg.encodedPolyline), precision = 5)
            val rides = leg.steps.mapNotNull { it.transit }
            val stops = rides.sumOf { it.stops.size }
            val gap = maxOf(
                TourOptimizer.haversineMeters(points.first(), shape.first()),
                TourOptimizer.haversineMeters(points.last(), shape.last()),
            )
            report("mode=$mode preference=$preference steps=${leg.steps.size} shape=${shape.size} rides=${rides.size} intermediate=$stops named=${rides.count { it.departureStop != null && it.arrivalStop != null }} endpointGapM=${gap.toInt()}")
            assertTrue(result.durationSeconds > 0 && result.distanceMeters > 0 && shape.size > 2 && gap < 500)
            if (mode == TravelMode.TRANSIT) assertTrue(rides.isNotEmpty())
            else assertTrue(leg.steps.any { !it.instruction.isNullOrBlank() })
        } catch (error: ApiException.BaiduUnavailable) {
            fail("SDK " + error.reason.name)
        } finally {
            if (auth.get() == Int.MIN_VALUE) delay(1_000)
            report("authCode=" + auth.get().takeUnless { it == Int.MIN_VALUE })
            withContext(Dispatchers.Main) {
                SDKInitializer.removeAuthResultListener(listener)
                sdk.withdraw()
            }
        }
    }

    /** Real region asset and production route conversion. No foreign supplier may even be created. */
    @Test fun plans() = runBlocking {
        checkSetup("plans")
        val classifier = FailClosedTerritoryClassifier.load { app.assets.open(it) }
        val version = requireNotNull(classifier.metadata).version
        val sdk = BaiduAndroidSearch(BaiduSdkSession(AndroidBaiduInitializer(app)) { it == BaiduUse.ROUTE }) { report(it) }
        val consent = BaiduRouteConsent(true, { true }, sdk::withdraw, Dispatchers.Main.immediate)
        var source = RouteSource.OFFICIAL
        var calls = 0
        val api = SelectedRoutesApi(
            source = { source },
            official = { error("Unexpected domestic request to server") },
            ownKeys = { error("Unexpected personal key lookup") },
            ownServer = { error("Unexpected self-hosted connection") },
            classify = classifier::classify,
            domestic = BaiduSdkRoutesApi({ version }, true, consent) {
                calls++
                sdk.request(it)
            },
        )
        val planner = TourPlanner(
            BackendRoadRoutingProvider(api), BackendTransitJourneyProvider(api),
            classifyTerritory = classifier::classify, regionDataVersion = { version },
        )
        val anime = Anime(1, "Test")
        val roadStart = GeoPoint(39.9340, 116.3970)
        val roadEnd = PilgrimagePoint("road", "Road", GeoPoint(39.9240, 116.4110))
        val transitEnd = PilgrimagePoint("train", "Train", GeoPoint(39.9082, 116.4548))
        val options = InstrumentationRegistry.getArguments()
        val settings = options.getString("source")?.let { listOf(RouteSource.valueOf(it)) } ?: RouteSource.entries
        try {
            for (setting in settings) {
                source = setting
                for (mode in TravelMode.entries) {
                    val before = calls
                    report("source=$setting mode=$mode")
                    val plan = if (mode == TravelMode.TRANSIT) {
                        planner.planTransit(TransitPlanRequest(
                            anime, listOf(transitEnd), GeoPoint(39.9918, 116.3002), endPolicy = EndPolicy.OPEN,
                            timeMode = TransitTimeMode.NOW, anchorTime = OffsetDateTime.now().toString(),
                            routingPreference = TransitRoutingPreference.entries[setting.ordinal],
                        ))
                    } else {
                        planner.planRoad(RoadPlanRequest(
                            anime, listOf(roadEnd), roadStart, mode = mode, objective = RouteObjective.FASTEST,
                            endPolicy = EndPolicy.OPEN,
                        ))
                    }
                    assertEquals(1, calls - before)
                    assertEquals(MapProvider.BAIDU, plan.mapProvider)
                    assertTrue(plan.legs.isNotEmpty() && plan.legs.all {
                        it.provider == MapProvider.BAIDU && it.coordinateSystem == CoordinateSystem.WGS84 && it.geometry.size >= 2
                    })
                    val rides = plan.legs.mapNotNull { it.transit }
                    val steps = plan.legs.flatMap { it.steps }
                    if (mode == TravelMode.TRANSIT) {
                        assertTrue(rides.isNotEmpty() && rides.all { it.departureStop != null && it.arrivalStop != null })
                    } else {
                        assertTrue(steps.any { it.instruction.isNotBlank() })
                    }
                    val stops = rides.flatMap { it.intermediateStops }
                    report("passed=$setting/$mode legs=" + plan.legs.size + " turns=" + steps.count { it.turn != null } +
                        " rides=" + rides.size + " stops=" + stops.size + " located=" + stops.count { it.coordinate != null })
                    delay(1_050L)
                }
            }
            if (settings.size > 1) {
                val before = calls
                val second = PilgrimagePoint("second", "Second", GeoPoint(39.9208, 116.4015))
                val plan = planner.planRoad(RoadPlanRequest(
                    anime, listOf(roadEnd, second), roadStart, mode = TravelMode.WALK,
                    objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
                ))
                assertEquals(2, plan.legs.size)
                assertTrue(calls - before in 2..4)
                report("multiLegs=2 queries=" + (calls - before))
                val done = plan.orderedPoints.first().id
                val remaining = planner.replanRemaining(
                    plan, GeoPoint(39.9257, 116.4021), setOf(done), OffsetDateTime.now().toString(),
                )
                assertTrue(remaining.orderedPoints.none { it.id == done })
                assertEquals(1, remaining.legs.size)
                assertEquals(MapProvider.BAIDU, remaining.legs.single().provider)
                report("replanned=1 completedRevisited=false")
            }
        } finally {
            withContext(Dispatchers.Main) { sdk.withdraw() }
        }
    }

    @Test fun networkLocation() = runBlocking {
        checkSetup("location")
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION))
        val sample = CompletableDeferred<LiveFix>()
        val engine = BaiduLocationEngine(app) { report("locationCode=" + it.type + " repeated=" + it.isRepeated) }
        try {
            val started = withContext(Dispatchers.Main) { engine.start { sample.complete(it) } }
            assertTrue("Network location failed to start", started)
            val fix = withTimeoutOrNull(20_000) { sample.await() }
            report("networkFix=" + (fix != null) + " within50m=" + (fix?.accuracyMeters?.let { it <= 50.0 } ?: false))
            assertNotNull("No fresh network fix", fix)
        } finally {
            withContext(Dispatchers.Main) {
                engine.stop()
                BaiduLocationEngine.withdrawConsent()
                assertFalse(engine.isRunning)
            }
        }
    }
}
