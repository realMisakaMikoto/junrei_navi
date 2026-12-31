package cn.anitabi.navigator.data.auth

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.region.FailClosedTerritoryClassifier
import cn.anitabi.navigator.core.routing.BackendRoadRoutingProvider
import cn.anitabi.navigator.core.routing.BackendTransitJourneyProvider
import cn.anitabi.navigator.core.routing.RoadPlanRequest
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.createAppUserAgentInterceptor
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.backend.BackendApi
import cn.anitabi.navigator.data.network.backend.SelectedRoutesApi
import cn.anitabi.navigator.data.network.backend.createRouteServerHttpClient
import com.google.android.gms.tasks.TaskCompletionSource
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Explicit, opt-in test on the separate phone package. No user account, location or saved trip is read. */
class OfficialRouteLiveTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private fun report(text: String) = runner.sendStatus(2, Bundle().apply { putString("stream", "ROUTE_TEST $text\n") })

    @Test fun tokyo() {
        val options = InstrumentationRegistry.getArguments()
        val scenario = options.getString("routeLive")
        val context = runner.targetContext.applicationContext
        assumeTrue(context.packageName == "cn.anitabi.navigator.baidutest")
        assumeTrue(scenario == "legacy" || scenario == "fresh")
        val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        ActivityScenario.launch<Activity>(launch).use {
            runBlocking { plan(context, scenario == "legacy", TravelMode.valueOf(options.getString("mode") ?: "WALK")) }
        }
    }

    private suspend fun plan(context: Context, legacy: Boolean, mode: TravelMode) {
        val net = context.getSystemService(ConnectivityManager::class.java)
        val caps = checkNotNull(net.getNetworkCapabilities(net.activeNetwork))
        check(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        check(!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && net.defaultProxy == null)
        check(usesOfficialOrigin(BackendApi.BASE_URL))
        val store = if (legacy) "test_legacy_routes" else "official_session"
        val saved = context.getSharedPreferences(store, Context.MODE_PRIVATE).contains("refresh")
        if (InstrumentationRegistry.getArguments().getString("mustReuse") == "true") {
            check(saved) { "Expected an existing test session" }
        }
        val prefix = BackendApi.BASE_URL != BackendApi.PRODUCTION_BASE_URL
        report("legacy=$legacy saved=$saved prefix=$prefix wifi=true vpn=false proxy=false")
        var attempts = 0
        // Supply a failing SDK boundary only. Session creation, renewal, Keystore, region selection,
        // official route requests and conversion to a validated trip all use production code.
        val old = object : AnonymousAccount {
            override val isSignedIn = true
            override suspend fun signIn() = error("Unexpected SDK sign-in")
            override fun signOut() = error("Unexpected SDK sign-out")
            override suspend fun token(fresh: Boolean): String {
                attempts++
                // Model an SDK renewal that never replies. Exercise the real production deadline.
                return TaskCompletionSource<String>().task.awaitCredential()
            }
        }
        val agent = createAppUserAgentInterceptor()
        val connections = ConnectionPool()
        val identity = officialTokenProvider(
            context, agent, { legacy }, { FirebaseAnonymousTokenProvider(old) }, store, connections,
        )
        val classifier = FailClosedTerritoryClassifier.load { context.assets.open(it) }
        val version = checkNotNull(classifier.metadata).version
        val api = SelectedRoutesApi(
            source = { RouteSource.OFFICIAL },
            classify = classifier::classify,
            official = {
                BackendApi(
                    createRouteServerHttpClient(
                        agent, ApiHttpClient.defaultJson, OkHttpClient.Builder().connectionPool(connections),
                    ), identity,
                    regionDataVersion = { version },
                    timing = { stage, ms, ok -> report("$stage ms=$ms ok=$ok") },
                )
            },
            ownKeys = { error("Unexpected personal key") },
            ownServer = { error("Unexpected self-hosted server") },
        )
        val planner = TourPlanner(
            BackendRoadRoutingProvider(api), BackendTransitJourneyProvider(api),
            classifyTerritory = classifier::classify, regionDataVersion = { version },
        )
        val end = PilgrimagePoint("end", "Tokyo International Forum", GeoPoint(35.675069, 139.763328))
        val plan = planner.planRoad(
            RoadPlanRequest(
                Anime(1, "Test"), listOf(end), GeoPoint(35.681236, 139.767125),
                mode = mode, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
            ),
        )
        val leg = plan.legs.single()
        check(plan.mapProvider == MapProvider.GOOGLE && leg.provider == MapProvider.GOOGLE)
        check(leg.distanceMeters > 0 && leg.geometry.size > 2 && leg.steps.isNotEmpty())
        check(attempts == if (legacy && !saved) 1 else 0)
        check(context.getSharedPreferences(store, Context.MODE_PRIVATE).contains("refresh"))
        report("source=${leg.provider} mode=$mode distance=${leg.distanceMeters.toInt()} steps=${leg.steps.size} " +
            "geometry=${leg.geometry.size} simulatedTimeouts=$attempts")
    }
}
