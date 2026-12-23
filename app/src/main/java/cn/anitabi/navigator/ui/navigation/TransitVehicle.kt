package cn.anitabi.navigator.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Commute
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.DirectionsRailway
import androidx.compose.material.icons.rounded.LocalTaxi
import androidx.compose.material.icons.rounded.Subway
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Tram
import androidx.compose.ui.graphics.vector.ImageVector
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.TransitCopy
import java.util.Locale

/** What carries the user along one leg of a transit trip: one word and one picture for it, wherever it is shown. */
internal enum class TransitVehicle(val word: String) {
    WALK(TransitCopy.WALK),
    TAXI(TransitCopy.TAXI),
    SUBWAY(TransitCopy.SUBWAY),
    LIGHT_RAIL(TransitCopy.LIGHT_RAIL),
    TRAM(TransitCopy.TRAM),
    MONORAIL(TransitCopy.MONORAIL),
    TRAIN(TransitCopy.TRAIN),
    COACH(TransitCopy.COACH),
    BUS(TransitCopy.BUS),
    FERRY(TransitCopy.FERRY),
    CABLE_CAR(TransitCopy.CABLE_CAR),

    /** Nobody knows which: the word and the picture are for public transport as a whole. */
    OTHER(TransitCopy.TRANSIT),
}

/**
 * The vehicle behind the type a route service gives a ride. Google has the long list, Transitous
 * and AMap use some of the same names. A type that is not known is never passed off as a bus.
 */
internal fun transitVehicle(type: String): TransitVehicle = when (type.uppercase(Locale.ROOT)) {
    "SUBWAY", "METRO", "METRO_RAIL" -> TransitVehicle.SUBWAY
    "LIGHT_RAIL" -> TransitVehicle.LIGHT_RAIL
    "TRAM" -> TransitVehicle.TRAM
    "MONORAIL" -> TransitVehicle.MONORAIL
    "RAIL", "TRAIN", "HEAVY_RAIL", "COMMUTER_TRAIN", "HIGH_SPEED_TRAIN", "LONG_DISTANCE_TRAIN" -> TransitVehicle.TRAIN
    "INTERCITY_BUS" -> TransitVehicle.COACH
    "BUS", "TROLLEYBUS", "SHARE_TAXI" -> TransitVehicle.BUS
    "FERRY" -> TransitVehicle.FERRY
    "CABLE_CAR", "FUNICULAR", "GONDOLA_LIFT" -> TransitVehicle.CABLE_CAR
    else -> TransitVehicle.OTHER
}

/** How a leg of a transit trip is travelled: a ride by its vehicle, everything else on foot or by taxi. */
internal fun TourLeg.vehicle(): TransitVehicle = transit?.let { transitVehicle(it.vehicleMode) } ?: when (mode) {
    TravelMode.WALK -> TransitVehicle.WALK
    TravelMode.DRIVE -> TransitVehicle.TAXI
    TravelMode.BIKE, TravelMode.TRANSIT -> TransitVehicle.OTHER
}

internal fun TransitVehicle.picture(): ImageVector = when (this) {
    TransitVehicle.WALK -> Icons.AutoMirrored.Rounded.DirectionsWalk
    TransitVehicle.TAXI -> Icons.Rounded.LocalTaxi
    TransitVehicle.SUBWAY -> Icons.Rounded.Subway
    TransitVehicle.LIGHT_RAIL, TransitVehicle.TRAM -> Icons.Rounded.Tram
    TransitVehicle.MONORAIL -> Icons.Rounded.DirectionsRailway
    TransitVehicle.TRAIN -> Icons.Rounded.Train
    TransitVehicle.COACH, TransitVehicle.BUS -> Icons.Rounded.DirectionsBus
    TransitVehicle.FERRY -> Icons.Rounded.DirectionsBoat
    // There is no picture of a cable car. This one shows two vehicles, so it names neither.
    TransitVehicle.CABLE_CAR, TransitVehicle.OTHER -> Icons.Rounded.Commute
}

/** What a ride is called on a sign: its line, and without one the kind of vehicle. */
internal fun TransitLegDetails.rideName(): String = line?.takeIf(String::isNotBlank) ?: transitVehicle(vehicleMode).word

/** Now and then a service only says that there is a ride, and nothing else about it. */
internal fun TourLeg.rideName(): String = transit?.rideName() ?: vehicle().word

/**
 * The word for the picture that stands beside [name], for a screen reader. Null where the name
 * already says it, and where nobody knows what kind of vehicle it is.
 */
internal fun TransitVehicle.wordBeside(name: String): String? = word.takeUnless { this == TransitVehicle.OTHER || it in name }

/** The ride in words alone, where no picture stands beside its line. */
internal fun TransitLegDetails.rideInWords(): String {
    val name = rideName()
    return listOfNotNull(transitVehicle(vehicleMode).wordBeside(name), name).joinToString(" ")
}

/** Which way the ride goes, as its signs say it: at the stop it tells one platform from the other. */
internal fun TransitLegDetails.towards(): String? = direction?.takeIf(String::isNotBlank)?.let(TransitCopy::towards)

/** How many stops the user stays on for, the one to get off at included; null where nobody says. */
internal fun TransitLegDetails.rideLength(): String? = stopCount?.takeIf { it > 0 }?.let(TransitCopy::rideStops)
