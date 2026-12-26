package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.Immutable
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.design.WorkColors
import kotlin.math.abs

/** The sign of a line as ARGB: what it is painted in and what is written on it. */
@Immutable
internal data class LinePaint(val ground: Int, val words: Int)

private const val OPAQUE = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()

/** The ink of the light theme. On a light ground it stands in both themes. */
private const val INK = 0xFF242426.toInt()

/** Some sources say white where a line has no colour of its own. No sign is that, and no line can be seen in it. */
private const val NEARLY_WHITE = 0xE6

/** Two colours whose red, green and blue differ by less in all look like the same one on a thin line. */
internal const val LEAST_DISTANCE = 80

/** Colours the app gives to lines that have none: easy to tell apart, and none of them the blue or the grey of the way. */
internal val OWN_LINE_GROUNDS = listOf(
    0xFF2E9E5B, 0xFFD9660F, 0xFF9A55D0, 0xFFD63A4A, 0xFF0E9AA0, 0xFFCF3F9C, 0xFF9C6B3A, 0xFF7F8C1A,
).map(Long::toInt)

private val ON_RAILS = setOf(
    TransitVehicle.SUBWAY, TransitVehicle.LIGHT_RAIL, TransitVehicle.TRAM, TransitVehicle.MONORAIL, TransitVehicle.TRAIN,
)

/**
 * What the rides of a trip are painted in, on the map and on their signs alike. A line has the colour
 * it has in its stations. A railway without a known one gets one of the app's: the same line always
 * asks for the same, and takes another where a line of this trip has it, or one much like it, already.
 */
@Immutable
internal class TripPaints(legs: List<TourLeg>) {
    private val given: Map<String, LinePaint> = legs.mapNotNull(TourLeg::transit).let { rides ->
        val known = rides.mapNotNull { it.ownPaint()?.ground }
        rides.filter { it.ownPaint() == null && transitVehicle(it.vehicleMode) in ON_RAILS }
            .map(TransitLegDetails::rideName).distinct()
            .fold(emptyMap()) { paints, line -> paints + (line to paintFor(line, known, paints.values.map(LinePaint::ground))) }
    }

    /** Null for a bus or a boat without a colour of its own: it is drawn as the way itself. */
    fun of(ride: TransitLegDetails): LinePaint? =
        ride.ownPaint() ?: given[ride.rideName()].takeIf { transitVehicle(ride.vehicleMode) in ON_RAILS }

    private fun paintFor(line: String, known: List<Int>, given: List<Int>): LinePaint {
        val first = line.hashCode().mod(OWN_LINE_GROUNDS.size)
        val inOrder = OWN_LINE_GROUNDS.drop(first) + OWN_LINE_GROUNDS.take(first)
        val free = inOrder.filterNot(given::contains).ifEmpty { inOrder }
        return LinePaint(free.firstOrNull { ground -> known.none { colorDistance(it, ground) < LEAST_DISTANCE } } ?: free.first(), WHITE)
    }
}

private fun TransitLegDetails.ownPaint(): LinePaint? {
    val ground = argbOrNull(lineColor)?.takeUnless(::isNearlyWhite) ?: return null
    val named = argbOrNull(lineTextColor)?.takeIf { WorkColors.contrast(it, ground) >= WorkColors.MIN_CONTRAST }
    return LinePaint(ground, named ?: if (WorkColors.contrast(WHITE, ground) >= WorkColors.MIN_CONTRAST) WHITE else INK)
}

internal fun colorDistance(a: Int, b: Int): Int = listOf(16, 8, 0).sumOf { abs(((a shr it) and 0xFF) - ((b shr it) and 0xFF)) }

private fun argbOrNull(color: String?): Int? =
    color?.removePrefix("#")?.takeIf { it.length == 6 }?.toIntOrNull(16)?.let { it or OPAQUE }

private fun isNearlyWhite(argb: Int): Boolean = listOf(16, 8, 0).all { (argb shr it) and 0xFF >= NEARLY_WHITE }
