package cn.anitabi.navigator.core.region

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Compares the indexed classifier with a frozen copy of the linear-scan classifier it replaced (v0.2.6), on synthetic
 * TEST_ONLY geometry only. Points cover interiors, exteriors, exact vertices, edge interpolations, offsets around the
 * 1e-10 boundary tolerance, rays through vertex latitudes, holes, many small islands and overlapping features.
 * The rule for places off the Japanese coast comes after the polygons and is tested in [NearshoreJapanTest].
 */
class TerritoryClassifierEquivalenceTest {
    @Test
    fun `indexed classification equals the linear scan on mixed synthetic territories`() {
        assertEquivalent(mixedDocument(Random(20261210)), Random(1), REQUIRED_OUTCOMES)
    }

    @Test
    fun `indexed classification equals the linear scan on rectilinear and shared-edge territories`() {
        assertEquivalent(rectilinearDocument(), Random(2), REQUIRED_OUTCOMES - SAME_REGION_OVERLAP)
    }

    private fun assertEquivalent(document: String, random: Random, requiredOutcomes: List<String>) {
        val indexed = ApprovedTerritoryClassifier.fromJson(document)
        val reference = LinearScanReference(document)
        val points = probePoints(reference, random)
        val outcomes = mutableMapOf<String, Int>()
        val mismatches = points.mapNotNull { point ->
            val expected = reference.classify(point)
            outcomes.merge(expected.label, 1, Int::plus)
            val actual = indexed.classifyByPolygons(point)
            if (actual == expected.region) null else "$point expected=${expected.label} actual=$actual"
        }

        assertEquals("first mismatches of ${mismatches.size}", emptyList<String>(), mismatches.take(10))
        requiredOutcomes.forEach { label ->
            assertTrue("$label was not exercised: $outcomes", (outcomes[label] ?: 0) > 0)
        }
    }

    // ---- Probe points ----

    private fun probePoints(reference: LinearScanReference, random: Random): List<GeoPoint> {
        val points = ArrayList<GeoPoint>()
        reference.rings.forEach { ring -> ringProbes(ring, random, points) }
        repeat(GLOBAL_PROBES) { points.add(GeoPoint(random.nextDouble(-90.0, 90.0), random.nextDouble(-180.0, 180.0))) }
        listOf(-90.0, 0.0, 90.0).forEach { latitude ->
            listOf(-180.0, 0.0, 180.0).forEach { longitude -> points.add(GeoPoint(latitude, longitude)) }
        }
        return points
    }

    private fun ringProbes(ring: List<Coordinate>, random: Random, into: MutableList<GeoPoint>) {
        val minimumLongitude = ring.minOf { it.longitude }
        val maximumLongitude = ring.maxOf { it.longitude }
        val minimumLatitude = ring.minOf { it.latitude }
        val maximumLatitude = ring.maxOf { it.latitude }
        val padLongitude = (maximumLongitude - minimumLongitude) * 0.1
        val padLatitude = (maximumLatitude - minimumLatitude) * 0.1
        val vertexStride = (ring.size / MAX_VERTEX_PROBES_PER_RING).coerceAtLeast(1)
        for (index in 1 until ring.size) {
            val from = ring[index - 1]
            val to = ring[index]
            into.addValid(to.latitude, to.longitude)
            val t = random.nextDouble()
            into.addValid(from.latitude + (to.latitude - from.latitude) * t, from.longitude + (to.longitude - from.longitude) * t)
            into.addValid((from.latitude + to.latitude) / 2, (from.longitude + to.longitude) / 2)
            if (index % vertexStride == 0) {
                OFFSETS.forEach { offset ->
                    DIRECTIONS.forEach { (latitudeSign, longitudeSign) ->
                        into.addValid(to.latitude + latitudeSign * offset, to.longitude + longitudeSign * offset)
                    }
                }
                // A ray through a vertex latitude is the parity test's degenerate case.
                into.addValid(to.latitude, random.nextDouble(minimumLongitude - padLongitude, maximumLongitude + padLongitude))
            }
        }
        repeat(INTERIOR_PROBES_PER_RING) {
            into.addValid(
                random.nextDouble(minimumLatitude - padLatitude, maximumLatitude + padLatitude),
                random.nextDouble(minimumLongitude - padLongitude, maximumLongitude + padLongitude),
            )
        }
        BOUNDS_OFFSETS.forEach { offset ->
            into.addValid(minimumLatitude + offset, random.nextDouble(minimumLongitude, maximumLongitude))
            into.addValid(maximumLatitude + offset, random.nextDouble(minimumLongitude, maximumLongitude))
            into.addValid(random.nextDouble(minimumLatitude, maximumLatitude), minimumLongitude + offset)
            into.addValid(random.nextDouble(minimumLatitude, maximumLatitude), maximumLongitude + offset)
        }
    }

