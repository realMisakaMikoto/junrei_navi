package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition

/** TEST_ONLY. The points, route, street pattern and coverage do not describe real walkable roads. */
internal object SampleScene {
    val stop = PilgrimagePoint("TEST_ONLY:1", "街角 01", GeoPoint(31.21005, 121.46882))
    val overview = DiscoveryCameraPosition(stop.coordinate, 5.5f)
    val shanghai = DiscoveryCameraPosition(stop.coordinate, 16.5f)
    val destinations = linkedMapOf(
        "田子坊" to shanghai,
        "下北泽" to DiscoveryCameraPosition(GeoPoint(35.661, 139.667), 16f),
        "沼津" to DiscoveryCameraPosition(GeoPoint(35.103, 138.86), 16f),
        "宇治" to DiscoveryCameraPosition(GeoPoint(34.89, 135.80), 16f),
        "东京" to DiscoveryCameraPosition(GeoPoint(35.68, 139.76), 16f),
        "台北" to DiscoveryCameraPosition(GeoPoint(25.04, 121.56), 16f),
        "香港" to DiscoveryCameraPosition(GeoPoint(22.29, 114.17), 16f),
        "澳门" to DiscoveryCameraPosition(GeoPoint(22.19, 113.54), 16f),
    )
    // These are shortcuts, never an allow list. Panning and arbitrary WGS-84 targets use the same policy.
    val cities = linkedMapOf(
        "北京" to GeoPoint(39.9087,116.3975), "广州" to GeoPoint(23.13,113.26),
        "成都" to GeoPoint(30.66,104.06), "西安" to GeoPoint(34.26,108.94),
        "杭州" to GeoPoint(30.27,120.16), "武汉" to GeoPoint(30.59,114.30),
        "重庆" to GeoPoint(29.56,106.55), "南京" to GeoPoint(32.05,118.79),
        "哈尔滨" to GeoPoint(45.76,126.64), "乌鲁木齐" to GeoPoint(43.82,87.62),
        "拉萨" to GeoPoint(29.65,91.13), "深圳" to GeoPoint(22.544,114.059),
        "昆明" to GeoPoint(25.04,102.71), "海口" to GeoPoint(20.02,110.34),
        "福州" to GeoPoint(26.08,119.30), "苏州" to GeoPoint(31.30,120.62),
    )
    fun find(query: String): DiscoveryCameraPosition? = when (val term = query.trim()) {
        "东亚" -> overview
        "上海", "上海市", "上海田子坊" -> shanghai
        else -> destinations[term] ?: (cities[term.removeSuffix("市")] ?: coordinates(term))
            ?.let { DiscoveryCameraPosition(it, 16.5f) }
    }

    private fun coordinates(text: String): GeoPoint? {
        val parts = text.split(',', '，')
        if (parts.size != 2) return null
        val lat = parts[0].trim().toDoubleOrNull()?.takeIf { it in -85.0..85.0 } ?: return null
        val lon = parts[1].trim().toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
        return GeoPoint(lat, lon)
    }

    private fun offset(x: Double, y: Double) =
        GeoPoint(stop.coordinate.latitude + y * .0009, stop.coordinate.longitude + x * .00105)

    val walk = listOf(
        WalkingEvidence(listOf(offset(-1.5,-.6), offset(-.7,-.6), offset(-.7,0.0)), null, null, 140),
        WalkingEvidence(listOf(offset(-.7,0.0), stop.coordinate, offset(.6,0.0)), null, null, 130),
        WalkingEvidence(listOf(offset(.6,0.0), offset(.6,.5), offset(1.2,.5)), null, null, 110),
    ).mapNotNull { it.stroke() }

    /** A small, irregular synthetic test cell. It never authorizes a native Baidu request. */
    val testArea = Area(AreaKind.MAINLAND, listOf(
        offset(-140.0,-130.0), offset(100.0,-145.0), offset(141.0,-20.0),
        offset(125.0,110.0), offset(-110.0,135.0), offset(-140.0,-130.0),
    ))

    /** Synthetic block lines used as visual controls on both test surfaces. */
    val blocks = buildList {
        for (i in -28..28) {
            val street = i * 1.3 + .6
            add(listOf(offset(street,-33.0), offset(street,33.0)))
            add(listOf(offset(-37.0,i * .6), offset(37.0,i * .6)))
        }
        add(listOf(offset(-8.0,.5),offset(9.0,.5)))
    }
}
