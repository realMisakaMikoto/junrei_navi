package cn.anitabi.navigator.data.network.baidu

import android.content.Context
import android.os.Handler
import android.os.Looper
import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import com.baidu.mapapi.CoordType
import com.baidu.mapapi.OpenLogUtil
import com.baidu.mapapi.RequestAuthResultListener
import com.baidu.mapapi.SDKInitializer
import com.baidu.mapapi.model.LatLng
import com.baidu.mapapi.search.core.SearchResult
import com.baidu.mapapi.search.core.SearchResult.ERRORNO
import com.baidu.mapapi.search.route.BikingRoutePlanOption
import com.baidu.mapapi.search.route.BikingRouteResult
import com.baidu.mapapi.search.route.DrivingRoutePlanOption
import com.baidu.mapapi.search.route.DrivingRouteResult
import com.baidu.mapapi.search.route.IndoorRouteResult
import com.baidu.mapapi.search.route.IntegralRouteResult
import com.baidu.mapapi.search.route.MassTransitRoutePlanOption
import com.baidu.mapapi.search.route.MassTransitRoutePlanOption.TacticsIncity
import com.baidu.mapapi.search.route.MassTransitRouteResult
import com.baidu.mapapi.search.route.OnGetRoutePlanResultListener
import com.baidu.mapapi.search.route.PlanNode
import com.baidu.mapapi.search.route.RoutePlanSearch
import com.baidu.mapapi.search.route.TransitRouteResult
import com.baidu.mapapi.search.route.WalkingRoutePlanOption
import com.baidu.mapapi.search.route.WalkingRouteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** This is the only entry to the Android search SDK. Lifetime is one directed leg. */
internal class BaiduAndroidSearch(
    private val context: Context,
    /** Only SDK status names/codes. Never pass query parameters or exception messages. */
    private val status: ((String) -> Unit)? = null,
) {
    private var initialized = false
    private var privacyGranted = false
    private var lastAuthCode: Int? = null

    fun withdraw() {
        if (privacyGranted) runCatching { SDKInitializer.setAgreePrivacy(context, false) }
        privacyGranted = false
        initialized = false
        lastAuthCode = null
    }

    private suspend fun initialize() {
        SDKInitializer.setAgreePrivacy(context, true)
        privacyGranted = true
        SDKInitializer.setDebugMode(false)
        OpenLogUtil.setMapLogEnable(false)
        OpenLogUtil.setNativeLogAnalysisEnable(false)
        val auth = CompletableDeferred<Int>()
        val main = Handler(Looper.getMainLooper())
        val listener = RequestAuthResultListener { code, _ ->
            // The SDK iterates a live set of listeners. Resuming Main.immediate inside
            // that loop would remove this listener in finally and crash the main thread.
            if (code != RequestAuthResultListener.STATUS_AUTH_RESULT_NULL) main.post { auth.complete(code) }
        }
        SDKInitializer.addAuthResultListener(listener)
        try {
            if (!SDKInitializer.isInitialized()) SDKInitializer.initialize(context)
            SDKInitializer.setHttpsEnable(true)
            SDKInitializer.setCoordType(CoordType.BD09LL)
            lastAuthCode = withTimeoutOrNull(6_000L) { auth.await() }
            // A timed-out or failed authorization must be retried on the next request.
            initialized = lastAuthCode == 0
            status?.invoke("auth=" + lastAuthCode)
            if (lastAuthCode in setOf(101, 102, 200, 201, 202, 203, 210, 211, 220, 230, 240)) {
                throw ApiException.BaiduUnavailable(BaiduProblem.AUTH)
            }
        } finally {
            SDKInitializer.removeAuthResultListener(listener)
        }
    }

    suspend fun request(query: BaiduQuery): BackendRouteLeg = withContext(Dispatchers.Main.immediate) {
        try {
            val start = System.nanoTime()
            if (!initialized) initialize()
            status?.invoke("readyMs=" + (System.nanoTime() - start) / 1_000_000)
            val search = RoutePlanSearch.newInstance()
            val response = CompletableDeferred<SearchResult?>()
            try {
                search.setOnGetRoutePlanResultListener(ResultListener(response))
                if (!search.submit(query)) {
                    if (lastAuthCode != null && lastAuthCode != 0) throw ApiException.BaiduUnavailable(BaiduProblem.AUTH)
                    throw ApiException.UpstreamUnavailable()
                }
                val result = response.await() ?: throw ApiException.UpstreamUnavailable()
                status?.invoke("result=" + result.error?.name + " status=" + result.status +
                    " totalMs=" + (System.nanoTime() - start) / 1_000_000)
                when (result.error) {
                    ERRORNO.NO_ERROR -> {
                        initialized = true
                        withContext(Dispatchers.Default) { result.leg(query, status) }
                    }
                    ERRORNO.RESULT_NOT_FOUND, ERRORNO.NOT_SUPPORT_BUS, ERRORNO.NOT_SUPPORT_BUS_2CITY,
                    ERRORNO.ST_EN_TOO_NEAR, ERRORNO.MASS_TRANSIT_NO_POI_ERROR, ERRORNO.BIKE_ROUTE_DISTANCE_LIMIT ->
                        throw ApiException.NoRoute()
                    ERRORNO.KEY_ERROR, ERRORNO.NO_ADVANCED_PERMISSION -> {
                        initialized = false
                        throw ApiException.BaiduUnavailable(BaiduProblem.AUTH)
                    }
                    else -> throw ApiException.UpstreamUnavailable()
                }
            } finally {
                response.cancel()
                search.destroy()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            throw error
        } catch (error: Exception) {
            status?.invoke("exception=" + error.javaClass.simpleName)
            // The SDK's raw error may contain the endpoints or the key.
            throw ApiException.BaiduUnavailable(BaiduProblem.SDK)
        } catch (error: LinkageError) {
            status?.invoke("linkage=" + error.javaClass.simpleName)
            throw ApiException.BaiduUnavailable(BaiduProblem.SDK)
        }
    }
}

private fun GeoPoint.node(): PlanNode = Bd09.fromWgs84(this).let { PlanNode.withLocation(LatLng(it.latitude, it.longitude)) }

private fun RoutePlanSearch.submit(query: BaiduQuery): Boolean {
    val from = query.from.node()
    val to = query.to.node()
    return when (query.mode) {
        TravelMode.WALK -> walkingSearch(WalkingRoutePlanOption().from(from).to(to))
        TravelMode.BIKE -> bikingSearch(BikingRoutePlanOption().from(from).to(to).ridingType(0))
        TravelMode.DRIVE -> drivingSearch(DrivingRoutePlanOption().from(from).to(to))
        TravelMode.TRANSIT -> masstransitSearch(
            MassTransitRoutePlanOption().from(from).to(to).coordType("bd09ll").tacticsIncity(
                when (query.preference) {
                    TransitRoutingPreference.RECOMMENDED -> TacticsIncity.ETRANS_SUGGEST
                    TransitRoutingPreference.FEWER_TRANSFERS -> TacticsIncity.ETRANS_LEAST_TRANSFER
                    TransitRoutingPreference.LESS_WALKING -> TacticsIncity.ETRANS_LEAST_WALK
                },
            ),
        )
    }
}

private class ResultListener(private val result: CompletableDeferred<SearchResult?>) : OnGetRoutePlanResultListener {
    private val main = Handler(Looper.getMainLooper())

    // Destroy the search only after the SDK has finished dispatching its result.
    private fun deliver(value: SearchResult?) {
        main.post { result.complete(value) }
    }

    override fun onGetWalkingRouteResult(value: WalkingRouteResult?) { deliver(value) }
    override fun onGetDrivingRouteResult(value: DrivingRouteResult?) { deliver(value) }
    override fun onGetBikingRouteResult(value: BikingRouteResult?) { deliver(value) }
    override fun onGetMassTransitRouteResult(value: MassTransitRouteResult?) { deliver(value) }
    override fun onGetTransitRouteResult(value: TransitRouteResult?) = Unit
    override fun onGetIndoorRouteResult(value: IndoorRouteResult?) = Unit
    override fun onGetIntegralRouteResult(value: IntegralRouteResult?) = Unit
}
