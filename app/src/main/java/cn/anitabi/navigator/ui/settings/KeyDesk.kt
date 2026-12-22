package cn.anitabi.navigator.ui.settings

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.backend.OwnServerRoutesApi
import cn.anitabi.navigator.data.network.direct.ProviderKeyCheck
import cn.anitabi.navigator.data.network.direct.ProviderUsageMeter
import cn.anitabi.navigator.data.network.direct.UsageCounter
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.ApiKeyStore
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Everything [RouteServiceScreen] can do, kept apart from it so that a test can stand in. */
interface KeyDesk {
    val keys: ApiKeys

    fun source(): RouteSource

    /** Takes effect with the next route that is asked for. */
    fun choose(source: RouteSource)

    /** False when the phone could not store it; what was there before is kept. */
    suspend fun save(service: KeyService, key: ApiKey): Boolean
    suspend fun remove(service: KeyService)

    /** Returns when the stored key works and otherwise throws what is wrong. */
    suspend fun check(service: KeyService)

    /** The same for the user's own server, with the providers it has keys for. */
    suspend fun checkServer(): Set<MapProvider>
    suspend fun used(counter: UsageCounter): Int
}

class StoredKeyDesk(
    private val store: ApiKeyStore,
    private val settings: AppSettingsStore,
    private val usage: ProviderUsageMeter,
    private val keyCheck: ProviderKeyCheck,
    private val ownServer: OwnServerRoutesApi,
) : KeyDesk {
    override val keys: ApiKeys get() = store

    override fun source(): RouteSource = settings.routeSource()
    override fun choose(source: RouteSource) = settings.setRouteSource(source)
    override suspend fun save(service: KeyService, key: ApiKey): Boolean = withContext(Dispatchers.IO) { store.save(service, key) }
    override suspend fun remove(service: KeyService) = withContext(Dispatchers.IO) { store.remove(service) }
    override suspend fun check(service: KeyService) = keyCheck.check(service)
    override suspend fun checkServer(): Set<MapProvider> = ownServer.check()
    override suspend fun used(counter: UsageCounter): Int = withContext(Dispatchers.IO) { usage.used(counter) }
}

/** The same [desk], and [onChange] hears of every change that may let a refused route through now. */
internal class ReportingKeyDesk(private val desk: KeyDesk, private val onChange: () -> Unit) : KeyDesk by desk {
    override fun choose(source: RouteSource) {
        if (source == desk.source()) return
        desk.choose(source)
        onChange()
    }

    override suspend fun save(service: KeyService, key: ApiKey): Boolean =
        desk.save(service, key).also { isStored -> if (isStored) changed(service) }

    override suspend fun remove(service: KeyService) {
        desk.remove(service)
        changed(service)
    }

    /** The key of the map has no say in the routes. */
    private fun changed(service: KeyService) {
        if (service != KeyService.MAPBOX) onChange()
    }
}
