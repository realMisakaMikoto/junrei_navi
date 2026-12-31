package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.routing.RouteSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Tells when the next bus of a planned ride reaches the stop where the user gets on. */
fun interface TransitLiveApi {
    /** An answer without a time is a proper one: nobody knows when this bus comes. */
    suspend fun arrival(request: TransitLiveRequest): BackendTransitLiveResponse
}

/** One bus ride, with no more than it takes to find it. The coordinates are in WGS-84. */
@Serializable
data class TransitLiveRequest(
    val lineName: String,
    val direction: String? = null,
    val departureStop: String,
    val arrivalStop: String,
    val boarding: BackendCoordinate,
    val alighting: BackendCoordinate,
    /** Local cross-check for loops whose two directions can share both endpoints. */
    @Transient val stopCount: Int? = null,
)

@Serializable
data class BackendTransitLiveResponse(
    val etaSeconds: Long? = null,
    /** When the prediction was observed, in UTC. */
    val observedAt: String? = null,
    /** Remaining stops to the boarding point, not the length of the passenger's trip. */
    val stopsAway: Int? = null,
    /** The UI counts freshness from observation, not a later memory hit. */
    val ageMillis: Long = 0,
)

/** Only users of the official service ask for bus predictions. */
class SelectedTransitLiveApi(
    private val source: () -> RouteSource,
    official: () -> TransitLiveApi,
) : TransitLiveApi {
    private val official by lazy(official)

    override suspend fun arrival(request: TransitLiveRequest): BackendTransitLiveResponse = when (source()) {
        RouteSource.OFFICIAL -> official.arrival(request)
        RouteSource.OWN_KEYS, RouteSource.OWN_SERVER -> BackendTransitLiveResponse()
    }
}
