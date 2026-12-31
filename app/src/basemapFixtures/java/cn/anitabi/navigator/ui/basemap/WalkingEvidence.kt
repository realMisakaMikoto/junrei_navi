package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.network.baidu.roadShape
import cn.anitabi.navigator.ui.map.withoutConsecutiveDuplicates

/** A single synthetic step, or a step held in memory during an approved comparison. */
internal data class WalkingEvidence(
    val waypoints: List<GeoPoint>,
    val entrance: GeoPoint?,
    val exit: GeoPoint?,
    val metres: Int,
) {
    val processed get() = roadShape(waypoints, entrance, exit, metres)

    /** Conservative drawing candidate only. No inference of turns or connections across step boundaries. */
    fun stroke(): WalkingStroke? {
        val measured = waypoints.withoutConsecutiveDuplicates()
        if (measured.size >= 2) return WalkingStroke(measured, dotted = false)
        val sparse = processed.withoutConsecutiveDuplicates()
        return if (sparse.size >= 2 && sparse.first() != sparse.last())
            WalkingStroke(listOf(sparse.first(), sparse.last()), dotted = true) else null
    }
}

internal data class WalkingStroke(val points: List<GeoPoint>, val dotted: Boolean)