    private fun MutableList<GeoPoint>.addValid(latitude: Double, longitude: Double) {
        if (latitude in -90.0..90.0 && longitude in -180.0..180.0) add(GeoPoint(latitude, longitude))
    }

    // ---- Synthetic TEST_ONLY documents ----

    /** Star polygons with holes, an island archipelago, a long thin sliver and overlapping features. */
    private fun mixedDocument(random: Random): String = document(
        listOf(
            TerritoryRegion.MAINLAND_CHINA to multiPolygon(
                listOf(starRing(random, 110.0, 30.0, 2_400, 3.0, 8.0), starRing(random, 110.0, 30.0, 300, 0.4, 1.5)),
                listOf(starRing(random, 96.3, 41.7, 700, 1.0, 2.2)),
            ),
            // Shares the meridian 120.0 with no gap to Macao below, so that edge belongs to both.
            TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY to polygon(
                listOf(listOf(118.1, 20.0), listOf(120.0, 20.0), listOf(120.0, 22.3), listOf(118.1, 22.3), listOf(118.1, 20.0)),
            ),
            TerritoryRegion.MACAO_SAR to polygon(
                listOf(listOf(120.0, 20.7), listOf(121.3, 20.7), listOf(121.3, 21.9), listOf(120.0, 21.9), listOf(120.0, 20.7)),
            ),
            // Hong Kong and Taiwan overlap, which must stay unresolved.
            TerritoryRegion.HONG_KONG_SAR to polygon(starRing(random, 114.2, 22.3, 500, 0.6, 1.4)),
            TerritoryRegion.CHINA_TAIWAN to polygon(starRing(random, 115.1, 22.9, 500, 0.6, 1.4)),
            TerritoryRegion.JAPAN to multiPolygon(
                *(islands(random, 240) + listOf(
                    listOf(starRing(random, 138.0, 36.0, 1_800, 1.2, 3.6)),
                    // A long thin sliver spans many latitude slabs.
                    listOf(listOf(listOf(150.0, 5.0), listOf(150.3, 55.0), listOf(150.1, 5.0), listOf(150.0, 5.0))),
                )).toTypedArray(),
            ),
            // A second Japan feature overlapping the first still classifies as Japan.
            TerritoryRegion.JAPAN to polygon(starRing(random, 139.0, 36.5, 400, 0.5, 1.6)),
        ),
    )

    /** Axis-aligned combs share many vertex latitudes; grid steps of 0.1 are not exact binary fractions. */
    private fun rectilinearDocument(): String = document(
        listOf(
            TerritoryRegion.MAINLAND_CHINA to polygon(combRing(100.0, 20.0, 40, 0.1, 0.7)),
            TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY to polygon(combRing(100.0, 21.0, 25, 0.3, 0.4)),
            TerritoryRegion.HONG_KONG_SAR to polygon(
                combRing(110.0, 20.0, 30, 0.1, 0.9),
                listOf(listOf(110.5, 20.1), listOf(110.5, 20.3), listOf(110.7, 20.3), listOf(110.7, 20.1), listOf(110.5, 20.1)),
            ),
            TerritoryRegion.MACAO_SAR to polygon(combRing(103.9, 21.0, 12, 0.1, 0.5)),
            TerritoryRegion.CHINA_TAIWAN to polygon(combRing(120.0, -10.0, 50, 0.2, 1.1)),
            TerritoryRegion.JAPAN to multiPolygon(
                listOf(combRing(130.0, 30.0, 60, 0.1, 0.3)),
                listOf(combRing(130.0, 30.3, 60, 0.1, 0.3)),
                listOf(microSawtooth()),
            ),
            // Its own feature, so the polygon index spans only the slivers' ~1e-9 degrees of latitude.
            TerritoryRegion.JAPAN to multiPolygon(*slivers().toTypedArray()),
        ),
    )

