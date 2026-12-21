package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SelectedRoutesApiTest {
    private var selected = RouteSource.OFFICIAL
    private val made = mutableListOf<RouteSource>()
    private val asked = mutableListOf<String>()
    private var failure: ApiException? = null

    private val api = SelectedRoutesApi(
        source = { selected },
        official = make(RouteSource.OFFICIAL),
        ownKeys = make(RouteSource.OWN_KEYS),
        ownServer = make(RouteSource.OWN_SERVER),
    )

    private fun make(source: RouteSource): () -> RoutesApi = {
        made += source
        Recorder(source)
    }

    private fun askBoth() = runBlocking {
        api.matrix(TravelMode.WALK, PLACES, RouteObjective.FASTEST, null, MapProvider.GOOGLE, CoordinateSystem.WGS84)
        api.route(
            mode = TravelMode.TRANSIT,
            locations = PLACES,
            departureTime = null,
            arrivalTime = "then",
            transitRoutingPreference = TransitRoutingPreference.LESS_WALKING,
            transitTravelModes = setOf(TransitTravelMode.BUS),
            expectedProvider = MapProvider.TRANSITOUS,
            expectedCoordinateSystem = CoordinateSystem.WGS84,
            walkFallbackProvider = MapProvider.GOOGLE,
        )
    }

    @Test
    fun `someone who uses their own keys or server never even makes the official client`() {
        for (source in listOf(RouteSource.OWN_KEYS, RouteSource.OWN_SERVER)) {
            selected = source
            askBoth()
        }
        // The official client is what signs in, so it must not exist either.
        assertEquals(listOf(RouteSource.OWN_KEYS, RouteSource.OWN_SERVER), made)
        assertEquals(listOf("OWN_KEYS matrix", "OWN_KEYS route", "OWN_SERVER matrix", "OWN_SERVER route"), asked)
    }

    @Test
    fun `a new choice counts from the next request, and each client is made once`() {
        val choices = listOf(RouteSource.OFFICIAL, RouteSource.OWN_SERVER, RouteSource.OFFICIAL)
        for (choice in choices) {
            selected = choice
            askBoth()
        }
        assertEquals(listOf(RouteSource.OFFICIAL, RouteSource.OWN_SERVER), made)
        assertEquals(choices.flatMap { listOf(it.name, it.name) }, asked.map { it.substringBefore(' ') })
    }

    @Test
    fun `a failure comes back and nobody else is asked`() {
        failure = ApiException.KeyMissing(KeyService.GOOGLE)
        selected = RouteSource.OWN_KEYS
        assertEquals(failure, assertThrows(ApiException.KeyMissing::class.java) { askBoth() })
        assertEquals(listOf(RouteSource.OWN_KEYS), made)
        assertEquals(1, asked.size)
    }

    private inner class Recorder(private val source: RouteSource) : RoutesApi {
        override suspend fun matrix(
            mode: TravelMode,
            coordinates: List<GeoPoint>,
            objective: RouteObjective,
            departureTime: String?,
            expectedProvider: MapProvider,
            expectedCoordinateSystem: CoordinateSystem,
            firstIsOriginOnly: Boolean,
        ): BackendMatrixResponse {
            asked += "$source matrix"
            failure?.let { throw it }
            assertEquals(listOf(TravelMode.WALK, PLACES, MapProvider.GOOGLE), listOf(mode, coordinates, expectedProvider))
            return BackendMatrixResponse(emptyList(), expectedProvider, expectedCoordinateSystem, "v")
        }

        override suspend fun route(
            mode: TravelMode,
            locations: List<GeoPoint>,
            departureTime: String?,
            arrivalTime: String?,
            transitRoutingPreference: TransitRoutingPreference,
            transitTravelModes: Set<TransitTravelMode>,
            expectedProvider: MapProvider,
            expectedCoordinateSystem: CoordinateSystem,
            walkFallbackProvider: MapProvider?,
        ): BackendRouteResponse {
            asked += "$source route"
            failure?.let { throw it }
            assertEquals(
                listOf(
                    TravelMode.TRANSIT, PLACES, null, "then", TransitRoutingPreference.LESS_WALKING,
                    setOf(TransitTravelMode.BUS), MapProvider.TRANSITOUS, MapProvider.GOOGLE,
                ),
                listOf(
                    mode, locations, departureTime, arrivalTime, transitRoutingPreference,
                    transitTravelModes, expectedProvider, walkFallbackProvider,
                ),
            )
            return BackendRouteResponse(
                distanceMeters = 1.0,
                durationSeconds = 1.0,
                legs = emptyList(),
                provider = expectedProvider,
                coordinateSystem = expectedCoordinateSystem,
                regionDataVersion = "v",
            )
        }
    }

    private companion object {
        val PLACES = listOf(GeoPoint(35.0, 139.0), GeoPoint(35.1, 139.1))
    }
}
