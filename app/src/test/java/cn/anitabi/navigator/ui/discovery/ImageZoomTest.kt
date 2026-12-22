package cn.anitabi.navigator.ui.discovery

import androidx.compose.foundation.MutatePriority
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A phone held upright, 1000 wide and 2000 high, showing a picture that is twice as wide as it is high. */
class ImageZoomTest {
    private val window = Size(1000f, 2000f)
    private val picture = Size(640f, 320f)
    private val frame = PictureFrame.of(window, picture)
    private val middle = Offset(500f, 1000f)

    @Test
    fun `the whole picture is as large as the window allows`() {
        assertEquals(Size(1000f, 500f), frame.whole)
        assertEquals(Size(500f, 2000f), PictureFrame.of(window, Size(100f, 400f)).whole)
        assertEquals("a small picture is enlarged too", Size(1000f, 1000f), PictureFrame.of(window, Size(10f, 10f)).whole)
        assertEquals("one that does not tell its size fills the window", window, PictureFrame.of(window, Size.Zero).whole)
    }

    @Test
    fun `the whole picture stays where it is`() {
        val dragged = frame.pinched(PictureView(), middle, Offset(300f, -400f), 1f)
        assertView(1f, Offset.Zero, dragged)
    }

    @Test
    fun `an enlarged picture can be moved to its edges and no further`() {
        val close = PictureView(zoom = 3f)
        val right = frame.pinched(close, middle, Offset(5_000f, 5_000f), 1f)
        // Three windows wide, so one to either side is hidden; 1500 high, which still fits.
        assertView(3f, Offset(1000f, 0f), right)
        assertView(3f, Offset(-1000f, 0f), frame.pinched(right, middle, Offset(-9_000f, 0f), 1f))
        val closest = frame.pinched(PictureView(zoom = 6f), middle, Offset(0f, 5_000f), 1f)
        assertView(6f, Offset(0f, 500f), closest)
    }

    @Test
    fun `what is between the fingers stays between them`() {
        val before = PictureView(zoom = 2f, offset = Offset(120f, 0f))
        val fingers = Offset(300f, 1010f)
        val moved = Offset(15f, 0f)
        val after = frame.pinched(before, fingers, moved, 1.5f)
        assertEquals(3f, after.zoom, 1e-3f)
        assertOffset(before.spotUnder(fingers), after.spotUnder(fingers + moved), 1e-2f, xOnly = true)
    }

    @Test
    fun `a pinch ends at whole and at closest without pushing the picture away`() {
        val corner = Offset(100f, 900f)
        val close = frame.pinched(PictureView(), corner, Offset.Zero, 40f)
        assertEquals(6f, close.zoom, 0f)
        assertView(close.zoom, close.offset, frame.pinched(close, corner, Offset.Zero, 2f))
        assertView(1f, Offset.Zero, frame.pinched(close, corner, Offset.Zero, 0.01f))
    }

    @Test
    fun `a double tap goes close to the tapped spot and the next one back`() {
        val tapped = Offset(350f, 1000f)
        val close = frame.doubleTapped(PictureView(), tapped)
        assertEquals(2.5f, close.zoom, 0f)
        assertOffset(PictureView().spotUnder(tapped), close.spotUnder(tapped), 1e-2f)
        assertView(1f, Offset.Zero, frame.doubleTapped(close, Offset(900f, 100f)))
    }

    @Test
    fun `a double tap beside the picture leaves no black strip`() {
        val close = frame.doubleTapped(PictureView(), Offset(0f, 0f))
        // 2500 wide and 1250 high: its left edge is at the window's, and it is still in the middle from top to bottom.
        assertView(2.5f, Offset(750f, 0f), close)
    }

    @Test
    fun `the trace of a pinch does not cost a double tap`() {
        assertEquals(2.5f, frame.doubleTapped(PictureView(zoom = 1.01f), middle).zoom, 0f)
    }

    @Test
    fun `the tapped spot stays under the finger all the way`() {
        val tapped = Offset(350f, 1000f)
        val close = frame.doubleTapped(PictureView(), tapped)
        for (step in 0..10) {
            val between = PictureView().towards(close, step / 10f)
            assertOffset(PictureView().spotUnder(tapped), between.spotUnder(tapped), 1e-2f)
        }
    }

    @Test
    fun `fingers that have no known middle zoom around the window's`() {
        assertView(2f, Offset.Zero, frame.pinched(PictureView(), Offset.Unspecified, Offset.Zero, 2f))
    }

    @Test
    fun `nothing moves before there is a picture`() {
        val empty = PictureFrame()
        assertView(1f, Offset.Zero, empty.hold(empty.pinched(PictureView(), middle, Offset(50f, 50f), 3f)))
    }

    @Test
    fun `a double tap is a movement and a finger ends it`() = runTest {
        val clock = BroadcastFrameClock()
        val zoom = pictureZoom()
        val toggle = launch(clock) { zoom.toggle(middle) }
        frames(clock, 4)
        val underway = zoom.view.zoom
        assertTrue("$underway", underway > 1f && underway < 2.5f)
        zoom.gestures.transform(MutatePriority.UserInput) { transformBy(panChange = Offset(10f, 0f)) }
        frames(clock, 4)
        assertTrue(toggle.isCancelled)
        assertEquals("the finger has it now", underway, zoom.view.zoom, 0f)
    }

    @Test
    fun `a double tap arrives`() = runTest {
        val clock = BroadcastFrameClock()
        val zoom = pictureZoom()
        val toggle = launch(clock) { zoom.toggle(Offset(0f, 1000f)) }
        frames(clock, 200)
        assertTrue(toggle.isCompleted)
        assertView(2.5f, Offset(750f, 0f), zoom.view)
    }

    @Test
    fun `a window that changes takes the picture along`() {
        val zoom = pictureZoom()
        zoom.gestures.let { runTest { it.transform { transformBy(zoomChange = 6f, panChange = Offset(9_000f, 0f)) } } }
        assertView(6f, Offset(2500f, 0f), zoom.view)
        zoom.window = Size(400f, 2000f)
        assertView(6f, Offset(1000f, 0f), zoom.view)
        zoom.picture = null
        assertView(1f, Offset.Zero, zoom.view)
    }

    private fun pictureZoom() = PictureZoom().also { it.window = window; it.picture = picture }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.frames(clock: BroadcastFrameClock, count: Int) = repeat(count) {
        runCurrent()
        time += FRAME_NANOS
        clock.sendFrame(time)
        runCurrent()
    }

    private var time = 0L

    /** The place in the whole picture, measured from its middle, that lies under [at]. */
    private fun PictureView.spotUnder(at: Offset): Offset = (at - middle - offset) / zoom

    private fun assertView(zoom: Float, offset: Offset, actual: PictureView) {
        assertEquals(zoom, actual.zoom, 1e-3f)
        assertOffset(offset, actual.offset, 1e-2f)
    }

    private fun assertOffset(expected: Offset, actual: Offset, tolerance: Float, xOnly: Boolean = false) {
        assertEquals("x", expected.x, actual.x, tolerance)
        if (!xOnly) assertEquals("y", expected.y, actual.y, tolerance)
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L
    }
}
