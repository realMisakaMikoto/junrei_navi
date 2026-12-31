package cn.anitabi.navigator.ui.basemap

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.ProviderAwareRoadRoutingProvider
import cn.anitabi.navigator.core.routing.RoutingProviderContext
import cn.anitabi.navigator.core.routing.routeAttribution
import cn.anitabi.navigator.core.routing.toTourLegs
import cn.anitabi.navigator.ui.baidu.BaiduConsentDetails
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SampleController.canRequestWalk get() = scene == Scene.WALK_PREVIEW && onVerifiedStreet

/** The one-shot route is independent of where the viewer panned. Check the authored test
 * endpoints as well as the visible viewport before accepting an explicit search action. */
private suspend fun SampleController.permitsWalk(): Boolean {
    if (!canRequestWalk) return false
    val from = StudyData.points.first().coordinate
    val to = StudyData.points.last().coordinate
    val bounds = RequestBounds(minOf(from.longitude, to.longitude) - .01, minOf(from.latitude, to.latitude) - .01,
        maxOf(from.longitude, to.longitude) + .01, maxOf(from.latitude, to.latitude) + .01)
    val allowed = withContext(Dispatchers.Default) { approvedCoverage().classify(bounds) == Coverage.INSIDE }
    return allowed && canRequestWalk
}

/** One user action, one ordered pair. No optimization, location, background service or repository.
 * Replacing a renderer, changing theme and returning to the preview never call this function. */
internal suspend fun AppContainer.requestTrialWalk(directions: ProviderAwareRoadRoutingProvider = roadDirections): TourPlan {
    check(isLiveMap && baiduStreetConsent.agreed.value == true && !isOffline())
    val points = listOf(StudyData.points.first(), StudyData.points.last())
    val coordinates = points.map { it.coordinate }
    val mode = TravelMode.WALK
    check(baiduRouteConsent.change(true))
    try {
        val response = directions.directions(mode, coordinates, RoutingProviderContext.BAIDU)
        val legs = response.toTourLegs(coordinates, mode, listOf(points.last().id))
        val leg = legs.single()
        check(leg.provider == MapProvider.BAIDU && leg.geometry.size >= 2)
        return StudyData.plan().copy(
            id = "memory-walk", selectedPoints = points, orderedPoints = points, legs = legs,
            mapProvider = MapProvider.BAIDU, regionDataVersion = territoryClassifier.metadata?.version,
            estimatedDurationSeconds = leg.durationSeconds, attribution = MapProvider.BAIDU.routeAttribution(),
        )
    } finally {
        // End the one request's SDK use. A separately consented live map keeps its own lease.
        baiduRouteConsent.change(false)
    }
}

internal class TrialWalk(
    private val scope: CoroutineScope,
    private val controls: PageControls,
    private val search: suspend () -> TourPlan,
) {
    var plan by mutableStateOf<TourPlan?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    private var pending by mutableStateOf<Job?>(null)
    val busy get() = pending != null
    val eligible get() = isLiveMap && controls.master && controls.consent == true &&
        controls.current?.canRequestWalk == true

    fun cancel() {
        pending?.cancel()
    }

    fun clear() {
        cancel()
        plan = null
        failed = false
    }

    fun confirm() {
        if (!eligible || busy || plan != null) return
        val host = controls.current ?: return
        failed = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!host.permitsWalk() || !eligible) return@launch
                val result = search()
                ensureActive()
                if (controls.consent == true) plan = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } catch (_: LinkageError) {
                failed = true
            } finally {
                if (pending === coroutineContext[Job]) pending = null
            }
        }
        pending = job
        job.start()
    }
}

@Composable
internal fun WalkBar(walk: TrialWalk, status: SampleStatus) {
    var question by remember { mutableStateOf(false) }
    val enabled = status.engine == Engine.MAINLAND && status.ready && walk.eligible
    val message = when {
        walk.plan != null -> "百度步行 · 仅本次"
        walk.busy -> "正在请求步行路线…"
        walk.failed -> "算路失败，未自动重试"
        !enabled -> "请先进入百度街道图"
        else -> "自建路线 · 非实地指引"
    }
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f).testTag("walk-state"), style = MaterialTheme.typography.labelMedium)
        when {
            walk.plan != null -> TextButton(walk::clear, Modifier.testTag("walk-clear")) { Text("清除路线") }
            walk.busy -> TextButton(walk::cancel, Modifier.testTag("walk-cancel")) { Text("取消") }
            else -> TextButton({ question = true }, Modifier.testTag("walk-request"), enabled = enabled) {
                Text("百度步行算路")
            }
        }
    }
    if (question) InkDialog(
        onDismissRequest = { question = false },
        title = { Text("试算一次百度步行路线") },
        text = { BaiduConsentDetails(
            "百度地图 SDK 将收到上海田子坊附近两个自建测试点、步行方式和必要的设备与网络信息。" +
                "不读取定位，不写入行程。路线只在百度底图上绘制，离开步行测试后清除。请勿据此出行。") },
        confirmButton = { DialogAction("同意并算一次", { question = false; walk.confirm() },
            Modifier.testTag("walk-confirm"), primary = true, enabled = enabled) },
        dismissButton = { DialogAction("取消", { question = false }, Modifier.testTag("walk-dismiss")) },
    )
}
