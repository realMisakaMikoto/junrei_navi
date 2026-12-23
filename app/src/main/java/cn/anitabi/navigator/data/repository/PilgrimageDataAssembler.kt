package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.joinedPlaceName
import cn.anitabi.navigator.data.network.anitabi.AnitabiLiteDto
import cn.anitabi.navigator.data.network.anitabi.AnitabiPointDto
import kotlinx.serialization.Serializable

fun assemblePilgrimageData(
    lite: AnitabiLiteDto,
    detailDtos: List<AnitabiPointDto>,
): PilgrimageData {
    val points = detailDtos.mapNotNull(AnitabiPointDto::toPilgrimagePointOrNull)
    val warnings = buildSet {
        if (points.size < detailDtos.size) add(PilgrimageWarning.INVALID_COORDINATES_SKIPPED)
        if (lite.pointsLength == null || points.size < lite.pointsLength) add(PilgrimageWarning.PARTIAL_DATA)
    }
    return PilgrimageData(
        anime = lite.toAnime(),
        points = points,
        expectedPointCount = lite.pointsLength ?: points.size,
        warnings = warnings,
    ).withEachPlaceOnce()
}

/** The service may name a place twice. The lists of the app tell places apart by their id and can not show one twice. */
internal fun PilgrimageData.withEachPlaceOnce(): PilgrimageData = copy(points = points.distinctBy { it.id })

fun mergePilgrimageData(selections: Collection<PilgrimageData>): PilgrimageData? {
    if (selections.isEmpty()) return null
    val multipleAnime = selections.size > 1
    val mergedAnime = if (multipleAnime) {
        Anime(
            subjectId = 0,
            name = selections.joinToString(" + ") { it.anime.name },
            // Named after the work chosen first: several trips of "2 部作品" could not be told apart.
            nameCn = "《${selections.first().anime.let { it.nameCn ?: it.name }}》等 ${selections.size} 部作品",
            imageUrl = selections.first().anime.imageUrl,
        )
    } else {
        selections.single().anime
    }
    val points = selections.flatMap { data ->
        data.points.map { point ->
            point.copy(
                id = scopedPilgrimagePointId(data.anime.subjectId, point.id),
                name = if (multipleAnime) joinedPlaceName(data.anime, point.name) else point.name,
            )
        }
    }
    return PilgrimageData(
        anime = mergedAnime,
        points = points,
        expectedPointCount = selections.sumOf(PilgrimageData::expectedPointCount),
        warnings = selections.flatMap(PilgrimageData::warnings).toSet(),
    )
}

internal fun scopedPilgrimagePointId(subjectId: Long, pointId: String): String = "$subjectId::$pointId"

@Serializable
data class PilgrimageData(
    val anime: Anime,
    val points: List<PilgrimagePoint>,
    val expectedPointCount: Int,
    val warnings: Set<PilgrimageWarning> = emptySet(),
)

@Serializable
enum class PilgrimageWarning {
    /** The answer gave fewer places than it announced, or did not announce how many there are. */
    PARTIAL_DATA,
    INVALID_COORDINATES_SKIPPED,
}
