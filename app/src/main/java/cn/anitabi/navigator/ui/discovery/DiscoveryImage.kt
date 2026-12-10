package cn.anitabi.navigator.ui.discovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.ImageFailure
import cn.anitabi.navigator.data.images.imageFailure
import coil3.compose.AsyncImage
import cn.anitabi.navigator.ui.copy.ImageCopy

private sealed interface ImageDisplayState {
    data object Loading : ImageDisplayState
    data object Success : ImageDisplayState
    data class Error(val kind: ImageFailure) : ImageDisplayState
}

/** A composition key binds callbacks and retries to exactly one resource/size/request. */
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
            if (url != null && !compact) Text(label, color = foreground, modifier = Modifier.padding(16.dp))
            else Icon(Icons.Rounded.Place, label, Modifier.size(22.dp), tint = foreground)
        } else key(model, retry) {
            var state by remember { mutableStateOf<ImageDisplayState>(ImageDisplayState.Loading) }
            AsyncImage(model = model, contentDescription = description, contentScale = contentScale,
                onLoading = { state = ImageDisplayState.Loading },
                onSuccess = { state = ImageDisplayState.Success },
                onError = { state = ImageDisplayState.Error(imageFailure(it.result.throwable)) },
                modifier = Modifier.fillMaxSize().then(imageModifier))
            when (val current = state) {
                ImageDisplayState.Loading -> CircularProgressIndicator(Modifier.size(24.dp).semantics {
                    contentDescription = ImageCopy.LOADING
                }, color = foreground, strokeWidth = 2.dp)
                ImageDisplayState.Success -> Unit
                is ImageDisplayState.Error -> if (compact) {
                    IconButton(onClick = { onRetry(); retry++ }) {
                        Icon(Icons.Rounded.Refresh, ImageCopy.RETRY_ICON, tint = foreground)
                    }
                } else Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                    Text(imageFailureLabel(current.kind), color = foreground)
                    TextButton(onClick = { onRetry(); retry++ }) { Text(ImageCopy.RETRY, color = foreground) }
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
    DiscoveryImage(url, AnitabiImageVariant.THUMBNAIL, modifier.clip(RoundedCornerShape(8.dp)), compact = true)
}