    /**
     * Spans about 2e-9 degrees of latitude with ~800 segments, so its latitude slabs are narrower than the 1e-10
     * boundary tolerance and a missing tolerance margin in the segment index would change results.
     */
    private fun microSawtooth(): List<List<Double>> {
        val teeth = 400
        val width = 1.0 / teeth
        val top = ArrayList<List<Double>>()
        for (tooth in 0 until teeth) {
            top += listOf(30.0 + tooth * width, 1.0 + 2e-9)
            top += listOf(30.0 + tooth * width + width / 2, 1.0 + 1e-9)
        }
        top += listOf(31.0, 1.0 + 2e-9)
        return listOf(listOf(30.0, 1.0), listOf(31.0, 1.0)) + top.reversed() + listOf(listOf(30.0, 1.0))
    }

    /**
     * 192 stacked 1e-11-high strips plus 8 more spaced 5e-11 apart. The stack keeps the slab count high while the
     * latitude range stays ~4e-10, so slabs are narrower than the 4e-11 gaps, and points in a gap are within the
     * tolerance of the strips on both sides. A missing margin in the polygon index would then lose them.
     */
    private fun slivers(): List<List<List<List<Double>>>> = List(200) { index ->
        val bottom = 1.0 + (index - 191).coerceAtLeast(0) * 5e-11
        val top = bottom + 1e-11
        listOf(
            listOf(listOf(10.0, bottom), listOf(20.0, bottom), listOf(20.0, top), listOf(10.0, top), listOf(10.0, bottom)),
        )
    }

    private fun document(features: List<Pair<TerritoryRegion, JsonObject>>): String {
        val root = Json.parseToJsonElement(fixture()).jsonObject.toMutableMap()
        root.remove("checksumSha256")
        root["features"] = JsonArray(
            features.map { (region, geometry) ->
                JsonObject(mapOf("region" to JsonPrimitive(region.name), "geometry" to geometry))
            },
        )
        root["checksumSha256"] = JsonPrimitive(ApprovedTerritoryClassifier.computeRegionDataChecksum(JsonObject(root)))
        return JsonObject(root).toString()
    }

    private fun polygon(vararg rings: List<List<Double>>): JsonObject = geometry("Polygon", rings.toList().toJson())

    private fun multiPolygon(vararg polygons: List<List<List<Double>>>): JsonObject =
        geometry("MultiPolygon", JsonArray(polygons.map { it.toJson() }))

    private fun geometry(type: String, coordinates: JsonElement) =
        JsonObject(mapOf("type" to JsonPrimitive(type), "coordinates" to coordinates))

    private fun List<List<List<Double>>>.toJson() = JsonArray(
        map { ring -> JsonArray(ring.map { position -> JsonArray(position.map(::JsonPrimitive)) }) },
    )

    /** Strictly increasing angles around a centre give a simple, generally non-convex ring. */
    private fun starRing(
        random: Random,
        centreLongitude: Double,
        centreLatitude: Double,
        vertices: Int,
        minimumRadius: Double,
        maximumRadius: Double,
    ): List<List<Double>> {
        val ring = List(vertices) { index ->
            val angle = 2 * PI * index / vertices
            val radius = random.nextDouble(minimumRadius, maximumRadius)
            listOf(centreLongitude + radius * cos(angle), centreLatitude + radius * sin(angle))
        }
        return ring + listOf(ring.first())
    }

    private fun islands(random: Random, count: Int): List<List<List<List<Double>>>> = List(count) {
        val longitude = random.nextDouble(128.0, 146.0)
        val latitude = random.nextDouble(30.0, 45.0)
        val size = random.nextDouble(0.01, 0.2)
        val ring = if (random.nextBoolean()) {
            listOf(
                listOf(longitude, latitude), listOf(longitude + size, latitude),
                listOf(longitude + size / 2, latitude + size), listOf(longitude, latitude),
            )
        } else {
            listOf(
                listOf(longitude, latitude), listOf(longitude + size, latitude), listOf(longitude + size, latitude + size),
                listOf(longitude, latitude + size), listOf(longitude, latitude),
            )
        }
        listOf(ring)
    }

