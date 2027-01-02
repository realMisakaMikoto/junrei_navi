package cn.anitabi.navigator.ui.map

/** The subset of OpenMapTiles used by the software map. All slices share one bounded tile buffer. */
internal class TileBytes(private val data: ByteArray, private var pos: Int = 0, private val end: Int = data.size) {
    val more: Boolean get() = pos < end

    fun number(): Int {
        var result = 0
        for (shift in 0..63 step 7) {
            require(more)
            val part = data[pos++].toInt() and 255
            if (shift < 32) result = result or ((part and 127) shl shift)
            if (part < 128) return result
        }
        error("Invalid tile number")
    }

    fun slice(): TileBytes {
        val length = number()
        require(length in 0..(end - pos))
        return TileBytes(data, pos, pos + length).also { pos += length }
    }

    fun text(): String {
        val value = slice()
        return if (value.end - value.pos <= 1024) data.decodeToString(value.pos, value.end) else ""
    }

    fun skip(tag: Int) {
        when (tag and 7) {
            0 -> number()
            1 -> pos += 8
            2 -> slice()
            5 -> pos += 4
            else -> error("Unknown tile field")
        }
        require(pos <= end)
    }

    fun value(): String {
        val value = slice()
        while (value.more) {
            when (val field = value.number()) {
                10 -> return value.text()
                32, 40 -> return value.number().toString()
                else -> value.skip(field)
            }
        }
        return ""
    }

    /** Delta-coded MoveTo, LineTo and ClosePath commands. No native path or bitmap on the parsing thread. */
    fun path(move: (Int, Int) -> Unit, line: (Int, Int) -> Unit, close: () -> Unit) {
        var x = 0
        var y = 0
        var remaining = 200_000
        fun delta(): Int {
            val n = number()
            return (n ushr 1) xor -(n and 1)
        }
        while (more) {
            val command = number()
            val count = command ushr 3
            require(count in 1..remaining)
            remaining -= count
            when (command and 7) {
                1, 2 -> repeat(count) {
                    x += delta()
                    y += delta()
                    require(x in -1_000_000..1_000_000 && y in -1_000_000..1_000_000)
                    if (command and 7 == 1) move(x, y) else line(x, y)
                }
                7 -> { require(count == 1); close() }
                else -> error("Unknown geometry command")
            }
        }
    }
}

private val streetLayers = setOf("landcover", "landuse", "water", "waterway", "park", "building",
    "transportation", "transportation_name", "place", "poi")

/** Read only visible-map features, with a cap on both dictionary and geometry sizes. */
internal fun readStreetTile(
    data: ByteArray, paint: (layer: String, extent: Int, attributes: Map<String, String>, geometry: TileBytes) -> Unit,
) {
    require(data.size <= 16_000_000)
    val tile = TileBytes(data)
    var layers = 0
    while (tile.more) {
        val tag = tile.number()
        if (tag != 26) { tile.skip(tag); continue }
        require(++layers <= 128)
        val layer = tile.slice()
        val keys = ArrayList<String>()
        val values = ArrayList<String>()
        val features = ArrayList<TileBytes>()
        var extent = VectorTileWriter.EXTENT
        var name = ""
        while (layer.more) {
            when (val field = layer.number()) {
                10 -> name = layer.text()
                18 -> features.add(layer.slice())
                26 -> keys.add(layer.text())
                34 -> values.add(layer.value())
                40 -> extent = layer.number()
                else -> layer.skip(field)
            }
            require(features.size <= 50_000 && keys.size <= 4096 && values.size <= 100_000)
        }
        if (name !in streetLayers || extent !in 1..65536) continue
        val attrs = HashMap<String, String>()
        for (feature in features) {
            attrs.clear()
            var geometry: TileBytes? = null
            while (feature.more) {
                when (val field = feature.number()) {
                    18 -> {
                        val tags = feature.slice()
                        while (tags.more) {
                            val key = keys[tags.number()]
                            val value = values[tags.number()]
                            if (key == "class" || key == "iso_a2" || key == "rank" || key.startsWith("name")) attrs[key] = value
                        }
                    }
                    34 -> geometry = feature.slice()
                    else -> feature.skip(field)
                }
            }
            if (geometry != null) paint(name, extent, attrs, geometry)
        }
    }
}
