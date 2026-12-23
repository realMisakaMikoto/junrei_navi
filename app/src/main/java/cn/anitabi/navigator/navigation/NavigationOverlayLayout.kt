package cn.anitabi.navigator.navigation

import kotlin.math.roundToInt

internal enum class NavigationOverlayForm {
    PANEL,
    BUBBLE,
}

/** The side of the screen the ball sticks to. */
internal enum class NavigationOverlaySide {
    LEFT,
    RIGHT,
}

internal data class NavigationOverlayViewport(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    /** What is kept free on the left and right for the panel only: the ball goes to the very edge. */
    val sideMargin: Int = 0,
) {
    init {
        require(right > left && bottom > top) { "Overlay viewport must have positive width and height" }
    }

    fun forForm(form: NavigationOverlayForm): NavigationOverlayViewport = when (form) {
        NavigationOverlayForm.PANEL -> this
        NavigationOverlayForm.BUBBLE -> copy(left = left - sideMargin, right = right + sideMargin, sideMargin = 0)
    }

    val width: Int
        get() = right - left
    val height: Int
        get() = bottom - top
}

internal data class NavigationOverlaySizing(
    val defaultPanelWidth: Int,
    val defaultPanelHeight: Int,
    val minimumPanelWidth: Int,
    val minimumPanelHeight: Int,
    val bubbleSize: Int,
    /** At the edge the ball loses a part of its width, as if it were half way out of the screen. */
    val dockedBubbleWidth: Int,
    val initialTopOffset: Int,
) {
    /**
     * The panel's words grow with the font, its buttons are high enough already. So in the largest text
     * it needs a good half more height and a third more width. The ball does not grow.
     */
    fun forFontScale(fontScale: Float): NavigationOverlaySizing {
        val extra = (fontScale - 1f).coerceIn(0f, 1f)
        fun wider(size: Int) = (size * (1f + extra * EXTRA_WIDTH)).roundToInt()
        fun higher(size: Int) = (size * (1f + extra * EXTRA_HEIGHT)).roundToInt()
        return copy(
            defaultPanelWidth = wider(defaultPanelWidth),
            defaultPanelHeight = higher(defaultPanelHeight),
            minimumPanelWidth = wider(minimumPanelWidth),
            minimumPanelHeight = higher(minimumPanelHeight),
        )
    }

    private companion object {
        const val EXTRA_WIDTH = 0.35f
        const val EXTRA_HEIGHT = 0.6f
    }
}

internal data class NavigationOverlayPosition(
    val horizontalFraction: Float,
    val verticalFraction: Float,
)

internal data class NavigationOverlayLayout(
    val form: NavigationOverlayForm,
    val position: NavigationOverlayPosition,
    val panelWidth: Int,
    val panelHeight: Int,
) {
    /** Null for the panel, and for a ball that is being dragged across the screen. */
    val dockedSide: NavigationOverlaySide?
        get() = when {
            form != NavigationOverlayForm.BUBBLE -> null
            position.horizontalFraction <= 0f -> NavigationOverlaySide.LEFT
            position.horizontalFraction >= 1f -> NavigationOverlaySide.RIGHT
            else -> null
        }
}

