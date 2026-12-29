package cn.anitabi.navigator.ui.journal

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File

@Composable
internal fun LiveCamera(
    modifier: Modifier,
    onReady: (ImageCapture?) -> Unit,
    onError: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    AndroidView(factory = { view }, modifier = modifier)
    DisposableEffect(view, owner) {
        var closed = false
        var bound: ProcessCameraProvider? = null
        val preview = Preview.Builder().build()
        val camera = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
        runCatching {
            val provider = ProcessCameraProvider.getInstance(context)
            provider.addListener({
                if (!closed) {
                    runCatching {
                        val current = provider.get()
                        preview.setSurfaceProvider(view.surfaceProvider)
                        current.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, camera)
                        bound = current
                        onReady(camera)
                    }.onFailure { onError() }
                }
            }, ContextCompat.getMainExecutor(context))
        }.onFailure { onError() }
        onDispose {
            closed = true
            bound?.unbind(preview, camera)
            onReady(null)
        }
    }
}

internal fun ImageCapture.shoot(context: android.content.Context, rotation: Int, complete: (File?) -> Unit) {
    val temp = runCatching { File.createTempFile("camera-", ".jpg", context.cacheDir) }.getOrNull()
        ?: return complete(null)
    fun failed() {
        temp.delete()
        complete(null)
    }
    try {
        targetRotation = rotation
        val output = ImageCapture.OutputFileOptions.Builder(temp).build()
        takePicture(output, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) = complete(temp)
            override fun onError(exception: ImageCaptureException) = failed()
        })
    } catch (_: RuntimeException) {
        // The Activity can unbind the camera between tapping the shutter and takePicture.
        failed()
    }
}
