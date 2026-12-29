package cn.anitabi.navigator.ui.discovery

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlin.math.abs
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.ImageFailure
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.InkProgress
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import coil3.request.ImageRequest
import kotlinx.coroutines.launch
import coil3.size.Size as PictureSize

/** Behind white words and signs, so they can be read on a bright picture too. */
private val VEIL = Color.Black.copy(alpha = 0.6f)

private val LOADING_LINE_WIDTH = 96.dp

/** A picture that is there sooner than this needs no word that it is loading. */
private const val LOADING_PAUSE_MILLIS = 300

/**
 * One picture on black, filling the screen. It opens with the size the cards show; the original,
 * which can be many times larger, is fetched only when somebody asks for it. Two fingers or a
 * double tap bring it closer, one finger moves it. Back and the cross close it.
 */
@Composable
internal fun DiscoveryImageViewer(
    url: String,
    description: String = ImageCopy.VIEWER,
    index: Int = 0,
    count: Int = 1,
    onSelect: (Int) -> Unit = {},
    actions: (@Composable () -> Unit)? = null,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, windowTitle = description),
    ) {
        LightBarIcons()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            key(index, url) {
                ViewerPictures(url, description, actions) { delta ->
                    if (count > 1) onSelect((index + delta).mod(count))
                }
            }
            if (count > 1) Row(
                Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(Space.s).background(VEIL, Shapes.pill),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "上一张", { onSelect((index - 1).mod(count)) }, tint = Color.White)
                Text("${index + 1} / $count", color = Color.White)
                IconAction(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "下一张", { onSelect((index + 1) % count) }, tint = Color.White)
            }
            IconAction(
                Icons.Rounded.Close, ImageCopy.CLOSE_VIEWER, onClose,
                Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(Space.s).background(VEIL, CircleShape),
                tint = Color.White,
            )
        }
    }
}

/**
 * White clock and battery for as long as the viewer is open. The dialog is a window of its own
 * that takes dark ones over from the app's theme; the window below keeps what it has.
 */
@Composable
private fun LightBarIcons() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: return
    SideEffect {
        val bars = WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
    }
}

/** What became of one of the two sizes of the picture. */
@Stable
private class ViewerPicture(val request: String?) {
    var size by mutableStateOf<Size?>(null)
    var failure by mutableStateOf(if (request == null) ImageFailure.RESOURCE else null)
}

@Composable
private fun BoxScope.ViewerPictures(
    url: String, description: String, actions: (@Composable () -> Unit)?, turn: (Int) -> Unit,
) {
    val preview = remember { ViewerPicture(AnitabiImageReference.request(url, AnitabiImageVariant.DISPLAY)) }
    val original = remember { ViewerPicture(AnitabiImageReference.request(url, AnitabiImageVariant.ORIGINAL)) }
    var originalWanted by rememberSaveable { mutableStateOf(false) }
    val shown = original.size ?: preview.size
    ZoomedPicture(shown, description, turn) { modifier ->
        // The small one stays below, so there is always something to look at while the original comes.
        PictureLayer(preview, modifier)
        if (originalWanted) PictureLayer(original, modifier, wholeSize = true)
    }
    Column(
        Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(Space.s),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!originalWanted) TextAction(
            ImageCopy.FULL, { originalWanted = true }, Modifier.background(VEIL, Shapes.pill), color = Color.White,
        )
        if (shown != null) PictureStatus(if (originalWanted) original else preview, Modifier.padding(Space.s))
        if (actions != null) Column(
            Modifier.padding(top = Space.xs).fillMaxWidth().background(VEIL, Shapes.card),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { actions() }
    }
    if (shown == null) PictureStatus(if (originalWanted) original else preview, Modifier.align(Alignment.Center).padding(Space.l))
}

/** Everything in [content] lies and moves as one picture, [picture] pixels large. */
@Composable
private fun ZoomedPicture(picture: Size?, description: String, turn: (Int) -> Unit, content: @Composable (Modifier) -> Unit) {
    val onTurn by rememberUpdatedState(turn)
    val zoom = remember { PictureZoom() }
    val scope = rememberCoroutineScope()
    SideEffect { zoom.picture = picture }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { zoom.window = it.toSize() }
            // Observe before the transformer consumes movement. A pinch, zoomed pan or
            // predominantly vertical gesture always belongs to the current frame.
            .pointerInput(zoom) {
                val threshold = 52.dp.toPx()
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var single = zoom.view.zoom <= 1.01f
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull()
                        if (change == null || change.id != first.id || zoom.view.zoom > 1.01f) single = false
                        if (single && change != null && !change.pressed) {
                            val delta = change.position - first.position
                            if (abs(delta.x) > threshold && abs(delta.x) > abs(delta.y) * 1.5f) {
                                onTurn(if (delta.x < 0f) 1 else -1)
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .transformable(zoom.gestures)
            .pointerInput(zoom) { detectTapGestures(onDoubleTap = { at -> scope.launch { zoom.toggle(at) } }) }
            .then(if (picture == null) Modifier else Modifier.semantics { contentDescription = description; role = Role.Image }),
    ) {
        content(Modifier.fillMaxSize().graphicsLayer {
            val view = zoom.view
            scaleX = view.zoom
            scaleY = view.zoom
            translationX = view.offset.x
            translationY = view.offset.y
        })
    }
}

/** [wholeSize] keeps every pixel, for coming closer; otherwise a picture is only read as large as the screen. */
@Composable
private fun PictureLayer(picture: ViewerPicture, modifier: Modifier, wholeSize: Boolean = false) {
    if (picture.request == null || picture.failure != null) return
    val context = LocalContext.current
    val model = if (wholeSize) remember(context, picture) {
        ImageRequest.Builder(context).data(picture.request).size(PictureSize.ORIGINAL).build()
    } else previewRequest(picture.request)
    val failures = LocalPictureFailures.current
    FetchedPicture(
        model, null, ContentScale.Fit, modifier,
        // The card below may still say that it failed there.
        onArrived = { picture.size = it; failures.arrived(picture.request) },
        onFailed = { picture.failure = it },
    )
}

/** That [picture] is on its way or could not be loaded; nothing once it is there. */
@Composable
private fun PictureStatus(picture: ViewerPicture, modifier: Modifier) {
    val failure = picture.failure
    when {
        failure != null -> PictureFailureNote(
            failure, Color.White, onRetry = if (picture.request == null) null else ({ picture.failure = null }),
            modifier.background(VEIL, Shapes.card),
        )
        picture.size == null -> LoadingLine(modifier)
    }
}

@Composable
private fun LoadingLine(modifier: Modifier) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, Motion.fade(delayMillis = LOADING_PAUSE_MILLIS)) }
    Box(modifier.semantics(mergeDescendants = true) { contentDescription = ImageCopy.LOADING }.graphicsLayer { alpha = shown.value }) {
        InkProgress(Modifier.width(LOADING_LINE_WIDTH), color = Color.White, track = VEIL)
    }
}
