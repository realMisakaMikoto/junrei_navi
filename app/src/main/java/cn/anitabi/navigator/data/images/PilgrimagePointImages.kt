package cn.anitabi.navigator.data.images

import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.isNameMissing

/** Public image metadata may fill an absent reference without replacing a user-owned point. */
fun PilgrimagePoint.withMissingAnitabiImage(reference: String?): PilgrimagePoint {
    if (imageUrl != null) return this
    val normalized = AnitabiImageReference.normalize(reference) ?: return this
    return copy(imageUrl = normalized)
}

/** The place with the name and the picture it lacks, as far as [known] has them by now. */
internal fun PilgrimagePoint.withMissingLooksOf(known: PilgrimagePoint?): PilgrimagePoint =
    if (known == null) this else withMissingAnitabiImage(known.imageUrl).copy(name = if (isNameMissing(name)) known.name else name)

/** Pictures and names are for the eye and may come later; no route depends on them. */
internal fun List<PilgrimagePoint>.samePlanningPoints(other: List<PilgrimagePoint>): Boolean =
    size == other.size && indices.all { index ->
        this[index] == other[index] || this[index].withoutLooks() == other[index].withoutLooks()
    }

private fun PilgrimagePoint.withoutLooks(): PilgrimagePoint = copy(imageUrl = null, name = "")