internal data class NavigationOverlayFrame(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

internal fun defaultNavigationOverlayLayout(
    viewport: NavigationOverlayViewport,
    sizing: NavigationOverlaySizing,
): NavigationOverlayLayout {
    val width = sizing.defaultPanelWidth.coerceIn(
        sizing.minimumPanelWidth.coerceAtMost(viewport.width),
        viewport.width,
    )
    val height = sizing.defaultPanelHeight.coerceIn(
        sizing.minimumPanelHeight.coerceAtMost(viewport.height),
        viewport.height,
    )
    val initialFrame = clampNavigationOverlayFrame(
        NavigationOverlayFrame(
            x = viewport.right - width,
            y = viewport.top + sizing.initialTopOffset,
            width = width,
            height = height,
        ),
        viewport,
    )
    return NavigationOverlayLayout(
        form = NavigationOverlayForm.PANEL,
        position = navigationOverlayPosition(initialFrame, viewport),
        panelWidth = width,
        panelHeight = height,
    )
}

internal fun restoreNavigationOverlayLayout(
    form: NavigationOverlayForm,
    position: NavigationOverlayPosition,
    panelWidth: Int,
    panelHeight: Int,
    sizing: NavigationOverlaySizing,
): NavigationOverlayLayout = NavigationOverlayLayout(
    form = form,
    position = NavigationOverlayPosition(
        horizontalFraction = position.horizontalFraction.sanitizedFraction(defaultValue = 1f),
        verticalFraction = position.verticalFraction.sanitizedFraction(defaultValue = 0f),
    ),
    panelWidth = panelWidth.coerceAtLeast(sizing.minimumPanelWidth),
    panelHeight = panelHeight.coerceAtLeast(sizing.minimumPanelHeight),
).let(::dockNavigationOverlay)

/** Sends the ball to the nearer side of the screen, at the same height. The panel stays where it is. */
internal fun dockNavigationOverlay(layout: NavigationOverlayLayout): NavigationOverlayLayout {
    if (layout.form != NavigationOverlayForm.BUBBLE) return layout
    val side = if (layout.position.horizontalFraction < 0.5f) 0f else 1f
    return layout.copy(position = layout.position.copy(horizontalFraction = side))
}

internal fun navigationOverlayFrame(
    layout: NavigationOverlayLayout,
    panelViewport: NavigationOverlayViewport,
    sizing: NavigationOverlaySizing,
): NavigationOverlayFrame {
    val viewport = panelViewport.forForm(layout.form)
    val width = when (layout.form) {
        NavigationOverlayForm.PANEL -> layout.panelWidth.coerceIn(
            sizing.minimumPanelWidth.coerceAtMost(viewport.width),
            viewport.width,
        )
        NavigationOverlayForm.BUBBLE ->
            (if (layout.dockedSide == null) sizing.bubbleSize else sizing.dockedBubbleWidth).coerceAtMost(viewport.width)
    }
    val height = when (layout.form) {
        NavigationOverlayForm.PANEL -> layout.panelHeight.coerceIn(
            sizing.minimumPanelHeight.coerceAtMost(viewport.height),
            viewport.height,
        )
        NavigationOverlayForm.BUBBLE -> sizing.bubbleSize.coerceAtMost(viewport.height)
    }
    val horizontalFraction = layout.position.horizontalFraction.sanitizedFraction(defaultValue = 1f)
    val verticalFraction = layout.position.verticalFraction.sanitizedFraction(defaultValue = 0f)
    return NavigationOverlayFrame(
        x = viewport.left + ((viewport.width - width) * horizontalFraction).roundToInt(),
        y = viewport.top + ((viewport.height - height) * verticalFraction).roundToInt(),
        width = width,
        height = height,
    )
}

internal fun moveNavigationOverlay(
    layout: NavigationOverlayLayout,
    deltaX: Int,
    deltaY: Int,
    viewport: NavigationOverlayViewport,
    sizing: NavigationOverlaySizing,
): NavigationOverlayLayout {
    val current = navigationOverlayFrame(layout, viewport, sizing)
    val area = viewport.forForm(layout.form)
    val moved = clampNavigationOverlayFrame(
        current.copy(x = current.x + deltaX, y = current.y + deltaY),
        area,
    )
    return layout.copy(position = navigationOverlayPosition(moved, area))
}

internal fun resizeNavigationOverlay(
    layout: NavigationOverlayLayout,
    deltaWidth: Int,
    deltaHeight: Int,
    viewport: NavigationOverlayViewport,
    sizing: NavigationOverlaySizing,
): NavigationOverlayLayout {
    if (layout.form != NavigationOverlayForm.PANEL) return layout
    val current = navigationOverlayFrame(layout, viewport, sizing)
    val maximumWidth = (viewport.right - current.x).coerceAtLeast(1)
    val maximumHeight = (viewport.bottom - current.y).coerceAtLeast(1)
    val minimumWidth = sizing.minimumPanelWidth.coerceAtMost(maximumWidth)
    val minimumHeight = sizing.minimumPanelHeight.coerceAtMost(maximumHeight)
    val resized = current.copy(
        width = (current.width + deltaWidth).coerceIn(minimumWidth, maximumWidth),
        height = (current.height + deltaHeight).coerceIn(minimumHeight, maximumHeight),
    )
    return layout.copy(
        position = navigationOverlayPosition(resized, viewport),
        panelWidth = resized.width,
        panelHeight = resized.height,
    )
}

internal fun resizeNavigationOverlayFromNearestCorner(
    layout: NavigationOverlayLayout,
    targetWidth: Int,
    targetHeight: Int,
    viewport: NavigationOverlayViewport,
    sizing: NavigationOverlaySizing,
): NavigationOverlayLayout {
    if (layout.form != NavigationOverlayForm.PANEL) return layout
    val current = navigationOverlayFrame(layout, viewport, sizing)
    val width = targetWidth.coerceIn(
        sizing.minimumPanelWidth.coerceAtMost(viewport.width),
        viewport.width,
    )
    val height = targetHeight.coerceIn(
        sizing.minimumPanelHeight.coerceAtMost(viewport.height),
        viewport.height,
    )
    val resized = clampNavigationOverlayFrame(
        NavigationOverlayFrame(
            x = if (current.centerX() <= viewport.centerX()) current.x else current.x + current.width - width,
            y = if (current.centerY() <= viewport.centerY()) current.y else current.y + current.height - height,
            width = width,
            height = height,
        ),
        viewport,
    )
    return layout.copy(
        position = navigationOverlayPosition(resized, viewport),
        panelWidth = resized.width,
        panelHeight = resized.height,
    )
}

internal fun collapseNavigationOverlay(
    layout: NavigationOverlayLayout,
    viewport: NavigationOverlayViewport,
    sizing: NavigationOverlaySizing,
): NavigationOverlayLayout {
    if (layout.form == NavigationOverlayForm.BUBBLE) return layout
    val panel = navigationOverlayFrame(layout, viewport, sizing)
    val bubbleHeight = sizing.bubbleSize.coerceAtMost(viewport.height)
    val bubble = panel.copy(
        y = if (panel.centerY() <= viewport.centerY()) panel.y else panel.y + panel.height - bubbleHeight,
        height = bubbleHeight,
    )
    return layout.copy(
        form = NavigationOverlayForm.BUBBLE,
        position = navigationOverlayPosition(bubble, viewport).copy(
            horizontalFraction = if (panel.centerX() <= viewport.centerX()) 0f else 1f,
        ),
    )
}

internal fun expandNavigationOverlay(
    layout: NavigationOverlayLayout,
    viewport: NavigationOverlayViewport,
    sizing: NavigationOverlaySizing,
): NavigationOverlayLayout {
    if (layout.form == NavigationOverlayForm.PANEL) return layout
    val bubble = navigationOverlayFrame(layout, viewport, sizing)
    val panelWidth = layout.panelWidth.coerceIn(
        sizing.minimumPanelWidth.coerceAtMost(viewport.width),
        viewport.width,
    )
    val panelHeight = layout.panelHeight.coerceIn(
        sizing.minimumPanelHeight.coerceAtMost(viewport.height),
        viewport.height,
    )
    val panel = clampNavigationOverlayFrame(
        NavigationOverlayFrame(
            x = if (bubble.centerX() <= viewport.centerX()) bubble.x else bubble.x + bubble.width - panelWidth,
            y = if (bubble.centerY() <= viewport.centerY()) bubble.y else bubble.y + bubble.height - panelHeight,
            width = panelWidth,
            height = panelHeight,
        ),
        viewport,
    )
    return layout.copy(
        form = NavigationOverlayForm.PANEL,
        position = navigationOverlayPosition(panel, viewport),
    )
}

private fun navigationOverlayPosition(
    frame: NavigationOverlayFrame,
    viewport: NavigationOverlayViewport,
): NavigationOverlayPosition {
    val availableX = viewport.width - frame.width
    val availableY = viewport.height - frame.height
    return NavigationOverlayPosition(
        horizontalFraction = if (availableX <= 0) 0f else (frame.x - viewport.left).toFloat() / availableX,
        verticalFraction = if (availableY <= 0) 0f else (frame.y - viewport.top).toFloat() / availableY,
    )
}

private fun clampNavigationOverlayFrame(
    frame: NavigationOverlayFrame,
    viewport: NavigationOverlayViewport,
): NavigationOverlayFrame {
    val width = frame.width.coerceIn(1, viewport.width)
    val height = frame.height.coerceIn(1, viewport.height)
    return NavigationOverlayFrame(
        x = frame.x.coerceIn(viewport.left, viewport.right - width),
        y = frame.y.coerceIn(viewport.top, viewport.bottom - height),
        width = width,
        height = height,
    )
}

private fun NavigationOverlayFrame.centerX(): Int = x + width / 2

private fun NavigationOverlayFrame.centerY(): Int = y + height / 2

private fun NavigationOverlayViewport.centerX(): Int = left + width / 2

private fun NavigationOverlayViewport.centerY(): Int = top + height / 2

private fun Float.sanitizedFraction(defaultValue: Float): Float =
    if (isFinite()) coerceIn(0f, 1f) else defaultValue
