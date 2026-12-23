package cn.anitabi.navigator.ui.discovery

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.ImageFailure
import cn.anitabi.navigator.data.images.imageFailure
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import coil3.compose.AsyncImage
import coil3.decode.DataSource
import kotlinx.coroutines.delay
import cn.anitabi.navigator.ui.design.Size as DesignSize

/**
 * A picture on a plain block of [background]. While it loads only the block shows, with no
 * spinner; once it has arrived it fades in. One that failed says so and can be asked for again,
 * in a [compact] place with nothing but a small sign.
 */
@Composable
internal fun DiscoveryImage(
    url: String?,
    variant: AnitabiImageVariant,
    modifier: Modifier = Modifier,
    description: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    compact: Boolean = false,
    background: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    val request = remember(url, variant) { AnitabiImageReference.request(url, variant) }
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier.background(background), contentAlignment = Alignment.Center) {
        when {
            request != null -> key(request) { RemotePicture(request, description, contentScale, compact, ink) }
            url != null && !compact -> PictureFailureNote(ImageFailure.RESOURCE, ink, onRetry = null)
            else -> Icon(
                Icons.Rounded.Place,
                if (url == null) ImageCopy.NONE else imageFailureLabel(ImageFailure.RESOURCE),
                Modifier.size(DesignSize.icon),
                tint = ink,
            )
        }
    }
}

@Composable
private fun RemotePicture(request: String, description: String?, contentScale: ContentScale, compact: Boolean, ink: Color) {
    val failures = LocalPictureFailures.current
    var arrived by remember { mutableStateOf(false) }
    val failure = if (arrived) null else failures[request]
    // Once the wait is over the picture is asked for again under the sign of its failure, so the sign does not blink.
    var due by remember(failure) { mutableStateOf(failure == null) }
    LaunchedEffect(failure) {
        if (failure == null) return@LaunchedEffect
        delay(failures.waitMillis(request))
        due = true
    }
    if (due) FetchedPicture(
        request, description, contentScale, Modifier.fillMaxSize(),
        onArrived = { arrived = true; failures.arrived(request) },
        onFailed = { arrived = false; failures.failed(request, it) },
    )
    when {
        arrived -> Unit
        // Nothing moves while a picture loads; a screen reader is still told.
        failure == null -> Box(Modifier.fillMaxSize().semantics { contentDescription = ImageCopy.LOADING })
        compact -> IconAction(Icons.Rounded.Refresh, ImageCopy.RETRY_ICON, { failures.askAgain(request) }, tint = ink)
        else -> PictureFailureNote(failure.kind, ink, onRetry = { failures.askAgain(request) })
    }
}

/**
 * Asks for one picture and fades it in when it had to be fetched; nothing is drawn before that.
 * [model] is what the image loader takes. Leaving the composition drops the request, so an answer
 * that comes late never reaches whatever took its place.
 */
@Composable
internal fun FetchedPicture(
    model: Any,
    description: String?,
    contentScale: ContentScale,
    modifier: Modifier,
    onArrived: (Size) -> Unit,
    onFailed: (ImageFailure) -> Unit,
) {
    var source by remember { mutableStateOf<DataSource?>(null) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(source) {
        if (source == null) fade.snapTo(0f) else fade.animateTo(1f, Motion.fade(Motion.IMAGE_MILLIS))
    }
    AsyncImage(
        model = model,
        contentDescription = description,
        contentScale = contentScale,
        onSuccess = {
            source = it.result.dataSource
            onArrived(Size(it.result.image.width.toFloat(), it.result.image.height.toFloat()))
        },
        onError = {
            source = null
            onFailed(imageFailure(it.result.throwable))
        },
        // One that is already in memory is simply there.
        modifier = modifier.graphicsLayer { alpha = if (source == DataSource.MEMORY_CACHE) 1f else fade.value },
    )
}

/** Says in words that a picture is missing, and offers another try where one can help. */
@Composable
internal fun PictureFailureNote(kind: ImageFailure, color: Color, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(modifier.padding(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(imageFailureLabel(kind), color = color, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (onRetry != null) TextAction(ImageCopy.RETRY, onRetry, color = color)
    }
}

private fun imageFailureLabel(failure: ImageFailure): String = when (failure) {
    ImageFailure.RESOURCE -> ImageCopy.UNAVAILABLE
    ImageFailure.ACCESS -> ImageCopy.REFUSED
    ImageFailure.NETWORK -> ImageCopy.NETWORK
    ImageFailure.DECODE -> ImageCopy.DECODE
    ImageFailure.UNKNOWN -> ImageCopy.UNKNOWN
}

/** Small rounded thumbnail (h160 variant) used in spot rows. */
@Composable
internal fun DiscoveryThumbnail(url: String?, modifier: Modifier = Modifier) {
    DiscoveryImage(url, AnitabiImageVariant.THUMBNAIL, modifier.clip(Shapes.thumb), compact = true)
}
