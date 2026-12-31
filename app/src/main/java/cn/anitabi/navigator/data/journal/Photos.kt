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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val PHOTO_LIMIT = 160_000_000L

/** Also discard a completed temp file if cancellation wins the return to the caller. */
private suspend fun temporaryPhoto(context: Context, prefix: String, suffix: String, write: suspend (File) -> Unit): File {
    var file: File? = null
    try {
        return withContext(Dispatchers.IO) {
            val temp = File.createTempFile(prefix, suffix, context.cacheDir)
            file = temp
            write(temp)
            temp
        }
    } catch (e: Throwable) {
        file?.delete()
        throw e
    }
}

/** Camera and picker both use the app's private copy. File names and content URIs never leave the device. */
internal suspend fun copyPhoto(context: Context, uri: Uri): File {
    require(uri.scheme == "content")
    return temporaryPhoto(context, "photo-", ".part") { copy ->
        val available = (copy.parentFile!!.usableSpace - 12_000_000).coerceAtMost(PHOTO_LIMIT)
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("照片无法打开")
        input.use {
            copy.outputStream().use { out ->
                val bytes = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(bytes)
                    if (n < 0) break
                    total += n
                    if (total > available) throw IOException("照片过大或手机空间不足")
                    out.write(bytes, 0, n)
                }
            }
        }
        inspectPhoto(copy)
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

internal suspend fun makeComparison(context: Context, scene: Scene, real: File, text: String): File? {
    val source = AnitabiImageReference.request(scene.point.imageUrl, AnitabiImageVariant.DISPLAY) ?: return null
    val reference = loadFrame(context, source, 1440) ?: return null
    val photo = loadFrame(context, real, 2048) ?: throw IOException("无法读取实拍")
    return temporaryPhoto(context, "pair-", ".jpg") { target -> comparison(reference, photo, text, target) }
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
    val folder = requireNotNull(destination.parentFile)
    folder.mkdirs()
    if (folder.usableSpace < frame.bytes || !destination.createNewFile()) throw IOException("照片未能保存")
    try {
        file.inputStream().use { input ->
            destination.outputStream().use { out ->
                if (input.copyTo(out) != frame.bytes) throw IOException("照片复制不完整")
                out.fd.sync()
            }
        }
        return frame
    } catch (error: Throwable) {
        destination.delete()
        throw error
    }
}

/** Only the caller owns the source files. Roll back new copies if the index cannot be committed. */
private suspend fun <T : Any> JournalStore.withPhotos(
    original: File?,
    paired: File?,
    edit: (Journal, FrameFile?, FrameFile?) -> Pair<Journal, T>,
): T = withContext(Dispatchers.IO) {
    var photo: FrameFile? = null
    var comparison: FrameFile? = null
    var saved: T? = null
    try {
        photo = original?.let { retain(it) }
        comparison = paired?.let { retain(it) }
        currentCoroutineContext().ensureActive()
        val committed = update { journal ->
            val (next, entry) = edit(journal, photo, comparison)
            saved = entry
            next
        }
        if (!committed) throw IOException("记录未能写入手帳")
        checkNotNull(saved)
    } catch (error: Throwable) {
        val current = state.value
        for (file in listOfNotNull(photo, comparison)) {
            if (current.visits.none { it.photo == file || it.comparison == file } && current.notes.none { it.photo == file }) {
                media(file).delete()
            }
        }
        throw error
    }
}

internal suspend fun JournalStore.saveNote(note: JournalNote, original: File? = null): JournalNote =
    withPhotos(original, null) { book, photo, _ ->
        val previous = book.notes.find { it.id == note.id }?.photo
        require(previous == null || photo == null)
        require(note.photo == null || note.photo == previous)
        val entry = note.copy(photo = photo ?: previous)
        book.record(entry) to entry
    }

internal suspend fun JournalStore.saveVisit(visit: Visit, original: File? = null, separate: Boolean = false): Visit =
    withPhotos(original, null) { book, photo, _ ->
        val previous = book.visits.find { it.id == visit.id }
        val standalone = book.notes.find { it.id == visit.id }
        val existing = previous?.photo ?: standalone?.photo
        require(!visit.shared && previous?.shared != true && (existing == null || photo == null))
        require(visit.photo == null || visit.photo == existing)
        require(visit.comparison == null || visit.comparison == previous?.comparison)
        val attach = photo != null || standalone?.photo != null
        val entry = visit.copy(
            photo = photo ?: existing,
            comparison = previous?.comparison,
            status = if (attach && visit.status == Shooting.VISITED && visit.scene.isScene) Shooting.SHOT else visit.status,
        )
        val next = if (previous != null) book.record(entry) else book.recordAtStop(entry, separate)
        next to next.visits.first()
    }

internal suspend fun JournalStore.savePhoto(
    scene: Scene, dayId: String?, original: File, paired: File?, note: String,
    routeStop: String? = null, separate: Boolean = false,
): Visit =
    withPhotos(original, paired) { book, photo, comparison ->
        val day = dayId?.let(book::day)
        val stop = day?.stops?.find { it.scene.id == scene.id }
        val visit = Visit(
            scene, Shooting.SHOT, note = note, dayId = day?.id?.takeIf { stop != null }, stopId = stop?.id ?: routeStop,
            zone = day?.zone ?: java.time.ZoneId.systemDefault().id, photo = photo, comparison = comparison,
        )
        val next = book.recordAtStop(visit, separate)
        next to next.visits.first()
    }
