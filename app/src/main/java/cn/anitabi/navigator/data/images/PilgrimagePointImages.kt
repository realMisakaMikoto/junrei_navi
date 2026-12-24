package cn.anitabi.navigator.data.images

import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.core.model.withName

/** Public image metadata may fill an absent reference without replacing a user-owned point. */
fun PilgrimagePoint.withMissingAnitabiImage(reference: String?): PilgrimagePoint {
    if (imageUrl != null) return this
    val normalized = AnitabiImageReference.normalize(reference) ?: return this
    return copy(imageUrl = normalized)
}

/**
 * The place with the name and the picture it lacks, as far as [known] has them by now. Whether the
 * work stands in front of the name depends on how many works its trip goes through, not on [known].
 */
internal fun PilgrimagePoint.withMissingLooksOf(known: PilgrimagePoint?): PilgrimagePoint =
    if (known == null) this else withMissingAnitabiImage(known.imageUrl).copy(name = withName(name, placeNameOf(known.name).name))

/** The places with the names and pictures they lack, as far as those that are [known] have them by now. */
internal fun List<PilgrimagePoint>.withMissingLooksOf(known: List<PilgrimagePoint>): List<PilgrimagePoint> {
    val byId = known.associateBy(PilgrimagePoint::id)
    return map { it.withMissingLooksOf(byId[it.id]) }
}

/** Pictures and names are for the eye and may come later; no route depends on them. */
internal fun List<PilgrimagePoint>.samePlanningPoints(other: List<PilgrimagePoint>): Boolean =
    size == other.size && indices.all { index ->
        this[index] == other[index] || this[index].withoutLooks() == other[index].withoutLooks()
    }

internal fun PilgrimagePoint.withoutLooks(): PilgrimagePoint = copy(imageUrl = null, name = "")
