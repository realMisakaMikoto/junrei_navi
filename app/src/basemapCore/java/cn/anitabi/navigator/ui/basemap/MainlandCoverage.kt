package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.region.ApprovedTerritoryClassifier
import java.io.InputStream
import java.security.MessageDigest

/**
 * Pinned provider-policy data. Reuse validation and unexpanded polygon rings only. In particular,
 * classify(), nearshore extensions and a trip's routing provider never decide a viewport.
 */
internal object MainlandCoverage {
    const val VERSION = "2025.09-cn-gs2024-0650-jp-gm2.1-r1"
    private const val SIZE = 3_815_499
    private const val DOCUMENT = "a625c9511afe2d38389347b9e497b231e31f262930e9c5c45cedb201b23c1806"
    private const val CANONICAL = "9a4cffd8f651a58a516d53683a121327525025bf613b561ef3fd9fb29774ddbd"

    /** Call once on a worker. Missing, truncated, substituted and stale documents all fail closed. */
    fun load(openAsset: (String) -> InputStream): ViewportCoverage = try {
        val bytes = ByteArray(SIZE)
        openAsset(ApprovedTerritoryClassifier.ASSET_PATH).use { stream ->
            var offset = 0
            while (offset < SIZE) {
                val count = stream.read(bytes, offset, SIZE - offset)
                require(count > 0)
                offset += count
            }
            require(stream.read() == -1)
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(hash == DOCUMENT)
        val source = ApprovedTerritoryClassifier.load { bytes.inputStream() }
        require(source.metadata.version == VERSION && source.metadata.checksumSha256 == CANONICAL)
        val areas = mutableListOf<Area>()
        source.visitPolygons { region, shell, holes ->
            val kind = when (region) {
                TerritoryRegion.MAINLAND_CHINA -> AreaKind.MAINLAND
                TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY -> AreaKind.SPECIAL
                else -> AreaKind.EXCLUDED
            }
            areas += Area(kind, shell, holes)
        }
        ViewportCoverage.index(areas, includeEstuaries = true)
    } catch (_: Exception) {
        ViewportCoverage.unavailable
    }

    /** Bound app-controlled work in display pixels. A density-scaled 480 dp on EACH side
     * used to exclude inland cities by checking several screens beyond what the user saw.
     * The floor allows for overdraw on low-density displays. The dp minimum covers the
     * 96 dp correction limit, 64 dp control points and 48 dp dot query. Keep the ground
     * allowance at every scale. SDK prefetch is opaque, so the account limit is still required. */
    fun margins(camera: BusinessCamera): Margins {
        val metresPerPx = camera.snapshot().metresPerPixel
        val density = camera.layout.density
        return Margins(
            enterPx = maxOf(512f, 192f * density) + (600.0 / metresPerPx).toFloat(),
            keepPx = maxOf(384f, 128f * density) + (400.0 / metresPerPx).toFloat(),
        )
    }
}