    /** A comb of [teeth] teeth: horizontal and vertical edges only, many vertices on one latitude. */
    private fun combRing(
        startLongitude: Double,
        baseLatitude: Double,
        teeth: Int,
        step: Double,
        toothHeight: Double,
    ): List<List<Double>> {
        val top = ArrayList<List<Double>>()
        for (tooth in 0 until teeth) {
            val left = startLongitude + step * 2 * tooth
            val right = left + step
            val notch = left + step * 2
            top += listOf(left, baseLatitude + toothHeight)
            top += listOf(right, baseLatitude + toothHeight)
            if (tooth < teeth - 1) {
                top += listOf(right, baseLatitude + toothHeight / 3)
                top += listOf(notch, baseLatitude + toothHeight / 3)
            }
        }
        val end = startLongitude + step * (2 * teeth - 1)
        return listOf(listOf(startLongitude, baseLatitude), listOf(end, baseLatitude)) + top.reversed() +
            listOf(listOf(startLongitude, baseLatitude))
    }

    private fun fixture(): String = requireNotNull(javaClass.classLoader?.getResource(FIXTURE)).readText()

    private companion object {
        const val FIXTURE = "region/territory_regions_v1_TEST_ONLY.json"
        const val GLOBAL_PROBES = 4_000
        const val INTERIOR_PROBES_PER_RING = 60
        const val MAX_VERTEX_PROBES_PER_RING = 400
        val OFFSETS = listOf(1e-12, 5e-11, 9.99e-11, 1e-10, 1.01e-10, 2e-10, 1e-9, 1e-6)
        val BOUNDS_OFFSETS = listOf(-2e-10, -1e-10, -5e-11, 0.0, 5e-11, 1e-10, 2e-10)
        val DIRECTIONS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)
        val REQUIRED_OUTCOMES = TerritoryRegion.entries.map { it.name } + listOf(BOUNDARY, OVERLAP, SAME_REGION_OVERLAP)
        const val BOUNDARY = "BOUNDARY"
        const val OVERLAP = "OVERLAP"
        const val SAME_REGION_OVERLAP = "SAME_REGION_OVERLAP"
    }

    // ---- Frozen v0.2.6 linear scan (reference oracle; keep byte-for-byte arithmetic) ----

    private class Outcome(val region: TerritoryRegion?, val label: String)

    private data class Coordinate(val longitude: Double, val latitude: Double)

    private class ReferenceRing(val positions: List<Coordinate>) {
        private val minimumLongitude = positions.minOf(Coordinate::longitude)
        private val minimumLatitude = positions.minOf(Coordinate::latitude)
        private val maximumLongitude = positions.maxOf(Coordinate::longitude)
        private val maximumLatitude = positions.maxOf(Coordinate::latitude)

        fun boundsContain(point: Coordinate): Boolean =
            point.longitude >= minimumLongitude - EPSILON &&
                point.longitude <= maximumLongitude + EPSILON &&
                point.latitude >= minimumLatitude - EPSILON &&
                point.latitude <= maximumLatitude + EPSILON
    }

    private class LinearScanReference(document: String) {
        private val features: List<Pair<TerritoryRegion, List<List<ReferenceRing>>>> =
            Json.parseToJsonElement(document).jsonObject.getValue("features").jsonArray.map { featureValue ->
                val feature = featureValue.jsonObject
                val region = TerritoryRegion.valueOf(requireNotNull(feature.getValue("region").jsonPrimitive.contentOrNull))
                val geometry = feature.getValue("geometry").jsonObject
                val coordinates = geometry.getValue("coordinates")
                val polygons = if (geometry.getValue("type").jsonPrimitive.contentOrNull == "Polygon") {
                    listOf(coordinates)
                } else {
                    coordinates.jsonArray
                }
                region to polygons.map { polygon ->
                    polygon.jsonArray.map { ring ->
                        ReferenceRing(
                            ring.jsonArray.map { position ->
                                val pair = position.jsonArray
                                Coordinate(pair[0].jsonPrimitive.double, pair[1].jsonPrimitive.double)
                            },
                        )
                    }
                }
            }

        val rings: List<List<Coordinate>> = features.flatMap { (_, polygons) -> polygons.flatten().map { it.positions } }

        fun classify(point: GeoPoint): Outcome {
            val coordinate = Coordinate(point.longitude, point.latitude)
            val matches = mutableListOf<TerritoryRegion>()
            features.forEach { (region, polygons) ->
                when (featureRelation(polygons, coordinate)) {
                    Relation.BOUNDARY -> return Outcome(null, BOUNDARY)
                    Relation.INSIDE -> matches += region
                    Relation.OUTSIDE -> Unit
                }
            }
            val distinct = matches.toSet()
            return when {
                distinct.isEmpty() -> Outcome(TerritoryRegion.OTHER, TerritoryRegion.OTHER.name)
                distinct.size > 1 -> Outcome(null, OVERLAP)
                matches.size > 1 -> Outcome(distinct.single(), SAME_REGION_OVERLAP)
                else -> Outcome(distinct.single(), distinct.single().name)
            }
        }

        private fun featureRelation(polygons: List<List<ReferenceRing>>, point: Coordinate): Relation {
            var inside = false
            polygons.forEach { polygon ->
                when (polygonRelation(polygon, point)) {
                    Relation.BOUNDARY -> return Relation.BOUNDARY
                    Relation.INSIDE -> inside = true
                    Relation.OUTSIDE -> Unit
                }
            }
            return if (inside) Relation.INSIDE else Relation.OUTSIDE
        }

        private fun polygonRelation(rings: List<ReferenceRing>, point: Coordinate): Relation {
            if (!rings.first().boundsContain(point)) return Relation.OUTSIDE
            when (val relation = ringRelation(rings.first(), point)) {
                Relation.OUTSIDE, Relation.BOUNDARY -> return relation
                Relation.INSIDE -> Unit
            }
            rings.drop(1).forEach { hole ->
                when (ringRelation(hole, point)) {
                    Relation.BOUNDARY -> return Relation.BOUNDARY
                    Relation.INSIDE -> return Relation.OUTSIDE
                    Relation.OUTSIDE -> Unit
                }
            }
            return Relation.INSIDE
        }

        private fun ringRelation(ring: ReferenceRing, point: Coordinate): Relation {
            if (!ring.boundsContain(point)) return Relation.OUTSIDE
            val positions = ring.positions
            var inside = false
            for (index in 1 until positions.size) {
                val from = positions[index - 1]
                val to = positions[index]
                if (onSegment(point, from, to)) return Relation.BOUNDARY
                val crosses = (from.latitude > point.latitude) != (to.latitude > point.latitude)
                if (crosses) {
                    val longitude = (to.longitude - from.longitude) *
                        (point.latitude - from.latitude) / (to.latitude - from.latitude) + from.longitude
                    if (point.longitude < longitude) inside = !inside
                }
            }
            return if (inside) Relation.INSIDE else Relation.OUTSIDE
        }

        private fun onSegment(point: Coordinate, from: Coordinate, to: Coordinate): Boolean {
            val deltaLongitude = to.longitude - from.longitude
            val deltaLatitude = to.latitude - from.latitude
            val cross = (point.longitude - from.longitude) * deltaLatitude -
                (point.latitude - from.latitude) * deltaLongitude
            val tolerance = EPSILON * (abs(deltaLongitude) + abs(deltaLatitude) + 1)
            return abs(cross) <= tolerance &&
                point.longitude >= minOf(from.longitude, to.longitude) - EPSILON &&
                point.longitude <= maxOf(from.longitude, to.longitude) + EPSILON &&
                point.latitude >= minOf(from.latitude, to.latitude) - EPSILON &&
                point.latitude <= maxOf(from.latitude, to.latitude) + EPSILON
        }

        private enum class Relation { OUTSIDE, BOUNDARY, INSIDE }
    }
}

private const val EPSILON = 1e-10
