package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.personalPlace
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.*
import cn.anitabi.navigator.data.network.baidu.BaiduVerification
import cn.anitabi.navigator.ui.baidu.InlinePlaceSearch
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.map.*
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

internal fun PlaceSource.searchLink(query: String): String {
    val term = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
    return when (this) {
        PlaceSource.GOOGLE -> "https://www.google.com/maps/search/?api=1&query=$term"
        PlaceSource.BAIDU -> "https://map.baidu.com/search/$term"
    }
}

private class SearchAttempt(val provider: PlaceSource, val city: String = "")

/** Keep private text local until the person chooses a source. A different word disposes
 * the request, results and preview together. Recomposition never submits a search. */
@Composable
internal fun WebPlaceSearch(search: PlaceLookup, query: String, near: GeoPoint?, use: String, choose: (Scene) -> Unit) {
    val term = query.trim()
    if (term.isBlank()) return
    if (term.length > 120) {
        Notice("联网搜索最多 120 个字，请缩短名称或地址。")
        return
    }
    key(term, search.available) {
        val uri = LocalUriHandler.current
        val keyboard = LocalSoftwareKeyboardController.current
        var attempt by remember { mutableStateOf<SearchAttempt?>(null) }
        val loading = attempt != null
        var source by remember { mutableStateOf<PlaceSource?>(null) }
        var answer by remember { mutableStateOf<PlaceResults?>(null) }
        var message by remember { mutableStateOf<String?>(null) }
        var selected by remember { mutableStateOf<FoundPlace?>(null) }
        fun open(provider: PlaceSource) {
            keyboard?.hide()
            runCatching { uri.openUri(provider.searchLink(term)) }
                .onFailure { message = "没有可用的地图或浏览器，可直接落针或输入坐标。" }
        }
        fun submit(provider: PlaceSource) {
            if (loading) return
            if (!search.available) {
                open(provider)
                return
            }
            keyboard?.hide()
            source = provider
            attempt = SearchAttempt(provider)
            answer = null
            message = null
        }
        val current = attempt
        val display = remember(current) { BaiduVerification() }
        if (current != null) {
            LaunchedEffect(current) {
                try {
                    val result = if (current.provider == PlaceSource.BAIDU) search.find(term, current.provider, display)
                    else withTimeout(12_000) { search.find(term, current.provider) }
                    if (current === attempt) answer = result
                } catch (_: TimeoutCancellationException) {
                    message = "查询超时，稍后再试或换个地图。"
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    message = when (failure) {
                        is ApiException.RateLimited, is ApiException.QuotaExhausted -> "本次查询受限，请稍后再试或换个地图。"
                        is ApiException.Network -> "无法联网，可从离线资料选点或在地图上落针。"
                        else -> "暂时查不到地点，可以换个地图或直接落针。"
                    }
                } finally {
                    if (current === attempt) attempt = null
                }
            }
        }
        Notice(if (search.available) "百度由手机直连，Google 经官方服务器查询。只发送搜索词和你选填的城市。"
            else "使用自选路线服务时，点按会在外部地图搜索。")
        ButtonRow {
            PlaceSource.entries.forEach { provider ->
                OutlineButton(if (loading && source == provider) "查询中…" else provider.title,
                    { submit(provider) }, Modifier.testTag("place_search_${provider.name}"), enabled = !loading)
            }
        }
        if (current?.provider == PlaceSource.BAIDU) {
            val page by display.pending.collectAsState()
            page?.let { check ->
                key(check) {
                    InlinePlaceSearch(check, current.city, cancel = { attempt = null }, retry = { city ->
                        keyboard?.hide()
                        attempt = SearchAttempt(PlaceSource.BAIDU, city)
                    })
                }
            }
        }
        message?.let { Notice(it, warning = true) }
        val result = answer
        if (result != null) {
            val provider = result.source
            when {
                result.status == PlaceSearchStatus.CHECK_REQUIRED ->
                    Notice("${provider.title} 要求验证或暂时拒绝访问。可换个地图，也可打开原地图自行验证并查看结果。", warning = true)
                result.places.isEmpty() -> Notice("${provider.title} 没有匹配结果，试试完整地址或当地写法。")
                else -> {
                    SectionTitle("${provider.title} · 点选后核对位置")
                    result.places.forEachIndexed { index, place ->
                        val distance = near?.let { TourOptimizer.haversineMeters(it, place.point) }
                        ListRow(place.name, { selected = place }, Modifier.testTag("web_place_$index"),
                            subtitle = listOfNotNull(place.address,
                                distance?.let { "直线 " + CommonCopy.distance(it) }).joinToString(" · ").ifBlank { null })
                    }
                }
            }
        }
        source?.let { provider ->
            if (!loading) TextAction("在 ${provider.title} 中打开", { open(provider) }, Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(Space.s))
        selected?.let { place ->
            ConfirmPlace(place, requireNotNull(source), use, { selected = null }) { site ->
                selected = null
                answer = null
                source = null
                choose(site)
            }
        }
    }
}

@Composable
private fun ConfirmPlace(place: FoundPlace, source: PlaceSource, use: String, close: () -> Unit, choose: (Scene) -> Unit) {
    var position by remember(place) { mutableStateOf(place.point) }
    var unavailable by remember { mutableStateOf(false) }
    val colors = LocalAppColors.current
    val spot = remember(position) { DiscoveryMapPoint("found", -1L, position, place.name, 0xffe84664.toInt()) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false, windowTitle = "核对位置")) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = Space.l)) {
                SheetHeader("核对位置", closeLabel = "返回搜索结果", onClose = close)
                Box(Modifier.weight(1f)) {
                    BookList {
                        item {
                            SectionTitle(place.name)
                            Notice(listOfNotNull(place.address, source.title).joinToString(" · "))
                            if (!unavailable) {
                                DiscoveryMap(
                                    dataVersion = "found-place", points = listOf(spot), selectedIds = setOf(spot.id),
                                    focusedPointId = spot.id, imagesEnabled = false, darkTheme = colors.isDark,
                                    padding = DiscoveryMapPadding(), cameraCommand = null, onVisibleIdsChanged = {},
                                    onPointClick = {}, onOverlapClick = {}, onCameraChanged = {}, onManualMove = {},
                                    onUnavailable = { unavailable = true },
                                    startCamera = DiscoveryCameraPosition(place.point, 16f),
                                    onPickCoordinate = { position = it },
                                    modifier = Modifier.height(300.dp).fillMaxWidth().testTag("place_confirm_map"),
                                )
                                Notice("轻点地图可把标记移到实际入口。")
                            } else Notice("地图暂时不可用，请核对地址和坐标。", warning = true)
                            Notice(position.numbers())
                            if (position != place.point) TextAction("还原搜索位置", { position = place.point })
                        }
                    }
                }
                InkButton(use, { choose(personalPlace(place.name, position)) },
                    Modifier.fillMaxWidth().padding(vertical = Space.s).testTag("place_confirm"))
            }
        }
    }
}
