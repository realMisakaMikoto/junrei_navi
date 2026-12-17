package cn.anitabi.navigator.ui.discovery.map

/** A dot as the map reads it from a tile. */
internal data class TileDot(val x: Int, val y: Int, val color: String)

/** Reads a dot tile by the Mapbox Vector Tile 2.1 field numbers, independently of the writer. */
internal fun readDotTile(bytes: ByteArray): List<TileDot> {
    val layer = message(bytes).single { it.field == 3 }.bytes.let(::message)
    check(layer.single { it.field == 15 }.number == 2L) { "version" }
    check(layer.single { it.field == 5 }.number == 4096L) { "extent" }
    check(layer.single { it.field == 1 }.bytes.decodeToString() == DOT_TILE_LAYER) { "layer name" }
    check(layer.single { it.field == 3 }.bytes.decodeToString() == DOT_COLOR_PROPERTY) { "only property" }
    val values = layer.filter { it.field == 4 }.map { value -> message(value.bytes).single { it.field == 1 }.bytes.decodeToString() }
    return layer.filter { it.field == 2 }.map { entry ->
        val feature = message(entry.bytes)
        check(feature.single { it.field == 3 }.number == 1L) { "a point" }
        val (key, value) = packed(feature.single { it.field == 2 }.bytes)
        check(key == 0L) { "the only property" }
        val (command, x, y) = packed(feature.single { it.field == 4 }.bytes)
        check(command == 9L) { "one MoveTo" }
        TileDot(zigzag(x), zigzag(y), values[value.toInt()])
    }
}

private class Field(val field: Int, val number: Long, val bytes: ByteArray)

private class Cursor(val bytes: ByteArray) {
    var at = 0
    val more get() = at < bytes.size
    fun varint(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            val byte = bytes[at++].toInt()
            value = value or ((byte and 0x7f).toLong() shl shift)
            if (byte and 0x80 == 0) return value
            shift += 7
        }
    }
    fun take(size: Int): ByteArray = bytes.copyOfRange(at, at + size).also { at += size }
}

private fun message(bytes: ByteArray): List<Field> {
    val cursor = Cursor(bytes)
    return buildList {
        while (cursor.more) {
            val tag = cursor.varint().toInt()
            when (tag and 7) {
                0 -> add(Field(tag shr 3, cursor.varint(), ByteArray(0)))
                2 -> add(Field(tag shr 3, 0, cursor.take(cursor.varint().toInt())))
                else -> error("wire type ${tag and 7}")
            }
        }
    }
}

private fun packed(bytes: ByteArray): List<Long> {
    val cursor = Cursor(bytes)
    return buildList { while (cursor.more) add(cursor.varint()) }
}

private fun zigzag(value: Long): Int = ((value ushr 1) xor -(value and 1)).toInt()
