package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.anitabi.AnitabiLiteDto
import cn.anitabi.navigator.data.network.anitabi.AnitabiPointDto

/**
 * One answer of the place service, which may leave out a part of what it has. A place of the [older]
 * copy stays when this answer lists it without a position, or when it lists fewer places than it
 * announces. A place that a whole list leaves out is gone.
 *
 * Throws [ApiException.InvalidResponse] when the work has places and none of them can be shown.
 */
internal fun pilgrimageDataFrom(
    lite: AnitabiLiteDto,
    rows: List<AnitabiPointDto>,
    older: PilgrimageData?,
): PilgrimageData {
    val given = assemblePilgrimageData(lite, rows)
    val givenIds = given.points.mapTo(HashSet()) { it.id }
    val listedIds = rows.mapTo(HashSet()) { it.id }
    val isWholeList = lite.pointsLength != null && rows.size >= lite.pointsLength
    val leftOut = older?.points.orEmpty().filter { it.id !in givenIds && (it.id in listedIds || !isWholeList) }
    val data = given.copy(points = given.points + leftOut)
    if (data.points.isEmpty() && (rows.isNotEmpty() || data.expectedPointCount > 0)) {
        throw ApiException.InvalidResponse(IllegalStateException("None of the places has a position"))
    }
    return data
}
