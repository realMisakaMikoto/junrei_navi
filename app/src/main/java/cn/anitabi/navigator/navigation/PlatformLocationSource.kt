package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint

/** The platform location providers the app may ask; PASSIVE only ever supplies cached fixes. */
enum class LocationSourceKind { FUSED, GPS, NETWORK, PASSIVE }

/** One platform fix with its uncertainty and its age at the moment it was read. */
data class LocationSample(
    val kind: LocationSourceKind,
    val coordinate: GeoPoint,
    /** Horizontal accuracy in metres; positive infinity when the platform did not report one. */
    val accuracyMeters: Double,
    val ageMillis: Long,
    val capturedAtEpochMillis: Long,
    val elapsedRealtimeMillis: Long,
)

/**
 * The narrow slice of the platform the resolver needs, so the policy can be tested without
 * `LocationManager`. Implementations report an unusable provider as `null` or an empty list,
 * never as a permission failure: one provider refusing must not hide the others.
 */
interface PlatformLocationSource {
    fun locationEnabled(): Boolean

    /** Whether the device has [kind] at all, switched on or not. */
    fun hasProvider(kind: LocationSourceKind): Boolean

    /** Whether [kind] is switched on; `false` for a provider the device does not have. */
    fun providerEnabled(kind: LocationSourceKind): Boolean

    /** Providers that exist, are switched on and may be asked with the granted permission. */
    fun requestable(fine: Boolean): List<LocationSourceKind>

    fun lastKnown(kind: LocationSourceKind): LocationSample?

    /** One current fix from [kind], or `null` when that provider cannot produce one. */
    suspend fun current(kind: LocationSourceKind): LocationSample?
}

fun LocationSample.toQualifiedFix(): QualifiedLocationFix = QualifiedLocationFix(
    coordinate = coordinate,
    accuracyMeters = accuracyMeters,
    capturedAtEpochMillis = capturedAtEpochMillis,
    elapsedRealtimeMillis = elapsedRealtimeMillis,
)
