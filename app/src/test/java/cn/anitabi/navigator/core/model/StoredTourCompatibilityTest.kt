package cn.anitabi.navigator.core.model

import cn.anitabi.navigator.data.network.ApiHttpClient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoredTourCompatibilityTest {
    @Test
    fun `route provider names stay stable for saved trips`() {
        assertEquals("\"GOOGLE\"", Json.encodeToString(MapProvider.GOOGLE))
        assertEquals("\"AMAP\"", Json.encodeToString(MapProvider.AMAP))
        assertEquals("\"TRANSITOUS\"", Json.encodeToString(MapProvider.TRANSITOUS))
    }

    @Test
    fun `v0_3 trips that handed off to other apps still load in the app`() {
        val encoded = Json.encodeToString(storedTour().copy(mapProvider = MapProvider.AMAP))
            .dropLast(1) + ""","executionStrategy":"EXTERNAL_AMAP_MAINLAND","externalRouteFallback":true}"""

        val restored = ApiHttpClient.defaultJson.decodeFromString<StoredTourV2>(encoded)

        assertEquals(MapProvider.AMAP, restored.mapProvider)
        assertEquals(CoordinateSystem.WGS84, restored.toUnresolvedPlan().coordinateSystem)
    }

    @Test
    fun `a v0_3 plan saved in GCJ02 is read back as WGS84`() {
        val encoded = ApiHttpClient.defaultJson.encodeToString(storedTour().toUnresolvedPlan())
            .replace("\"coordinateSystem\":\"WGS84\"", "\"coordinateSystem\":\"GCJ02\"")
            .let { if (it.contains("GCJ02")) it else it.dropLast(1) + ""","coordinateSystem":"GCJ02"}""" }

        val restored = ApiHttpClient.defaultJson.decodeFromString<TourPlan>(encoded)

        assertEquals(CoordinateSystem.WGS84, restored.coordinateSystem)
    }

    @Test
    fun `pre-v0_2_5 stored tour can omit provider metadata`() {
        val encoded = Json.encodeToString(storedTour()).replace(Regex(",?\"(?:mapProvider|regionDataVersion)\":null"), "")

        val restored = Json { ignoreUnknownKeys = true }.decodeFromString<StoredTourV2>(encoded)

        assertNull(restored.mapProvider)
        assertNull(restored.regionDataVersion)
    }

    private fun storedTour() = StoredTourV2(
        id = "TEST_ONLY",
        displayAnime = Anime(1, "TEST_ONLY"),
        selectedAnimes = listOf(Anime(1, "TEST_ONLY")),
        selectedPoints = listOf(
            PilgrimagePoint("a", "A", GeoPoint(1.0, 1.0)),
            PilgrimagePoint("b", "B", GeoPoint(2.0, 2.0)),
        ),
        manualOrderPointIds = listOf("a", "b"),
        start = GeoPoint(1.0, 1.0),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
    )
}
