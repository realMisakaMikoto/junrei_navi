package cn.anitabi.navigator.ui.map

import java.io.ByteArrayOutputStream

/**
 * One Mapbox Vector Tile (version 2.1) with a single layer of points, each with one text
 * property. Points draw in the order they are added.
 */
internal class VectorTileWriter(private val layer: String, private val property: String) {
    private val features = ByteArrayOutputStream()
    private val values = LinkedHashMap<String, Int>()

    /** [x] and [y] run from 0 until [EXTENT], from the tile's north-west corner. */
    fun point(x: Int, y: Int, value: String) {
        val feature = ByteArrayOutputStream(FEATURE_BYTES)
        feature.packed(FEATURE_TAGS, 0, values.getOrPut(value) { values.size })
        feature.varint(FEATURE_TYPE, POINT)
        feature.packed(FEATURE_GEOMETRY, MOVE_TO_ONE_POINT, x shl 1, y shl 1)
        features.bytes(LAYER_FEATURES, feature.toByteArray())
    }

    /** The finished tile, or `null` without any points. */
    fun bytes(): ByteArray? {
        if (values.isEmpty()) return null
        val body = ByteArrayOutputStream(features.size() + LAYER_BYTES)
        body.varint(LAYER_VERSION, 2)
        body.bytes(LAYER_NAME, layer.toByteArray())
        features.writeTo(body)
        body.bytes(LAYER_KEYS, property.toByteArray())
        values.keys.forEach { text ->
            val value = ByteArrayOutputStream().apply { bytes(VALUE_STRING, text.toByteArray()) }
            body.bytes(LAYER_VALUES, value.toByteArray())
        }
        body.varint(LAYER_EXTENT, EXTENT)
        return ByteArrayOutputStream(body.size() + LAYER_BYTES).apply { bytes(TILE_LAYERS, body.toByteArray()) }.toByteArray()
    }

    private fun ByteArrayOutputStream.varint(value: Int) {
        var rest = value
        while (rest > 0x7f) {
            write((rest and 0x7f) or 0x80)
            rest = rest ushr 7
        }
        write(rest)
    }

    private fun ByteArrayOutputStream.varint(field: Int, value: Int) {
        varint(field shl 3)
        varint(value)
    }

    private fun ByteArrayOutputStream.bytes(field: Int, value: ByteArray) {
        varint((field shl 3) or LENGTH_DELIMITED)
        varint(value.size)
        write(value, 0, value.size)
    }

    private fun ByteArrayOutputStream.packed(field: Int, vararg values: Int) {
        bytes(field, ByteArrayOutputStream(FEATURE_BYTES).apply { values.forEach { varint(it) } }.toByteArray())
    }

    companion object {
        /** Units along a tile's side: an eighth of a logical pixel at the tile's own zoom. */
        const val EXTENT = 4096

        private const val LENGTH_DELIMITED = 2
        private const val TILE_LAYERS = 3
        private const val LAYER_NAME = 1
        private const val LAYER_FEATURES = 2
        private const val LAYER_KEYS = 3
        private const val LAYER_VALUES = 4
        private const val LAYER_EXTENT = 5
        private const val LAYER_VERSION = 15
        private const val FEATURE_TAGS = 2
        private const val FEATURE_TYPE = 3
        private const val FEATURE_GEOMETRY = 4
        private const val VALUE_STRING = 1
        private const val POINT = 1
        private const val MOVE_TO_ONE_POINT = 9
        private const val FEATURE_BYTES = 16
        private const val LAYER_BYTES = 64
    }
}
