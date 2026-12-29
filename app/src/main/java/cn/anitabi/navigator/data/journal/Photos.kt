package cn.anitabi.navigator.data.journal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val PHOTO_LIMIT = 160_000_000L

/** Camera and picker both use the app's private copy. File names and content URIs never leave the device. */
internal suspend fun copyPhoto(context: Context, uri: Uri): File = withContext(Dispatchers.IO) {
    require(uri.scheme == "content")
    val copy = File.createTempFile("photo-", ".part", context.cacheDir)
    try {
        val available = (copy.parentFile!!.usableSpace - 12_000_000).coerceAtMost(PHOTO_LIMIT)
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("照片无法打开")
        input.use {
            copy.outputStream().use { out ->
                val bytes = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(bytes)
                    if (n < 0) break
                    total += n
                    if (total > available) throw IOException("照片过大或手机空间不足")
                    out.write(bytes, 0, n)
                }
            }
        }
        inspectPhoto(copy)
        copy
    } catch (e: Exception) {
        copy.delete()
        throw e
    }
}

internal fun inspectPhoto(file: File): String {
    require(file.isFile && file.length() in 1..PHOTO_LIMIT)
    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, info)
    require(info.outWidth > 0 && info.outHeight > 0 && info.outWidth.toLong() * info.outHeight <= 256_000_000L)
    return requireNotNull(info.outMimeType).also { require(it.startsWith("image/")) }
}

internal suspend fun loadFrame(context: Context, model: Any, size: Int): Bitmap? {
    val request = ImageRequest.Builder(context).data(model).size(size, size).allowHardware(false).build()
    val loaded = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
    return loaded.image.toBitmap()
}

private fun crop(source: Bitmap, ratio: Float): Rect {
    val w = minOf(source.width, (source.height * ratio).toInt()).coerceAtLeast(1)
    val h = minOf(source.height, (source.width / ratio).toInt()).coerceAtLeast(1)
    val left = (source.width - w) / 2
    val top = (source.height - h) / 2
    return Rect(left, top, left + w, top + h)
}

/** Re-encoding draws only pixels, never EXIF, GPS, a private caption or the original bytes. */
internal fun savePixels(bitmap: Bitmap, output: OutputStream, quality: Int = 93) {
    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) throw IOException("图片保存失败")
}

internal fun frameRatio(width: Int, height: Int): Float =
    if (width <= 0 || height <= 0) 16f / 9f else (width.toFloat() / height).coerceIn(.4f, 4f)

internal fun comparison(reference: Bitmap, real: Bitmap, title: String, target: File) {
    val ratio = frameRatio(reference.width, reference.height)
    val width = minOf(1440, (1920 * ratio).toInt())
    val height = (width / ratio).toInt()
    val result = Bitmap.createBitmap(width, height * 2 + 100, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(result)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawColor(Color.rgb(246, 245, 241))
        canvas.drawBitmap(reference, crop(reference, ratio), Rect(0, 0, width, height), ink)
        canvas.drawBitmap(real, crop(real, ratio), Rect(0, height + 6, width, height * 2 + 6), ink)
        ink.color = Color.rgb(36, 36, 38)
        ink.textSize = 35f
        val text = title.replace('\n', ' ')
        val max = ink.breakText(text, true, width - 380f, null)
        canvas.drawText(text.take(max) + if (max < text.length) "…" else "", 34f, height * 2 + 64f, ink)
        ink.textSize = 27f
        ink.color = Color.rgb(83, 86, 88)
        ink.textAlign = Paint.Align.RIGHT
        canvas.drawText("参考图 · Anitabi", width - 34f, height * 2 + 64f, ink)
        target.outputStream().use { savePixels(result, it) }
    } finally {
        result.recycle()
    }
}

internal suspend fun makeComparison(context: Context, scene: Scene, real: File, text: String): File? =
    withContext(Dispatchers.IO) {
        val source = AnitabiImageReference.request(scene.point.imageUrl, AnitabiImageVariant.DISPLAY) ?: return@withContext null
        val reference = loadFrame(context, source, 1440) ?: return@withContext null
        val photo = loadFrame(context, real, 2048) ?: throw IOException("无法读取实拍")
        val target = File.createTempFile("pair-", ".jpg", context.cacheDir)
        try {
            comparison(reference, photo, text, target)
            target
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

private fun JournalStore.retain(file: File): FrameFile {
    val mime = inspectPhoto(file)
    val ext = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heif", "image/heic" -> "heic"
        else -> "img"
    }
    val frame = FrameFile("${newId()}.$ext", file.length(), mime)
    val destination = media(frame)
    destination.parentFile?.mkdirs()
    Files.copy(file.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
    return frame
}

internal suspend fun JournalStore.savePhoto(scene: Scene, dayId: String?, original: File, paired: File?, note: String): Visit =
    withContext(Dispatchers.IO) {
        val day = dayId?.let(state.value::day)
        val copy = retain(original)
        var pair: FrameFile? = null
        try {
            pair = paired?.let { retain(it) }
            val visit = Visit(
                scene, Shooting.SHOT, note = note, dayId = dayId, stopId = day?.stops?.find { it.scene.id == scene.id }?.id,
                zone = day?.zone ?: java.time.ZoneId.systemDefault().id, photo = copy, comparison = pair,
            )
            if (!update { it.record(visit) }) throw IOException("照片未能写入手帳")
            visit
        } catch (e: Exception) {
            if (state.value.visits.none { it.photo == copy }) {
                media(copy).delete()
                pair?.let { media(it).delete() }
            }
            throw e
        }
    }
