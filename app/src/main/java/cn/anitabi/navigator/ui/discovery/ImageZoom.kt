package cn.anitabi.navigator.ui.discovery

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.TransformableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isSpecified
import cn.anitabi.navigator.ui.design.Motion
import kotlin.math.min

/** The whole picture, what a double tap brings it to, and the closest one can get. */
private const val WHOLE = 1f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val CLOSEST_ZOOM = 6f

/** Up to here a picture still counts as whole: what is left of a pinch should not cost a double tap. */
private const val NEARLY_WHOLE = 1.05f

/**
 * How a picture lies in its window: [zoom] times as large as the whole picture, with its middle
 * [offset] pixels away from the middle of the window.
 */
internal data class PictureView(val zoom: Float = WHOLE, val offset: Offset = Offset.Zero) {
    /**
     * A place between here and [end], where [way] is 0 here and 1 there. Zoom and offset go
     * together, so a spot that is under the finger at both ends is under it all the way.
     */
    fun towards(end: PictureView, way: Float): PictureView =
        PictureView(zoom + (end.zoom - zoom) * way, offset + (end.offset - offset) * way)
}

/** The [window] a picture is looked at in and the size the [whole] picture has there, in pixels. */
internal data class PictureFrame(val window: Size = Size.Zero, val whole: Size = Size.Zero) {

    /** [view] kept between whole and closest, and with no edge of the picture inside the window that need not be there. */
    fun hold(view: PictureView): PictureView {
        if (whole.isEmpty()) return PictureView()
        val zoom = view.zoom.coerceIn(WHOLE, CLOSEST_ZOOM)
        return PictureView(
            zoom,
            Offset(
                view.offset.x.within((whole.width * zoom - window.width) / 2f),
                view.offset.y.within((whole.height * zoom - window.height) / 2f),
            ),
        )
    }

    /** Two fingers around [centroid] spread by [change] while they, or a single one, moved by [pan]. */
    fun pinched(view: PictureView, centroid: Offset, pan: Offset, change: Float): PictureView {
        val zoom = (view.zoom * change).coerceIn(WHOLE, CLOSEST_ZOOM)
        return hold(PictureView(zoom, view.offsetKeeping(centroid, zoom) + pan))
    }

    /** Up close around the tapped spot, or back to the whole picture. */
    fun doubleTapped(view: PictureView, at: Offset): PictureView =
        if (view.zoom > NEARLY_WHOLE) PictureView()
        else hold(PictureView(DOUBLE_TAP_ZOOM, view.offsetKeeping(at, DOUBLE_TAP_ZOOM)))

    /** Where the picture has to lie at [zoom] for the spot that is under [at] now to be there still. */
    private fun PictureView.offsetKeeping(at: Offset, zoom: Float): Offset {
        val fromMiddle = if (at.isSpecified) at - window.center else Offset.Zero
        return fromMiddle - (fromMiddle - offset) * (zoom / this.zoom)
    }

    companion object {
        /** [picture] as large as it can be in [window] without losing an edge; one of unknown size fills it. */
        fun of(window: Size, picture: Size): PictureFrame {
            if (window.isEmpty() || picture.isEmpty()) return PictureFrame(window, window)
            return PictureFrame(window, picture * min(window.width / picture.width, window.height / picture.height))
        }
    }
}

/** At most [reach] to either side, and in the middle when the picture has no room to move. */
private fun Float.within(reach: Float): Float = if (reach <= 0f) 0f else coerceIn(-reach, reach)

/** Where the picture of the viewer lies, and how fingers move it. */
@Stable
internal class PictureZoom {
    var window by mutableStateOf(Size.Zero)

    /** How large the picture is, in pixels; without one there is nothing to move. */
    var picture by mutableStateOf<Size?>(null)
    private var aim by mutableStateOf(PictureView())
    private val frame: PictureFrame get() = picture?.let { PictureFrame.of(window, it) } ?: PictureFrame()

    val view: PictureView get() = frame.hold(aim)

    /** What a pinch and a drag do. The spot between the fingers stays between them. */
    val gestures: TransformableState = TransformableState { centroid, change, pan, _ ->
        aim = frame.pinched(view, centroid, pan, change)
    }

    /** What a double tap at [at] does. A finger that takes hold of the picture on its way ends the movement there. */
    suspend fun toggle(at: Offset) = gestures.transform {
        val start = view
        val end = frame.doubleTapped(start, at)
        animate(0f, 1f, animationSpec = Motion.spatial()) { way, _ -> aim = start.towards(end, way) }
    }
}
