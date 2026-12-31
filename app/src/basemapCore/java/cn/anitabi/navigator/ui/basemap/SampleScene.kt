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
    fun find(query: String): DiscoveryCameraPosition? = when (val term = query.trim()) {
        "东亚" -> overview
        "上海", "上海田子坊" -> shanghai
        else -> destinations[term]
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
