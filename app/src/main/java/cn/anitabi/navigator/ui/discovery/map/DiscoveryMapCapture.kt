package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.createBitmap
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val PIXEL_COPY_TIMEOUT_MILLIS = 300L

/**
 * The pixels of the map surface under [host], for when the SDK cannot capture itself. Only one
 * live map exists at a time, so the largest shown map surface is the map's. Null when there is none.
 */
internal suspend fun captureMapPixels(host: View): Bitmap? {
    val renderer = renderers(host).maxByOrNull { it.width.toLong() * it.height } ?: return null
    return when (renderer) {
        is TextureView -> renderer.bitmap
        is SurfaceView -> copySurface(renderer)
        else -> null
    }
}

private fun renderers(view: View): List<View> = buildList {
    if (!view.isShown || view.width <= 0 || view.height <= 0) return@buildList
    if (view is SurfaceView || view is TextureView && view.isAvailable) add(view)
    if (view is ViewGroup) repeat(view.childCount) { addAll(renderers(view.getChildAt(it))) }
}

private suspend fun copySurface(surface: SurfaceView): Bitmap? {
    if (!surface.holder.surface.isValid) return null
    val bitmap = createBitmap(surface.width, surface.height)
    val copied = withTimeoutOrNull(PIXEL_COPY_TIMEOUT_MILLIS) {
        suspendCancellableCoroutine { continuation ->
            try {
                PixelCopy.request(surface, bitmap, { result ->
                    if (continuation.isActive) continuation.resume(result == PixelCopy.SUCCESS)
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                continuation.resume(false)
            }
        }
    }
    // A copy still in flight may write into the bitmap, so only a finished failure recycles it.
    if (copied == false) bitmap.recycle()
    return bitmap.takeIf { copied == true }
}
