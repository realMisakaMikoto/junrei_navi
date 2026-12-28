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
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.CoverSheet
import cn.anitabi.navigator.data.images.ImageFailure
import cn.anitabi.navigator.data.images.imageFailure
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import coil3.compose.AsyncImage
import coil3.asImage
import coil3.decode.DataSource
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import cn.anitabi.navigator.ui.design.Size as DesignSize

internal val LocalCoverSheet = compositionLocalOf<CoverSheet?> { null }

/**
 * Use an available small picture while the larger one loads. Cache hits appear immediately.
 * A failed picture can be retried, with just a small sign in a [compact] place.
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
            request != null -> key(request) {
                RemotePicture(request, description, contentScale, compact, ink, variant == AnitabiImageVariant.DISPLAY)
            }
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
private fun RemotePicture(
    request: String, description: String?, contentScale: ContentScale, compact: Boolean, ink: Color, useThumbnail: Boolean,
) {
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
        if (useThumbnail) previewRequest(request) else thumbnailRequest(request),
        description, contentScale, Modifier.fillMaxSize(),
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

/** The small circular icon can fill a cover row until the square thumbnail finishes loading. */
@Composable
private fun thumbnailRequest(request: String): Any {
    if (!request.startsWith("https://image.anitabi.cn/bangumi/")) return request
    val context = LocalContext.current
    val sheet = LocalCoverSheet.current
    // A sheet that arrives later must not restart a row's in-flight fetch or reset its painter.
    return remember(context, request) {
        val image = sheet?.icon(request)
        if (image == null) request else ImageRequest.Builder(context).data(request).placeholder(image.asImage()).build()
    }
}

/** The visible map/list thumbnail is already decoded. Use it without fetching another size. */
@Composable
internal fun previewRequest(url: String): ImageRequest {
    val context = LocalContext.current
    return remember(context, url) {
        val small = AnitabiImageReference.request(url, AnitabiImageVariant.THUMBNAIL)
        ImageRequest.Builder(context).data(url).apply {
            if (small != null && small != url) placeholderMemoryCacheKey(small)
        }.build()
    }
}

/**
 * Show a cached result immediately. Only a network response that replaces a blank space fades in.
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
    var source by remember(model) { mutableStateOf<DataSource?>(null) }
    var preview by remember(model) { mutableStateOf(false) }
    val fade = remember(model) { Animatable(0f) }
    LaunchedEffect(source, preview) {
        if (source == DataSource.NETWORK && !preview) fade.animateTo(1f, Motion.fade(Motion.IMAGE_MILLIS))
    }
    AsyncImage(
        model = model,
        contentDescription = description,
        contentScale = contentScale,
        onLoading = { preview = it.painter != null },
        onSuccess = {
            source = it.result.dataSource
            onArrived(Size(it.result.image.width.toFloat(), it.result.image.height.toFloat()))
        },
        onError = {
            source = null
            onFailed(imageFailure(it.result.throwable))
        },
        modifier = modifier.graphicsLayer {
            alpha = when {
                preview -> 1f
                source == null -> 0f
                source == DataSource.NETWORK -> fade.value
                else -> 1f
            }
        },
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
