package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.TestAnitabiApplication
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Authored bitmap fixtures; these checks do not infer either SDK's transparent-pixel hit behaviour. */
class DiscoveryAvatarArtworkInstrumentedTest {
    private val title = "Hg8 \u4e2d\u6587\u4f5c\u54c1"
    private val color = Color.MAGENTA

    @Test fun theCoverDiscIsCentredOnTheAnchorAtEveryDensityAndFontScale() {
        val cover = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        for (scale in listOf(1f, 1.5f, 2.75f)) for (fontScale in listOf(1f, 2f)) for (dark in listOf(false, true)) {
            val density = Density(scale, fontScale)
            val withCover = discoveryAvatarArtwork(title, color, cover, density, dark)
            val withoutCover = discoveryAvatarArtwork(title, color, null, density, dark)
            saveDiagnostic(withCover.bitmap, "avatar-cover-$scale-$fontScale-$dark")
            assertAnchorAndCanvas(withCover)
            assertAnchorAndCanvas(withoutCover)
            assertEquals("The cover fills the disc centre", Color.CYAN, pixelAtAnchor(withCover))
            val disc = withoutCover.bitmap.getPixel(anchorX(withoutCover) - (12f * scale).roundToInt(), anchorY(withoutCover))
            assertEquals("Without a cover the work's colour fills the disc", color, disc)
            val layout = discoveryAvatarLayout(title, density, dark)
            assertEquals(-withCover.anchorY * withCover.bitmap.height, layout.bounds.top, .5f)
            assertEquals(withCover.bitmap.height.toFloat(), layout.bounds.bottom - layout.bounds.top, .001f)
        }
    }

    @Test fun largerTextWidensTheNameButNeverMovesTheDisc() {
        val normal = discoveryAvatarArtwork(title, color, null, Density(2f, 1f), dark = false)
        val large = discoveryAvatarArtwork(title, color, null, Density(2f, 2f), dark = false)
        assertTrue("The name grows with the font scale", large.bitmap.width > normal.bitmap.width)
        assertTrue(large.bitmap.height > normal.bitmap.height)
        assertEquals("The disc centre is the same distance from the top", anchorY(normal), anchorY(large))
        val ink = Color.rgb(36, 36, 38)
        val glyphs = pixelBounds(large.bitmap) { _, y, pixel -> pixel == ink && y > anchorY(large) }
        assertTrue("The name sits below the disc", glyphs.top > anchorY(large) + 20f * 2f)
    }

    @Test fun highlightsAreCentredAndPickedPlacesAreLarger() {
        for (dark in listOf(false, true)) {
            val open = discoveryHighlightArtwork(color, selected = false, density = 2f, dark = dark)
            val picked = discoveryHighlightArtwork(color, selected = true, density = 2f, dark = dark)
            assertEquals(.5f, open.anchorX, 0f)
            assertEquals(.5f, open.anchorY, 0f)
            assertTrue(picked.bitmap.width > open.bitmap.width)
            assertEquals(color, pixelAtAnchor(open))
            val ring = picked.bitmap.getPixel(picked.bitmap.width / 2 - (12.5f * 2f).roundToInt(), picked.bitmap.height / 2)
            assertEquals("A picked place has an ink ring", if (dark) Color.rgb(243, 241, 238) else Color.rgb(36, 36, 38), ring)
        }
    }

    private fun anchorX(artwork: DiscoveryMarkerBitmap) = (artwork.anchorX * artwork.bitmap.width).roundToInt()
    private fun anchorY(artwork: DiscoveryMarkerBitmap) = (artwork.anchorY * artwork.bitmap.height).roundToInt()
    private fun pixelAtAnchor(artwork: DiscoveryMarkerBitmap) = artwork.bitmap.getPixel(anchorX(artwork), anchorY(artwork))

    private fun assertAnchorAndCanvas(artwork: DiscoveryMarkerBitmap) {
        val bitmap = artwork.bitmap
        assertEquals(.5f, artwork.anchorX, 0f)
        for (x in 0 until bitmap.width) {
            assertTrue("No opaque artwork is clipped at the top", Color.alpha(bitmap.getPixel(x, 0)) < 255)
            assertTrue("No opaque artwork is clipped at the bottom", Color.alpha(bitmap.getPixel(x, bitmap.height - 1)) < 255)
        }
    }

    private fun pixelBounds(bitmap: Bitmap, matches: (Int, Int, Int) -> Boolean): Rect {
        val bounds = Rect(bitmap.width, bitmap.height, 0, 0)
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) if (matches(x, y, bitmap.getPixel(x, y))) {
            bounds.left = minOf(bounds.left, x)
            bounds.top = minOf(bounds.top, y)
            bounds.right = maxOf(bounds.right, x + 1)
            bounds.bottom = maxOf(bounds.bottom, y + 1)
        }
        assertTrue("Expected visible pixels", bounds.width() > 0 && bounds.height() > 0)
        return bounds
    }

    private fun saveDiagnostic(bitmap: Bitmap, name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureFrontendReview") != "true") return
        val app = ApplicationProvider.getApplicationContext<TestAnitabiApplication>()
        val directory = File(app.getExternalFilesDir(null), "frontend-review").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
