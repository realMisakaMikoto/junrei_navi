package cn.anitabi.navigator.ui.basemap

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.routing.BackendRoadRoutingProvider
import cn.anitabi.navigator.data.network.baidu.BaiduAndroidSearch
import cn.anitabi.navigator.data.network.baidu.BaiduPart
import cn.anitabi.navigator.data.network.baidu.BaiduSdkRoutesApi
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import com.baidu.mapapi.map.TextureMapView
import com.baidu.mapapi.model.LatLng
import com.baidu.mapapi.search.route.WalkingRouteLine
import kotlin.math.hypot

/** The raw shape lives for one main-thread comparison on the very same Baidu map. Neither a
 * signed error against a known road nor ground truth can be inferred from this experiment. */
internal suspend fun compareAuthorizedWalk(app: BasemapApplication, deck: SampleDeck): TourPlan {
    val container = app.container
    var observation: Pair<WalkingRouteLine, List<BaiduPart>>? = null
    var calls = 0
    val search = BaiduAndroidSearch(container.baiduSdk, review = { line, parts, _ ->
        observation = line to parts
    })
    val api = BaiduSdkRoutesApi({ container.territoryClassifier.metadata?.version },
        BuildConfig.BAIDU_API_KEY_CONFIGURED, container.baiduRouteConsent) { query ->
        check(++calls == 1)
        search.request(query)
    }
    val plan = container.requestTrialWalk(BackendRoadRoutingProvider(api))
    val (line, parts) = requireNotNull(observation)
    check(deck.verifiedStreet)
    val map = (0 until deck.childCount).map(deck::getChildAt).filterIsInstance<TextureMapView>().single().map
    val density = deck.resources.displayMetrics.density
    fun raw(p: LatLng) = requireNotNull(map.projection.toScreenLocation(p)).let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }
    fun appPoint(p: GeoPoint) = requireNotNull(deck.projected(p))
    val leg = plan.legs.single()
    val steps = line.allStep.orEmpty()
    check(steps.size == parts.size && leg.steps.size == parts.size)
    val raw = steps.map { step -> step.wayPoints.orEmpty().map(::raw) }
    val beforeEncoding = parts.map { part -> part.path.map(::appPoint) }
    val afterEncoding = leg.geometry.map(::appPoint)
    val inputDelta = listOf(leg.from, leg.to).maxOf { point ->
        val node = Bd09.fromWgs84(point)
        appPoint(point).distance(raw(LatLng(node.latitude, node.longitude)))
    } / density
    val boundaries = beforeEncoding.zipWithNext().mapNotNull { (a, b) ->
        if (a.isEmpty() || b.isEmpty()) null else a.last().distance(b.first()) / density
    }
    val shifts = steps.indices.mapNotNull { i ->
        val start = raw[i].firstOrNull() ?: return@mapNotNull null
        val movement = leg.steps[i].coordinate ?: return@mapNotNull null
        start.distance(appPoint(movement)) / density
    }
    val source = raw.flatten()
    val path = beforeEncoding.flatten()
    val wire = parts.flatMap { it.path }.distinctAdjacent()
    val encodingDelta = if (wire.size == leg.geometry.size) {
        wire.zip(leg.geometry).maxOfOrNull { (a, b) -> appPoint(a).distance(appPoint(b)) / density }
    } else null
    fun worst(a: List<ScreenPoint>, b: List<ScreenPoint>): Float? {
        if (b.size < 2) return null
        val edges = b.zipWithNext()
        return a.maxOfOrNull { p ->
            edges.minOf { (u, v) ->
                val x = v.x - u.x
                val y = v.y - u.y
                val ratio = (((p.x-u.x)*x + (p.y-u.y)*y) / (x*x+y*y).coerceAtLeast(1f)).coerceIn(0f,1f)
                hypot(p.x-u.x-ratio*x, p.y-u.y-ratio*y)
            } / density
        }
    }
    val summary = "LIVE stage=walkEvidence queries=$calls steps=${steps.size} waypoints=${source.size}" +
        " sparse=${raw.count { it.size < 2 }} inserted=${path.size-source.size} nodeDp=$inputDelta" +
        " joins=${boundaries.count { it > 0f }} joinDp=${boundaries.maxOrNull()}" +
        " e5Dp=$encodingDelta changedStarts=${shifts.count { it > 0f }} startDp=${shifts.maxOrNull()}" +
        " rawToAppDp=${worst(source,afterEncoding)} appToRawDp=${worst(afterEncoding,source)}"
    InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", "\n$summary\n") })
    return plan
}

private fun <T> List<T>.distinctAdjacent(): List<T> = filterIndexed { index, point -> index == 0 || point != get(index - 1) }
