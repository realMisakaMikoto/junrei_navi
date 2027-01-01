package cn.anitabi.navigator.ui.basemap

import android.Manifest
import android.content.pm.PackageManager
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/** One immutable provider-policy index per process. The camera permit and calibration are page-local. */
internal object MainlandIndex {
    fun load(app: AnitabiApplication) = CoroutineScope(Dispatchers.Default).async(start = CoroutineStart.LAZY) {
        if (BuildConfig.TRIAL_SCOPE) MainlandCoverage.load { app.assets.open(it) }
        else ViewportCoverage.unavailable
    }
    private var value: kotlinx.coroutines.Deferred<ViewportCoverage>? = null
    @Synchronized fun shared(app: AnitabiApplication) = value ?: load(app).also { value = it }
}

internal fun createTrial(app: AnitabiApplication, token: ApiKey?): ReviewedTrial = DeviceTrial(app, token)

internal class DeviceTrial(
    private val app: AnitabiApplication,
    override val globalToken: ApiKey?,
) : ReviewedTrial {
    private val allowedScenes = BuildConfig.BASEMAP_SCENES.split(',').filter(String::isNotBlank)
        .mapTo(mutableSetOf(Scene.SAMPLE), Scene::valueOf)
    private var accepted: BusinessCamera? = null
    private var checkedRevision: Int? = null
    override suspend fun coverage() = MainlandIndex.shared(app).await()
    // The full field build uses the same reviewed public style as the installed app.
    // The separate map-only lab still uses OpenFreeMap, even with the same device ID.
    override val globalRights = GlobalRights(
        mapboxForAudience = BuildConfig.APPLICATION_ID == "cn.anitabi.navigator" ||
            (BuildConfig.APPLICATION_ID == "cn.anitabi.navigator.baidutest" && BuildConfig.BUILD_TYPE == "fieldTest" &&
                BuildConfig.TRIAL_SCOPE && BuildConfig.TRIAL_COST_BOUNDED),
        openFreeMapForAudience = true, downloadedMaps = true,
    )
    override val projection = StreetProjection()
    override val access: Access get() = Access(
        enabled = true, scenes = allowedScenes, globalAllowed = true,
        channelAllowed = BuildConfig.TRIAL_SCOPE, keyBound = BuildConfig.BAIDU_API_KEY_CONFIGURED,
        consent = app.container.baiduStreetConsent.agreed.value,
        online = app.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED &&
            !app.container.isOffline(),
        sdkAvailable = true, requestsBounded = BuildConfig.TRIAL_COST_BOUNDED,
        // Reviewed builds may prepare a passive texture underneath the sole visible map.
        // The same access check gates both view construction and every camera command.
        concurrentViewsAllowed = BuildConfig.TRIAL_SCOPE && BuildConfig.TRIAL_COST_BOUNDED,
    )

    override fun authorize(camera: BusinessCamera?, offlineRevision: Int?) {
        accepted = camera
        checkedRevision = offlineRevision
    }

    override fun permits(snapshot: CameraSnapshot, zoom: Float, anchor: ScreenPoint): Boolean {
        if (snapshot.camera !== accepted || !projection.accepts(snapshot, zoom, anchor)) return false
        val gate = access
        return gate.enabled && gate.online && gate.keyBound && gate.channelAllowed && gate.requestsBounded &&
            gate.consent == true && snapshot.scene in gate.scenes &&
            checkedRevision == app.container.offlineLibrary.revision.value
    }
}
