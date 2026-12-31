package cn.anitabi.navigator.data.journal

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val PHOTO_ALBUM = "巡礼手帳"

internal fun photoExportName(mime: String): String {
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "img"
    return "Junrei_${System.currentTimeMillis()}.$extension"
}

/** Publish an exact copy only after the private journal is durable. On Android 8–9 use a chosen document. */
internal suspend fun JournalStore.exportPhoto(context: Context, frame: FrameFile, document: Uri? = null): Uri =
    withContext(Dispatchers.IO) {
        val source = media(frame)
        val mime = inspectPhoto(source)
        require(source.length() == frame.bytes)
        val resolver = context.contentResolver
        val target = if (document != null) {
            require(document.scheme == "content")
            document
        } else {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("请选择保存位置")
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, photoExportName(mime))
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$PHOTO_ALBUM")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            resolver.insert(collection, values) ?: throw IOException("无法创建相册照片")
        }
        try {
            val output = resolver.openOutputStream(target, "w") ?: throw IOException("照片无法写入")
            output.use { out ->
                source.inputStream().use { input ->
                    if (input.copyTo(out) != frame.bytes) throw IOException("照片复制不完整")
                }
            }
            currentCoroutineContext().ensureActive()
            if (document == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                if (resolver.update(target, ready, null, null) != 1) throw IOException("无法完成相册保存")
            }
            target
        } catch (error: Throwable) {
            // Only remove an unpublished row we created, never a user-selected document.
            if (document == null) runCatching { resolver.delete(target, null, null) }
            throw error
        }
    }
