package cn.anitabi.navigator.navigation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import java.net.URLEncoder
import java.util.Locale
import kotlinx.serialization.Serializable

internal const val BAIDU_MAPS = "com.baidu.BaiduMap"
internal const val GOOGLE_MAPS = "com.google.android.apps.maps"
internal const val AMAP_MAPS = "com.autonavi.minimap"

/** A search has only a name. A ride may also supply its boarding stop. */
@Serializable
internal data class MapTarget(
    val name: String,
    val destination: GeoPoint? = null,
    val mode: TravelMode? = null,
    val origin: GeoPoint? = null,
    val originName: String? = null,
) {
    val copyText: String get() = listOfNotNull(name.toPlainName(), destination?.degrees()).joinToString(" ")

    companion object {
        fun ride(leg: TourLeg) = MapTarget(
            leg.transit?.arrivalStop.orEmpty(), leg.to, TravelMode.TRANSIT, leg.from, leg.transit?.departureStop,
        )
    }
}

internal data class MapOption(val packageName: String, val label: String, val viewOnly: Boolean)
internal data class MapChoice(val option: MapOption, val remember: Boolean)

/** An installed default is valid only if this specific operation is available. */
internal fun defaultMap(options: List<MapOption>, saved: String?): MapOption? =
    options.singleOrNull { it.packageName == saved && (!it.viewOnly || saved !in nativeMaps) }

private val nativeMaps = listOf(BAIDU_MAPS, AMAP_MAPS, GOOGLE_MAPS)

/** Use an innocuous query to discover handlers. Only the selected package gets the real destination. */
@Suppress("DEPRECATION")
internal fun Context.availableMaps(target: MapTarget): List<MapOption> {
    val pm = packageManager
    val probe = if (target.destination == null) MapTarget("地图") else MapTarget("地图", GeoPoint(0.0, 0.0), target.mode)
    val options = linkedMapOf<String, MapOption>()
    fun find(url: String, pkg: String?, viewOnly: Boolean) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).setPackage(pkg)
        for (info in pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)) {
            val activity = info.activityInfo ?: continue
            val handler = activity.packageName
            if (!activity.exported || !activity.enabled || handler == packageName || (pkg != null && handler != pkg)) continue
            val label = info.loadLabel(pm).toString().toPlainName() ?: handler
            options.putIfAbsent(handler, MapOption(handler, label, viewOnly))
        }
    }
    for (pkg in nativeMaps) find(probe.link(pkg, packageName), pkg, false)
    find(probe.geoLink(), null, target.destination != null)
    return options.values.toList()
}

/** Always send an explicit package. A disappearing app can never redirect a trip to a browser. */
internal fun Context.openExternalMap(target: MapTarget, option: MapOption): Boolean {
    val url = if (option.viewOnly) target.geoLink() else target.link(option.packageName, packageName)
    val intent = Intent(Intent.ACTION_VIEW, url.toUri()).setPackage(option.packageName)
    if (this !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal fun MapTarget.link(pkg: String, source: String): String {
    if (destination == null || mode == null) return when (pkg) {
        GOOGLE_MAPS -> "https://www.google.com/maps/search/?" + query("api" to "1", "query" to name)
        BAIDU_MAPS -> "baidumap://map/place/search?" + query("query" to name, "region" to "全国", "src" to source)
        AMAP_MAPS -> "androidamap://poi?" + query("sourceApplication" to source, "keywords" to name, "dev" to "0")
        else -> geoLink()
    }
    return when (pkg) {
        GOOGLE_MAPS -> "https://www.google.com/maps/dir/?" + query(
            "api" to "1",
            "origin" to origin?.degrees(),
            "destination" to destination.degrees(),
            "travelmode" to mode.googleTravelMode,
        )
        BAIDU_MAPS -> "baidumap://map/direction?" + query(
            "origin" to (origin?.degrees() ?: "我的位置"),
            "destination" to destination.degrees(),
            "coord_type" to "wgs84",
            "mode" to if (mode == TravelMode.BIKE) "riding" else mode.googleTravelMode,
            "src" to source,
        )
        AMAP_MAPS -> "amapuri://route/plan/?" + query(
            "sourceApplication" to source,
            "slat" to origin?.latitude?.toDegrees(),
            "slon" to origin?.longitude?.toDegrees(),
            "sname" to originName?.toPlainName(),
            "dlat" to destination.latitude.toDegrees(),
            "dlon" to destination.longitude.toDegrees(),
            "dname" to name.toPlainName(),
            "dev" to "1",
            "t" to mode.amapRouteType,
        )
        else -> geoLink()
    }
}

private fun MapTarget.geoLink(): String {
    val point = destination?.degrees()
    val search = if (point == null) name else point + (name.toPlainName()?.let { "($it)" } ?: "")
    return "geo:${point ?: "0,0"}?" + query("q" to search)
}

private fun query(vararg parameters: Pair<String, String?>): String = parameters
    .mapNotNull { (name, value) -> value?.let { "$name=${URLEncoder.encode(it, "UTF-8").replace("+", "%20")}" } }
    .joinToString("&")

private fun GeoPoint.degrees() = "${latitude.toDegrees()},${longitude.toDegrees()}"
private fun Double.toDegrees(): String = String.format(Locale.ROOT, "%.6f", this)
private fun String.toPlainName(): String? =
    map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(100).ifEmpty { null }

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
