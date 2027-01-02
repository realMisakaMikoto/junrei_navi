package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.places.Destination
import cn.anitabi.navigator.data.places.DestinationType
import cn.anitabi.navigator.data.places.GUIDE_DATE
import cn.anitabi.navigator.data.places.PlaceFacts
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.TextAction
import java.time.LocalDate
import kotlinx.coroutines.delay

internal fun courtesy(name: String): String = when {
    listOf("学校", "学院", "学園", "校园", "高校", "大学", "幼稚園", "幼儿园").any(name::contains) ->
        "学校附近请在公共区域取景，不拍摄学生，未经允许不要入校。"
    listOf("图书馆", "図書館", "美術館", "美术馆", "博物館", "博物馆").any(name::contains) ->
        "馆内请保持安静，先确认展品、阅览区是否允许拍摄。"
    listOf("駅", "车站", "踏切", "站台", "站内").any(name::contains) ->
        "车站和道口请避开通行区域，勿跨越护栏或在站台使用闪光灯。"
    listOf("神社", "寺", "教会", "教堂").any(name::contains) ->
        "尊重参拜者，留意殿内和仪式现场的摄影标识。"
    listOf("邸", "住宅", "マンション", "公寓", "自宅").any(name::contains) ->
        "请在公共区域取景，避免拍到门牌、窗内和居民。"
    else -> "请留出通行空间，尊重居民隐私。进入私人场所或店内拍照前请先征得同意。"
}

private fun accessLabel(value: String?) = when (value) {
    "no" -> "禁止进入"
    "private" -> "私人区域，须获许可"
    "permit" -> "需许可证"
    "customers" -> "仅限顾客"
    "yes" -> "标为可进入，仍需核对开放时段"
    null -> "待确认"
    else -> "待确认（$value）"
}

private fun photoLabel(value: String?) = when (value) {
    "no" -> "禁止拍摄"
    "yes" -> "标为可拍摄，请再核对现场范围"
    "permit", "permission" -> "先征得同意"
    null -> "待确认"
    else -> "待确认（$value）"
}

@Composable
internal fun PlaceInfo(book: Book, site: Scene) {
    val discovery by book.discovery.state.collectAsStateWithLifecycle()
    val alias = discovery.pointsById[site.id]?.name
    val facts by produceState<PlaceFacts?>(null, site, alias) {
        value = null
        value = book.app.placeGuide.facts(site.name, site.point.coordinate, alias)
    }
    val uri = LocalUriHandler.current
    val match = facts
    SectionTitle("出发前确认")
    if (match == null) {
        Notice("开放时间、准入和拍摄规则待确认，请查看场所公告或询问工作人员。")
    } else {
        Notice("附近同名场所 · ${match.name}（请核对入口）")
        Notice("开放时间 · ${if (match.hours == "24/7") "全天" else match.hours ?: "待确认"}")
        Notice("准入 · ${accessLabel(match.access)}\n拍摄 · ${photoLabel(match.photo)}",
            warning = match.access in listOf("no", "private", "permit", "customers") || match.photo == "no")
        val stale = match.stale(LocalDate.now())
        Notice(if (stale) "资料已超过半年，请重新核对开放时间和规则。" else "节假日、临时闭馆及当日规则以现场为准。", warning = stale)
        match.link?.let { link ->
            TextAction("© OpenStreetMap 贡献者 · $GUIDE_DATE", { runCatching { uri.openUri(link) } })
        }
    }
    Notice("一般礼仪 · ${courtesy(site.name)}")
}

@Composable
internal fun Destinations(
    book: Book, query: String, near: GeoPoint?, stationOnly: Boolean = false, limit: Int = 6,
    leadWithResult: Boolean = false, choose: (Destination) -> Unit,
) {
    val areas by book.app.placeGuide.areas.collectAsStateWithLifecycle()
    var filter by rememberSaveable(stationOnly) { mutableStateOf(DestinationType.ALL) }
    val type = if (stationOnly) DestinationType.STATION else filter
    val list by produceState<List<Destination>?>(null, query, near, type, limit) {
        value = null
        delay(150)
        value = book.app.placeGuide.search(query.trim(), near, type, limit)
    }
    val results = list
    @Composable
    fun result(place: Destination, index: Int) {
        val distance = near?.let { TourOptimizer.haversineMeters(it, place.coordinate) }
        val detail = listOfNotNull(place.operator ?: if (place.station) "车站" else "住宿",
            areas?.label(place.coordinate), distance?.let { "直线 " + CommonCopy.distance(it) }).joinToString(" · ")
        ListRow(place.label, { choose(place) }, Modifier.testTag("local_place_$index"), subtitle = detail)
    }
    Column {
        val first = leadWithResult && !results.isNullOrEmpty()
        if (first) result(requireNotNull(results).first(), 0)
        if (!stationOnly) Segmented(listOf("全部", "车站", "住宿"), filter.ordinal, { filter = DestinationType.entries[it] })
        if (results == null) Notice("正在本机查找…")
        else if (results.isEmpty() && query.isBlank() && near == null) Notice("输入车站或住宿名，也可直接在地图选取。")
        else if (results.isEmpty()) Notice(when (type) {
            DestinationType.STATION -> "没有匹配的车站，可直接在地图选取。"
            DestinationType.LODGING -> "没有匹配的住宿，可直接在地图选取。"
            DestinationType.ALL -> "没有匹配的车站或住宿，可直接在地图选取。"
        })
        else {
            val around = near?.let { areas?.label(it) }
            if (!first) SectionTitle(when {
                query.isNotBlank() -> "选择地点"
                around != null -> "附近地点 · $around"
                else -> "附近地点"
            })
            results.forEachIndexed { index, place ->
                if (!first || index != 0) result(place, index)
            }
            val uri = LocalUriHandler.current
            if (results.any { !it.key.startsWith("g") }) TextAction("© OpenStreetMap 贡献者 · $GUIDE_DATE",
                { runCatching { uri.openUri("https://www.openstreetmap.org/copyright") } }, Modifier.fillMaxWidth())
            if (results.any { it.key.startsWith("g") }) TextAction("GeoNames · 2026-12-28",
                { runCatching { uri.openUri("https://www.geonames.org/") } }, Modifier.fillMaxWidth())
        }
    }
}
