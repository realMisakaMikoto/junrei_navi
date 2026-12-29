package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.baidu.BaiduVerification
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
internal enum class PlaceSource(val title: String) { GOOGLE("Google 地图"), BAIDU("百度地图") }

@Serializable
internal data class PlaceQuery(val query: String, val source: PlaceSource)

@Serializable
internal data class FoundPlace(val name: String, val address: String? = null, val coordinate: BackendCoordinate) {
    val point get() = GeoPoint(coordinate.latitude, coordinate.longitude)
}

@Serializable
internal enum class PlaceSearchStatus { OK, CHECK_REQUIRED }

@Serializable
internal data class PlaceResults(val source: PlaceSource, val status: PlaceSearchStatus, val places: List<FoundPlace>) {
    fun checked(request: PlaceQuery): PlaceResults {
        if (source != request.source || places.size > 8 || status != PlaceSearchStatus.OK && places.isNotEmpty() ||
            places.any { it.name.isBlank() || it.name.length > 256 || (it.address?.length ?: 0) > 256 ||
                it.coordinate.latitude !in -90.0..90.0 || it.coordinate.longitude !in -180.0..180.0 }) {
            throw ApiException.InvalidResponse(IllegalArgumentException("Invalid place search response"))
        }
        return this
    }
}

internal interface PlaceLookup {
    val available: Boolean
    suspend fun find(query: String, provider: PlaceSource, page: BaiduVerification? = null): PlaceResults
}

/** A separate HTTP client keeps searches out of the route queue. Sign in only on explicit submission. */
internal class PlaceSearch(
    private val source: () -> RouteSource,
    private val baidu: suspend (String, BaiduVerification) -> PlaceResults = { _, _ -> throw ApiException.ProviderDisabled() },
    private val sourceChanges: StateFlow<RouteSource>? = null,
    client: () -> BackendApi,
) : PlaceLookup {
    private val api by lazy(client)
    override val available get() = source() == RouteSource.OFFICIAL

    override suspend fun find(query: String, provider: PlaceSource, page: BaiduVerification?): PlaceResults {
        if (!available) throw ApiException.BackendUnavailable()
        val term = query.trim()
        if (term.isEmpty() || term.length > 120 || term.any(Char::isISOControl)) throw ApiException.InvalidArgument()
        val input = PlaceQuery(term, provider)
        suspend fun submit() = when (provider) {
            PlaceSource.GOOGLE -> api.places(input)
            PlaceSource.BAIDU -> baidu(term, requireNotNull(page)).checked(input)
        }
        return sourceChanges?.whileOfficial { submit() } ?: submit()
    }
}
