package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.discovery.map.WorldPoint
import cn.anitabi.navigator.ui.discovery.map.toWorld
import cn.anitabi.navigator.ui.discovery.map.worldLength
import cn.anitabi.navigator.ui.discovery.map.wrappedDx

/** Places up to this many times as far out as half of them still belong to a city. */
private const val CITY_REACH = 3.0

/** A city is at least this large, however close together the places of its works are. */
private const val LEAST_CITY_METERS = 3_000.0

/** The places a work has this close to the middle of its own map say most about the city it is filed under. */
private const val HEART_METERS = 20_000.0

/** What these places have of the one vote of their work: enough where it is the only one, and not much against others. */
private const val HEART_SHARE = 0.6

/** How many places are tried as the middle of a city. More of them take longer and hardly move it. */
private const val MIDDLES_TRIED = 60

/** The weights of the places of a work add up to 1 only nearly. */
private const val ROUNDING = 1e-6

/**
 * The places in a city, out of all [places] of the [works] that name it. Many of these works go on to other towns or
 * abroad, and a map with all of that shows half the world. The city lies where the smallest circle holds more than half
 * of what the works show, each work counting the same. What is more than [CITY_REACH] times as far out is somewhere else.
 *
 * A small town may be named by one work alone, and that one can have more to show in the capital. The middle of its own
 * map tells where the town is.
 */
internal fun placesInCity(places: List<DiscoveryPoint>, works: List<DiscoverySubject> = emptyList()): List<DiscoveryPoint> {
    if (places.isEmpty()) return places
    val centers = works.associate { it.id to it.center?.toWorld() }
    val placesOfWorks = places.groupBy { it.subjectId }
    val spots = placesOfWorks.flatMap { (work, shown) -> shown.sharingOneVote(centers[work]) }
    val half = placesOfWorks.size / 2.0 + ROUNDING
    val everyFew = places.size / MIDDLES_TRIED + 1
    val city = spots.filterIndexed { index, _ -> index % everyFew == 0 }
        .fold(CityCircle(spots.first(), Double.MAX_VALUE)) { best, middle -> best.orTheSmallerOneAround(middle, spots, half) }
    val least = city.middle.at.worldLength(LEAST_CITY_METERS)
    val reach = maxOf(city.squaredRadius * CITY_REACH * CITY_REACH, least * least)
    return spots.filter { city.middle.squaredDistanceTo(it) <= reach }.map { it.place }
}

/** All places of a work, whose map opens at [center]. Those around it come first and have more than half of the vote. */
private fun List<DiscoveryPoint>.sharingOneVote(center: WorldPoint?): List<CitySpot> {
    val heart = center?.worldLength(HEART_METERS) ?: 0.0
    val (near, others) = partition { center != null && center.squaredDistanceTo(it.coordinate.toWorld()) <= heart * heart }
    if (near.isEmpty() || others.isEmpty()) return map { CitySpot(it, 1.0 / size) }
    return near.map { CitySpot(it, HEART_SHARE / near.size) } + others.map { CitySpot(it, (1 - HEART_SHARE) / others.size) }
}

private fun WorldPoint.squaredDistanceTo(other: WorldPoint): Double {
    val dx = wrappedDx(other)
    val dy = y - other.y
    return dx * dx + dy * dy
}

private class CitySpot(val place: DiscoveryPoint, val weight: Double) {
    val at = place.coordinate.toWorld()

    fun squaredDistanceTo(other: CitySpot): Double = at.squaredDistanceTo(other.at)
}

private class CityCircle(val middle: CitySpot, val squaredRadius: Double) {
    /** The circle around [middle] that holds [half] of the weight, if it is smaller. Most are not, which shows without sorting. */
    fun orTheSmallerOneAround(middle: CitySpot, spots: List<CitySpot>, half: Double): CityCircle {
        if (spots.sumOf { if (middle.squaredDistanceTo(it) < squaredRadius) it.weight else 0.0 } < half) return this
        val outwards = spots.sortedBy(middle::squaredDistanceTo)
        val held = outwards.runningFold(0.0) { sum, spot -> sum + spot.weight }.drop(1)
        val last = outwards.getOrNull(held.indexOfFirst { it >= half }) ?: return this
        return CityCircle(middle, middle.squaredDistanceTo(last))
    }
}
