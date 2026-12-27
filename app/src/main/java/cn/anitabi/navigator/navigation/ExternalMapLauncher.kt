package cn.anitabi.navigator.navigation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import java.net.URLEncoder
import java.util.Locale

/**
 * Opens a link from [externalMapUrl] in its map app, or Google Maps in a browser when the app is
 * missing. AMap has no such second way: its web links do not say which coordinates they take, and
 * WGS-84 ones would land a few hundred metres off. Returns false when nothing could open it.
 */
internal fun openInExternalMap(context: Context, app: ExternalMapApp, url: String): Boolean =
    externalMapPackages(app).any { packageName -> context.view(url, packageName) }

/** Packages to try in order; null leaves the choice to the system, which is the browser. */
internal fun externalMapPackages(app: ExternalMapApp): List<String?> = when (app) {
    ExternalMapApp.GOOGLE_MAPS -> listOf("com.google.android.apps.maps", null)
    ExternalMapApp.AMAP -> listOf("com.autonavi.minimap")
}

/** Directions to [destination]. Without a start in the link, the map app uses the phone's own position. */
internal fun externalMapUrl(
    app: ExternalMapApp,
    mode: TravelMode,
    destination: GeoPoint,
    destinationName: String,
    sourceApplication: String,
): String = when (app) {
    ExternalMapApp.GOOGLE_MAPS -> "https://www.google.com/maps/dir/?" + query(
        "api" to "1",
        "destination" to "${destination.latitude.toDegrees()},${destination.longitude.toDegrees()}",
        "travelmode" to mode.googleTravelMode,
    )
    ExternalMapApp.AMAP -> "amapuri://route/plan/?" + query(
        "sourceApplication" to sourceApplication,
        "dlat" to destination.latitude.toDegrees(),
        "dlon" to destination.longitude.toDegrees(),
        "dname" to destinationName.toPlainName(),
        // These are WGS-84; AMap shifts them onto its own map.
        "dev" to "1",
        "t" to mode.amapRouteType,
    )
}

/**
 * One ride in AMap, from the stop to get on at to the one to get off at. AMap says there in how many
 * minutes the bus comes, which it gives to no other app.
 */
internal fun amapRideUrl(ride: TourLeg, sourceApplication: String): String = "amapuri://route/plan/?" + query(
    "sourceApplication" to sourceApplication,
    "slat" to ride.from.latitude.toDegrees(),
    "slon" to ride.from.longitude.toDegrees(),
    "sname" to ride.transit?.departureStop?.toPlainName(),
    "dlat" to ride.to.latitude.toDegrees(),
    "dlon" to ride.to.longitude.toDegrees(),
    "dname" to ride.transit?.arrivalStop?.toPlainName(),
    "dev" to "1",
    "t" to TravelMode.TRANSIT.amapRouteType,
)

private fun Context.view(url: String, packageName: String?): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        .setPackage(packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** Leaves out parameters without a value. */
private fun query(vararg parameters: Pair<String, String?>): String = parameters
    .mapNotNull { (name, value) -> value?.let { "$name=${URLEncoder.encode(it, "UTF-8").replace("+", "%20")}" } }
    .joinToString("&")

private fun Double.toDegrees(): String = String.format(Locale.ROOT, "%.6f", this)

private fun String.toPlainName(): String? =
    map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(MAX_NAME_LENGTH).ifEmpty { null }

private const val MAX_NAME_LENGTH = 100

private val TravelMode.googleTravelMode: String
    get() = when (this) {
        TravelMode.DRIVE -> "driving"
        TravelMode.TRANSIT -> "transit"
        TravelMode.WALK -> "walking"
        TravelMode.BIKE -> "bicycling"
    }

private val TravelMode.amapRouteType: String
    get() = when (this) {
        TravelMode.DRIVE -> "0"
        TravelMode.TRANSIT -> "1"
        TravelMode.WALK -> "2"
        TravelMode.BIKE -> "3"
    }
