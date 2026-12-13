package cn.anitabi.navigator.ui.discovery

import android.content.Context
import androidx.core.content.edit
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition

/** Stores the user's view, independently of public data and itinerary coordinates. */
class DiscoveryPreferences(context: Context) : DiscoveryCameraStore {
    private val preferences = context.getSharedPreferences("discovery_view", Context.MODE_PRIVATE)

    override fun lastCamera(): DiscoveryCameraPosition? = runCatching {
        // Before v0.4 a camera saved on the AMap view was in GCJ-02; it is dropped, not shifted.
        val wgs84 = preferences.getString(CRS_KEY, null) == WGS84 ||
            preferences.getString(LEGACY_PROVIDER_KEY, null) == LEGACY_GOOGLE
        if (!wgs84) return null
        DiscoveryCameraPosition(
            center = GeoPoint(
                Double.fromBits(preferences.getLong("latitude", 0)),
                Double.fromBits(preferences.getLong("longitude", 0)),
            ),
            zoom = preferences.getFloat("zoom", 5f),
            bearing = preferences.getFloat("bearing", 0f),
            tilt = preferences.getFloat("tilt", 0f),
        ).takeIf { it.zoom.isFinite() && it.bearing.isFinite() && it.tilt.isFinite() }
    }.getOrNull()

    override fun recentSubjects(): List<Long> = preferences.getString("recent_subjects", null)
        ?.split(',')?.mapNotNull(String::toLongOrNull).orEmpty()

    override fun saveRecentSubjects(ids: List<Long>) {
        preferences.edit { putString("recent_subjects", ids.joinToString(",")) }
    }

    override fun saveCamera(camera: DiscoveryCameraPosition) {
        preferences.edit {
            remove(LEGACY_PROVIDER_KEY)
            putString(CRS_KEY, WGS84)
            putLong("latitude", camera.center.latitude.toBits())
            putLong("longitude", camera.center.longitude.toBits())
            putFloat("zoom", camera.zoom)
            putFloat("bearing", camera.bearing)
            putFloat("tilt", camera.tilt)
        }
    }

    private companion object {
        const val CRS_KEY = "crs"
        const val WGS84 = "WGS84"
        const val LEGACY_PROVIDER_KEY = "provider"
        const val LEGACY_GOOGLE = "GOOGLE"
    }
}
