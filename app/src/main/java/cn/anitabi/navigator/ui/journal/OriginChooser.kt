package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.personalPlace
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMap
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding

/** A temporary picker, including from the planner. The main map and draft remain in place on cancel. */
@Composable
internal fun OriginChooser(
    book: Book, near: GeoPoint?, station: Boolean = false, first: Scene? = null,
    dismiss: () -> Unit, initialQuery: String = "", choose: (Scene) -> Unit,
) {
    val journal by book.store.state.collectAsStateWithLifecycle()
    val discovery by book.discovery.state.collectAsStateWithLifecycle()
    val history = remember(journal.journeys) {
        journal.journeys.flatMap { it.days }.flatMap { it.allSites }.filter { it.personal }.distinctBy { it.point.coordinate }
    }
    var query by rememberSaveable { mutableStateOf(initialQuery.take(120)) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var location by rememberSaveable { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var unavailable by rememberSaveable { mutableStateOf(false) }
    val spot = coordinates(location)
    val center = rememberLookupCenter(near, spot)
    val stable = hasSettledOn(advanced)
    val title = if (station) "返程车站" else "选择出发地"
    val close = { if (picking) picking = false else dismiss() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false, windowTitle = title)) {
        val colors = LocalAppColors.current
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Column(Modifier.safeDrawingPadding().imePadding().fillMaxSize().padding(horizontal = Space.l)) {
                SheetHeader(if (picking) "轻点地图选位置" else title, closeLabel = "返回", onClose = close)
                if (picking) {
                    DiscoveryMap(dataVersion = "manual-origin", points = emptyList(), selectedIds = emptySet(),
                        focusedPointId = null, imagesEnabled = false, darkTheme = colors.isDark,
                        padding = DiscoveryMapPadding(), cameraCommand = null, onVisibleIdsChanged = {},
                        onPointClick = {}, onOverlapClick = {}, onCameraChanged = {}, onManualMove = {},
                        onUnavailable = { unavailable = true; picking = false; advanced = true },
                        startCamera = center?.let { DiscoveryCameraPosition(it, 15f) } ?: discovery.camera,
                        onPickCoordinate = { location = it.numbers(); picking = false },
                        modifier = Modifier.weight(1f).fillMaxWidth().testTag("choose_origin_map"))
                } else {
                    Box(Modifier.weight(1f).widthIn(max = 560.dp).align(Alignment.CenterHorizontally)) {
                        BookList {
                            item {
                                PaperField(if (station) "返程地点或地址" else "地点名称或地址", query, { query = it },
                                    if (station) "例如 新宿站西口" else "例如 朋友家附近的咖啡店或门牌号", limit = 120)
                                // The first offline match must fit above the IME. Online lookups still require an explicit tap.
                                if (query.isNotBlank()) Destinations(book, query, center, station, leadWithResult = true) {
                                    choose(personalPlace(it.label, it.coordinate))
                                }
                                WebPlaceSearch(book.app.placeSearch, query, center, if (station) "设为返程地点" else "从这里出发", choose)
                                ButtonRow {
                                    OutlineButton("地图落针", { picking = true }, Modifier.testTag("choose_on_map"))
                                    if (!station && first != null) OutlineButton("从第一站出发", {
                                        choose(personalPlace(first.name, first.point.coordinate))
                                    })
                                }
                                if (!station) book.here?.let { here ->
                                    TextAction("用我的位置", { choose(personalPlace("我的位置", here)) })
                                }
                                if (unavailable) Notice("地图暂时不可用，可以搜索或输入坐标。", warning = true)
                                TextAction(if (advanced) "收起坐标" else "手动输入坐标", { if (stable) advanced = !advanced })
                                if (advanced) PaperField("纬度、经度", location, { location = it }, "35.065, 136.691")
                                if (spot != null) {
                                    Notice("选中位置 · ${spot.numbers()}")
                                    InkButton("使用选中位置", {
                                        choose(personalPlace(query.trim().ifEmpty { if (station) "返程车站" else "地图起点" }, spot))
                                    }, Modifier.fillMaxWidth())
                                }
                                if (query.isBlank()) Destinations(book, query, center, station) { choose(personalPlace(it.label, it.coordinate)) }
                            }
                            val known = history.filter { it.name.contains(query.trim(), true) }
                            if (known.isNotEmpty() && !station) {
                                item { SectionTitle("用过的地点") }
                                items(known) { site ->
                                    ListRow(site.name, { choose(personalPlace(site.name, site.point.coordinate)) },
                                        subtitle = site.point.coordinate.numbers())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** GPS may change several times while scrolling. A new pin is intentional, GPS drift is not. */
@Composable
internal fun rememberLookupCenter(near: GeoPoint?, selected: GeoPoint?): GeoPoint? {
    val openedNear = remember { near }
    return selected ?: openedNear
}
