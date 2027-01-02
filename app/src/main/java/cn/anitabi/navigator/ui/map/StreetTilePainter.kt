package cn.anitabi.navigator.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.createBitmap

/** Beyond the last source level, draw just the visible pieces of the same vector tile at full resolution. */
internal data class StreetTileKey(val zoom: Int, val x: Int, val y: Int) {
    val sourceZoom = minOf(zoom, 14)
    val parts = 1 shl (zoom - sourceZoom)
    val column = x.mod(parts)
    val row = y.mod(parts)
    val source = "$sourceZoom/${x.mod(1 shl zoom) / parts}/${y / parts}.pbf"
    fun parent() = if (zoom == 0) null else StreetTileKey(zoom - 1, x shr 1, y shr 1)
}
internal data class StreetName(val x: Float, val y: Float, val name: String, val priority: Int)
internal class StreetTile(val image: Bitmap, val labels: List<StreetName>)

private const val SIDE = 640

internal fun streetPaper(dark: Boolean): Int = if (dark) 0xff20242a.toInt() else 0xfff2efe9.toInt()

private val green = setOf("park", "wood", "grass", "farmland", "scrub", "cemetery", "recreation_ground", "village_green")
private val mainRoads = setOf("motorway", "trunk", "primary", "secondary", "tertiary")
private val rails = setOf("rail", "transit")
private val stations = setOf("railway", "bus", "bus_station", "ferry_terminal")

private class StreetPiece(key: StreetTileKey, dark: Boolean) {
    val x = key.column * SIDE
    val y = key.row * SIDE
    val image = createBitmap(SIDE, SIDE, Bitmap.Config.RGB_565)
    val canvas = Canvas(image).apply {
        drawColor(streetPaper(dark))
        translate(-x.toFloat(), -y.toFloat())
    }
    val labels = ArrayList<StreetName>()
}

/** Decode a source only once per frame, even when several magnified pieces are visible. */
internal fun paintStreetTiles(data: ByteArray, keys: List<StreetTileKey>, dark: Boolean): Map<StreetTileKey, StreetTile> {
    val zoom = keys.first().sourceZoom
    val parts = keys.first().parts
    val pieces = keys.associateWith { StreetPiece(it, dark) }
    fun color(day: Int, night: Int) = (if (dark) night else day) or (0xff shl 24)
    val water = color(0xb9d9ea, 0x173549)
    val park = color(0xd6e7cf, 0x243c34)
    val road = color(0xffffff, 0x485059)
    val rail = color(0xaba7a6, 0x797e88)
    val building = color(0xe4e1dc, 0x30363e)
    val major = color(0xfff8e4, 0x655f57)
    val border = color(0xe2d4bf, 0x61594c)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = Path()
    val box = RectF()
    fun draw(color: Int, width: Float = 0f) {
        paint.color = color
        paint.style = if (width == 0f) Paint.Style.FILL else Paint.Style.STROKE
        paint.strokeWidth = width * parts
        val margin = paint.strokeWidth / 2f + 1f
        for (piece in pieces.values) {
            if (box.left > piece.x + SIDE + margin || box.right < piece.x - margin ||
                box.top > piece.y + SIDE + margin || box.bottom < piece.y - margin) continue
            piece.canvas.drawPath(path, paint)
        }
    }
    readStreetTile(data) { layer, extent, attrs, geometry ->
        val kind = attrs["class"]
        val priority = when (layer) {
            "place" -> when {
                kind == "country" -> 6
                kind in listOf("state", "province") && zoom >= 3 -> 3
                kind == "city" && zoom >= 4 -> 5
                zoom >= 9 -> 2
                else -> return@readStreetTile
            }
            "poi" -> when {
                kind in stations && zoom >= 12 -> 4
                zoom >= 14 -> 0
                else -> return@readStreetTile
            }
            "transportation_name" -> if (zoom >= 12) 1 else return@readStreetTile
            "landcover", "landuse" -> if (kind in green && zoom >= 5) -1 else return@readStreetTile
            "building" -> if (zoom >= 14) -1 else return@readStreetTile
            "transportation" -> if (zoom >= 11 || kind in mainRoads || kind in rails) -1 else return@readStreetTile
            else -> -1
        }
        val label = if (priority >= 0) StreetLabels.text(attrs::get)?.takeIf { it.length in 1..48 }
            ?: return@readStreetTile else null
        val unit = SIDE.toFloat() * parts / extent
        path.rewind()
        path.fillType = Path.FillType.EVEN_ODD
        var anchorX = 0f
        var anchorY = 0f
        geometry.path({ x, y ->
            anchorX = x * unit
            anchorY = y * unit
            path.moveTo(anchorX, anchorY)
        }, { x, y -> path.lineTo(x * unit, y * unit) }, path::close)
        @Suppress("DEPRECATION")
        path.computeBounds(box, true)
        if (label != null) {
            val x = if (path.isEmpty) anchorX else box.centerX()
            val y = if (path.isEmpty) anchorY else box.centerY()
            for (piece in pieces.values) {
                val left = (x - piece.x) / SIDE
                val top = (y - piece.y) / SIDE
                if (left >= 0 && top >= 0 && left < 1 && top < 1) piece.labels.add(StreetName(left, top, label, priority))
            }
        } else when (layer) {
            "landcover", "landuse", "park" -> draw(park)
            "water" -> draw(water)
            "waterway" -> draw(water, if (zoom >= 13) 2.5f else 1f)
            "building" -> draw(building)
            "transportation" -> when (kind) {
                in rails -> draw(rail, if (zoom >= 12) 2.4f else 1f)
                in mainRoads -> {
                    val width = when { zoom >= 14 -> 6f; zoom >= 11 -> 3f; else -> 1.3f }
                    draw(border, width + 1.6f)
                    draw(major, width)
                }
                else -> draw(road, if (zoom >= 14 && kind != "path") 3f else 1f)
            }
        }
    }
    return pieces.mapValues { (_, piece) ->
        StreetTile(piece.image, piece.labels.sortedWith(compareByDescending<StreetName> { it.priority }
            .thenBy { kotlin.math.abs(it.x - .5f) + kotlin.math.abs(it.y - .5f) }).take(240))
    }
}
