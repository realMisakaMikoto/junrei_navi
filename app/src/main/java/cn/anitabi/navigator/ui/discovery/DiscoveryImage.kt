package cn.anitabi.navigator.ui.discovery

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.ImageFailure
import cn.anitabi.navigator.data.images.imageFailure
import coil3.compose.AsyncImage
import coil3.decode.DataSource
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction

private sealed interface ImageDisplayState {
    data object Loading : ImageDisplayState

    /** [fresh] when the picture had to be fetched or decoded; one already in memory is simply there. */
    data class Success(val fresh: Boolean) : ImageDisplayState
    data class Error(val kind: ImageFailure) : ImageDisplayState
}

/**
 * A picture on a plain block of [background]. While it loads only the block shows, with no
 * spinner; once it has arrived it fades in. A composition key binds callbacks and retries to
 * exactly one resource/size/request.
 */
@Composable
internal fun DiscoveryImage(
    url: String?,
    variant: AnitabiImageVariant,
    modifier: Modifier = Modifier,
    description: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    compact: Boolean = false,
    foreground: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    background: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    imageModifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    val model = remember(url, variant) { AnitabiImageReference.request(url, variant) }
    var retry by remember(model) { mutableIntStateOf(0) }
    Box(modifier.background(background), contentAlignment = Alignment.Center) {
        if (model == null) {
            val label = if (url == null) ImageCopy.NONE else imageFailureLabel(ImageFailure.RESOURCE)
            if (url != null && !compact) Text(label, color = foreground, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(Space.l))
            else Icon(Icons.Rounded.Place, label, Modifier.size(22.dp), tint = foreground)
        } else key(model, retry) {
            var state by remember { mutableStateOf<ImageDisplayState>(ImageDisplayState.Loading) }
            val shown = remember { Animatable(0f) }
            LaunchedEffect(state) {
                when (val current = state) {
                    is ImageDisplayState.Success -> if (current.fresh) shown.animateTo(1f, Motion.fade(Motion.IMAGE_MILLIS)) else shown.snapTo(1f)
                    else -> shown.snapTo(0f)
                }
            }
            AsyncImage(model = model, contentDescription = description, contentScale = contentScale,
                onLoading = { state = ImageDisplayState.Loading },
                onSuccess = { state = ImageDisplayState.Success(fresh = it.result.dataSource != DataSource.MEMORY_CACHE) },
                onError = { state = ImageDisplayState.Error(imageFailure(it.result.throwable)) },
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.then(imageModifier))
            when (val current = state) {
                // Nothing moves while a picture loads; a screen reader is still told.
                ImageDisplayState.Loading -> Box(Modifier.fillMaxSize().semantics { contentDescription = ImageCopy.LOADING })
                is ImageDisplayState.Success -> Unit
                is ImageDisplayState.Error -> if (compact) {
                    IconAction(Icons.Rounded.Refresh, ImageCopy.RETRY_ICON, { onRetry(); retry++ }, tint = foreground)
                } else Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(Space.l)) {
                    Text(imageFailureLabel(current.kind), color = foreground, style = MaterialTheme.typography.bodyMedium)
                    TextAction(ImageCopy.RETRY, { onRetry(); retry++ }, color = foreground)
                }
            }
        }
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
