package cn.anitabi.navigator.core.region

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TravelMode
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test

class NearshoreJapanTest {
    @Test
    fun `places off a coast match the vectors shared with the backend`() {
        val fixture = fixture()
        val classifier = classifier(fixture)
        fixture.getValue("points").jsonArray.map { it.jsonObject }.forEach { point ->
            val expected = point.getValue("expected").jsonPrimitive.contentOrNull?.let(TerritoryRegion::valueOf)
            val coordinate = GeoPoint(
                point.getValue("latitude").jsonPrimitive.double,
                point.getValue("longitude").jsonPrimitive.double,
            )
            assertEquals(point.getValue("name").jsonPrimitive.content, expected, classifier.classify(coordinate))
        }
    }

    @Test
    fun `a transit trip takes in a pier but not the open sea`() {
        val classify = classifier(fixture())::classify
        val town = GeoPoint(35.2, 138.2)
        val pier = GeoPoint(35.5, 139.002)

        val journey = resolveJourneyProvider(town, listOf(pier, town), TravelMode.TRANSIT, classify)
        assertEquals(MapProvider.TRANSITOUS, journey.provider)
        assertThrows(JourneyProviderResolutionException.MixedTransitRegions::class.java) {
            resolveJourneyProvider(town, listOf(pier, GeoPoint(33.0, 140.0)), TravelMode.TRANSIT, classify)
        }
    }

    @Test
    fun `real places off a coast are told apart when the production regions are supplied`() {
        val asset = productionAssetPath()
        assumeTrue("Production region asset is not present in this checkout", asset != null)
        val classifier = ApprovedTerritoryClassifier.load { Files.newInputStream(requireNotNull(asset)) }

        val numazuTrip = resolveJourneyProvider(
            start = GeoPoint(35.1030, 138.8600),
            destinations = listOf(GeoPoint(35.0813, 138.8545), GeoPoint(35.0342, 138.8905), GeoPoint(35.0397, 138.9472)),
            mode = TravelMode.TRANSIT,
            classify = classifier::classify,
        )
        assertEquals(MapProvider.TRANSITOUS, numazuTrip.provider)
        assertEquals("Umihotaru", TerritoryRegion.JAPAN, classifier.classify(GeoPoint(35.46528, 139.873054)))
        assertEquals("Sea of Japan", TerritoryRegion.OTHER, classifier.classify(GeoPoint(38.513788, 137.834473)))
        assertEquals("Busan", TerritoryRegion.OTHER, classifier.classify(GeoPoint(35.133662, 129.092518)))
        // Off the islands that only Chinese official maps may show, where the Japanese data has polygons as well.
        assertEquals(TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY, classifier.classify(GeoPoint(25.73, 123.55)))
        assertEquals(TerritoryRegion.OTHER, classifier.classify(GeoPoint(25.77, 123.44)))
        assertEquals(TerritoryRegion.OTHER, classifier.classify(GeoPoint(25.915, 123.682)))
        assertEquals("sea off Xiamen", TerritoryRegion.OTHER, classifier.classify(GeoPoint(24.492758, 118.070923)))
    }

    private fun classifier(fixture: JsonObject) =
        ApprovedTerritoryClassifier.fromJson(fixture.getValue("document").toString())

    private fun fixture(): JsonObject = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader?.getResource("region/nearshore_TEST_ONLY.json")).readText(),
    ).jsonObject

    private fun productionAssetPath(): Path? = listOf(
        Paths.get("src", "main", "assets", ApprovedTerritoryClassifier.ASSET_PATH),
        Paths.get("app", "src", "main", "assets", ApprovedTerritoryClassifier.ASSET_PATH),
    ).firstOrNull { path -> Files.isRegularFile(path) }
}
