package cn.anitabi.navigator.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationOverlayLayoutTest {
    private val sizing = NavigationOverlaySizing(
        defaultPanelWidth = 232,
        defaultPanelHeight = 212,
        minimumPanelWidth = 216,
        minimumPanelHeight = 188,
        bubbleSize = 48,
        dockedBubbleWidth = 40,
        initialTopOffset = 72,
    )
    /** A screen 400 wide: the panel keeps 8 free on both sides, the ball goes to the edge. */
    private val portrait = NavigationOverlayViewport(left = 8, top = 32, right = 392, bottom = 792, sideMargin = 8)

    @Test
    fun `default panel is compact and inside the safe viewport`() {
        val layout = defaultNavigationOverlayLayout(portrait, sizing)

        assertEquals(NavigationOverlayForm.PANEL, layout.form)
        assertEquals(NavigationOverlayFrame(160, 104, 232, 212), frame(layout))
    }

    @Test
    fun `moving panel and bubble clamps them to every viewport edge`() {
        val panel = defaultNavigationOverlayLayout(portrait, sizing)
        val panelTopLeft = moveNavigationOverlay(panel, -10_000, -10_000, portrait, sizing)
        val panelBottomRight = moveNavigationOverlay(panelTopLeft, 10_000, 10_000, portrait, sizing)
        assertEquals(NavigationOverlayFrame(8, 32, 232, 212), frame(panelTopLeft))
        assertEquals(NavigationOverlayFrame(160, 580, 232, 212), frame(panelBottomRight))

        val bubble = collapseNavigationOverlay(panel, portrait, sizing)
        val bubbleTopLeft = moveNavigationOverlay(bubble, -10_000, -10_000, portrait, sizing)
        val bubbleBottomRight = moveNavigationOverlay(bubbleTopLeft, 10_000, 10_000, portrait, sizing)
        assertEquals(NavigationOverlayForm.BUBBLE, bubbleBottomRight.form)
        assertEquals(NavigationOverlayFrame(0, 32, 40, 48), frame(bubbleTopLeft))
        assertEquals(NavigationOverlayFrame(360, 744, 40, 48), frame(bubbleBottomRight))
    }

    @Test
    fun `resizing keeps the origin and clamps minimum and available maximum`() {
        val layout = defaultNavigationOverlayLayout(portrait, sizing)
        val minimum = resizeNavigationOverlay(layout, -10_000, -10_000, portrait, sizing)
        assertEquals(NavigationOverlayFrame(160, 104, 216, 188), frame(minimum))

        val moved = moveNavigationOverlay(minimum, -10_000, -10_000, portrait, sizing)
        val maximum = resizeNavigationOverlay(moved, 10_000, 10_000, portrait, sizing)
        assertEquals(NavigationOverlayFrame(8, 32, 384, 760), frame(maximum))

        val bubble = collapseNavigationOverlay(layout, portrait, sizing)
        assertEquals(bubble, resizeNavigationOverlay(bubble, 100, 100, portrait, sizing))
    }

    @Test
    fun `the panel grows with the font and the ball does not`() {
        val large = sizing.forFontScale(2f)
        assertEquals(sizing, sizing.forFontScale(1f))
        assertEquals("small text needs no smaller window", sizing, sizing.forFontScale(0.85f))
        assertEquals(313 to 339, large.defaultPanelWidth to large.defaultPanelHeight)
        assertEquals(292 to 301, large.minimumPanelWidth to large.minimumPanelHeight)
        assertEquals(48 to 40, large.bubbleSize to large.dockedBubbleWidth)

        // A window made small in normal text is high enough in large text too, and small again afterwards.
        val small = resizeNavigationOverlay(defaultNavigationOverlayLayout(portrait, sizing), -10_000, -10_000, portrait, sizing)
        val inLargeText = navigationOverlayFrame(small, portrait, large)
        assertEquals(292 to 301, inLargeText.width to inLargeText.height)
        assertEquals(NavigationOverlayFrame(160, 104, 216, 188), frame(small))
    }

    @Test
    fun `collapse and expand preserve the panel size at every corner`() {
        val panel = defaultNavigationOverlayLayout(portrait, sizing)
        listOf(
            Triple(-10_000 to -10_000, NavigationOverlayFrame(0, 32, 40, 48), "top left"),
            Triple(10_000 to -10_000, NavigationOverlayFrame(360, 32, 40, 48), "top right"),
            Triple(-10_000 to 10_000, NavigationOverlayFrame(0, 744, 40, 48), "bottom left"),
            Triple(10_000 to 10_000, NavigationOverlayFrame(360, 744, 40, 48), "bottom right"),
        ).forEach { (delta, expectedBubble, corner) ->
            val moved = moveNavigationOverlay(panel, delta.first, delta.second, portrait, sizing)
            val bubble = collapseNavigationOverlay(moved, portrait, sizing)
            val expanded = expandNavigationOverlay(bubble, portrait, sizing)

            assertEquals(corner, expectedBubble, frame(bubble))
            assertEquals(frame(moved), frame(expanded))
            assertEquals(panel.panelWidth, expanded.panelWidth)
            assertEquals(panel.panelHeight, expanded.panelHeight)
        }
    }

    @Test
    fun `compact size toggle preserves every nearest corner and can expand again`() {
        val panel = defaultNavigationOverlayLayout(portrait, sizing)
        listOf(
            Triple(-10_000 to -10_000, NavigationOverlayFrame(8, 32, 216, 188), "top left"),
            Triple(10_000 to -10_000, NavigationOverlayFrame(176, 32, 216, 188), "top right"),
            Triple(-10_000 to 10_000, NavigationOverlayFrame(8, 604, 216, 188), "bottom left"),
            Triple(10_000 to 10_000, NavigationOverlayFrame(176, 604, 216, 188), "bottom right"),
        ).forEach { (delta, expectedCompact, corner) ->
            val moved = moveNavigationOverlay(panel, delta.first, delta.second, portrait, sizing)
            val compact = resizeNavigationOverlayFromNearestCorner(
                moved,
                sizing.minimumPanelWidth,
                sizing.minimumPanelHeight,
                portrait,
                sizing,
            )
            val expanded = resizeNavigationOverlayFromNearestCorner(
                compact,
                sizing.defaultPanelWidth,
                sizing.defaultPanelHeight,
                portrait,
                sizing,
            )

            assertEquals(corner, expectedCompact, frame(compact))
            assertEquals(corner, frame(moved), frame(expanded))
        }
    }

    @Test
    fun `restored layout preserves bubble mode and sanitizes saved geometry`() {
        val restored = restoreNavigationOverlayLayout(
            form = NavigationOverlayForm.BUBBLE,
            position = NavigationOverlayPosition(Float.NaN, Float.POSITIVE_INFINITY),
            panelWidth = -1,
            panelHeight = 1,
            sizing = sizing,
        )

        assertEquals(NavigationOverlayForm.BUBBLE, restored.form)
        assertEquals(sizing.minimumPanelWidth, restored.panelWidth)
        assertEquals(sizing.minimumPanelHeight, restored.panelHeight)
        assertEquals(NavigationOverlayFrame(360, 32, 40, 48), frame(restored))
    }

    @Test
    fun `viewport change reclamps both forms without changing preferred panel size`() {
        val panel = defaultNavigationOverlayLayout(portrait, sizing)
        val landscape = NavigationOverlayViewport(left = 24, top = 8, right = 776, bottom = 392, sideMargin = 8)
        val landscapePanel = navigationOverlayFrame(panel, landscape, sizing)
        val landscapeBubble = navigationOverlayFrame(
            collapseNavigationOverlay(panel, portrait, sizing),
            landscape,
            sizing,
        )

        assertEquals(NavigationOverlayFrame(544, 31, 232, 212), landscapePanel)
        assertEquals(NavigationOverlayFrame(744, 42, 40, 48), landscapeBubble)
        assertEquals(232, panel.panelWidth)
        assertEquals(212, panel.panelHeight)
    }

    @Test
    fun `a ball dragged over the screen is whole until it is let go and then sticks to the nearer side`() {
        val docked = collapseNavigationOverlay(defaultNavigationOverlayLayout(portrait, sizing), portrait, sizing)
        assertEquals(NavigationOverlaySide.RIGHT, docked.dockedSide)

        listOf(-100 to NavigationOverlaySide.RIGHT, -300 to NavigationOverlaySide.LEFT).forEach { (deltaX, side) ->
            val dragged = moveNavigationOverlay(docked, deltaX, 200, portrait, sizing)
            assertEquals(null, dragged.dockedSide)
            assertEquals(48, frame(dragged).width)

            val released = dockNavigationOverlay(dragged)

            assertEquals(side, released.dockedSide)
            assertEquals(40, frame(released).width)
            assertEquals(if (side == NavigationOverlaySide.LEFT) 0 else 360, frame(released).x)
            assertEquals(frame(dragged).y, frame(released).y)
        }
    }

    @Test
    fun `only the ball sticks to a side`() {
        val panel = moveNavigationOverlay(defaultNavigationOverlayLayout(portrait, sizing), -60, 0, portrait, sizing)

        assertEquals(null, panel.dockedSide)
        assertEquals(panel, dockNavigationOverlay(panel))
    }

    @Test
    fun `a ball that was saved away from the sides is restored at the nearer one`() {
        val restored = restoreNavigationOverlayLayout(
            form = NavigationOverlayForm.BUBBLE,
            position = NavigationOverlayPosition(0.25f, 0.75f),
            panelWidth = 260,
            panelHeight = 240,
            sizing = sizing,
        )

        assertEquals(NavigationOverlayFrame(0, 566, 40, 48), frame(restored))
        assertEquals(NavigationOverlayFrame(8, 374, 260, 240), frame(expandNavigationOverlay(restored, portrait, sizing)))
    }

    @Test
    fun `viewport smaller than every minimum still keeps both forms visible`() {
        val tiny = NavigationOverlayViewport(left = 5, top = 7, right = 45, bottom = 37)
        val panel = defaultNavigationOverlayLayout(tiny, sizing)
        val moved = moveNavigationOverlay(panel, 10_000, -10_000, tiny, sizing)
        val resized = resizeNavigationOverlay(moved, -10_000, 10_000, tiny, sizing)
        val bubble = collapseNavigationOverlay(resized, tiny, sizing)
        val expanded = expandNavigationOverlay(bubble, tiny, sizing)

        listOf(panel, moved, resized, bubble, expanded).forEach { layout ->
            assertEquals(NavigationOverlayFrame(5, 7, 40, 30), navigationOverlayFrame(layout, tiny, sizing))
        }
    }

    private fun frame(layout: NavigationOverlayLayout): NavigationOverlayFrame =
        navigationOverlayFrame(layout, portrait, sizing)
}
