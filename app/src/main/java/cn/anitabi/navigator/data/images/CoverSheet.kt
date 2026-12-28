package cn.anitabi.navigator.data.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import cn.anitabi.navigator.createAppUserAgentInterceptor
import cn.anitabi.navigator.update.await
import coil3.disk.DiskCache
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import okio.buffer

private const val ORIGIN = "https://www.anitabi.cn"
private const val INDEX = "/d/bangumi-icons.json"
private const val KEY = "anitabi-cover-sheet-1"
private const val TILE = 60
private const val COLUMNS = 20
private const val MAX_INDEX = 32_768L
private const val MAX_SHEET = 1_500_000L
private const val RETRY_DELAY = 600_000L
private const val DAY = 86_400_000L
private val indexJson = Json { ignoreUnknownKeys = true }
private val sourcePath = Regex("""/d/bangumi-icons[.]webp[?]v=[a-zA-Z0-9_-]{1,32}""")
private val coverUrl = Regex("""https://image[.]anitabi[.]cn/bangumi/([1-9][0-9]*)[.]jpg[?]plan=h160""")

@Serializable
internal data class CoverIndex(val src: String, val ids: List<Long>) {
    val valid: Boolean get() = sourcePath.matches(src) && ids.size in 1..600 && ids.all { it > 0 } && ids.toSet().size == ids.size
}

/** Small circular icons only. Never substitute these for an uploaded photo, a changed URL or a full cover. */
internal class CoverSheet private constructor(private val sheet: Bitmap, ids: List<Long>) {
    private val positions = ids.withIndex().associate { it.value to it.index }
    private val icons = LruCache<Int, Bitmap>(96)

    fun icon(thumbnail: String): Bitmap? {
        val id = coverUrl.matchEntire(thumbnail)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val i = positions[id] ?: return null
        return icons.get(i) ?: Bitmap.createBitmap(sheet, (i % COLUMNS) * TILE, (i / COLUMNS) * TILE, TILE, TILE)
            .also { icons.put(i, it) }
    }

    companion object {
        fun decode(index: CoverIndex, data: ByteArray): CoverSheet? {
            if (!index.valid || data.size !in 1..MAX_SHEET) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            val rows = (index.ids.size + COLUMNS - 1) / COLUMNS
            if (bounds.outMimeType != "image/webp" || bounds.outWidth != TILE * COLUMNS || bounds.outHeight != TILE * rows) return null
            return BitmapFactory.decodeByteArray(data, 0, data.size)?.let { CoverSheet(it, index.ids) }
        }
    }
}

/** Load Anitabi's versioned public icon sheet once, then reuse it across screens and launches.
 * A failed download or a new format leaves the regular per-cover path available. */
internal class CoverSheetStore(
    private val disk: () -> DiskCache,
    private val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(createAppUserAgentInterceptor())
        .followRedirects(false).followSslRedirects(false).callTimeout(15, TimeUnit.SECONDS).build(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(val time: Long, val index: CoverIndex, val sheet: CoverSheet, val bytes: ByteArray)
    private val loading = Mutex()
    private var lastFailure: Long? = null

    fun sheets(allowDownload: Boolean) = flow {
        loading.withLock {
            val cached = read()
            if (cached != null) emit(cached.sheet)
            if (!allowDownload || cached != null && now() - cached.time in 0 until DAY) return@flow
            if (lastFailure?.let { now() - it in 0 until RETRY_DELAY } == true) return@flow
            val updated = download(cached)
            currentCoroutineContext().ensureActive()
            if (updated == null) {
                lastFailure = now()
                return@flow
            }
            lastFailure = null
            try { write(updated) } catch (_: IOException) { /* Still usable in memory. */ }
            if (updated.sheet !== cached?.sheet) emit(updated.sheet)
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun download(cached: Entry?): Entry? {
        try {
            val index = indexJson.decodeFromString<CoverIndex>(get(INDEX, MAX_INDEX).decodeToString())
            if (!index.valid) return null
            currentCoroutineContext().ensureActive()
            if (cached?.index == index) return cached.copy(time = now())
            val bytes = get(index.src, MAX_SHEET)
            return CoverSheet.decode(index, bytes)?.let { Entry(now(), index, it, bytes) }
        } catch (_: IOException) { return null }
        catch (_: IllegalArgumentException) { return null }
    }

    private suspend fun get(path: String, max: Long): ByteArray {
        require(path == INDEX || sourcePath.matches(path))
        return client.newCall(Request.Builder().url(ORIGIN + path).build()).await().use { response ->
            if (!response.isSuccessful || response.body.contentLength() > max) throw IOException("Icon sheet unavailable")
            response.body.source().bounded(max)
        }
    }

    private fun BufferedSource.bounded(max: Long): ByteArray {
        if (request(max + 1)) throw IOException("Icon sheet too large")
        return readByteArray()
    }

    private fun read(): Entry? = try {
        val cache = disk()
        cache.openSnapshot(KEY)?.use { file ->
            val (timestamp, index) = cache.fileSystem.source(file.metadata).buffer().use {
                it.readLong() to indexJson.decodeFromString<CoverIndex>(it.bounded(MAX_INDEX).decodeToString())
            }
            val bytes = cache.fileSystem.source(file.data).buffer().use { it.bounded(MAX_SHEET) }
            CoverSheet.decode(index, bytes)?.let { Entry(timestamp, index, it, bytes) }
        }
    } catch (_: IOException) { null }
    catch (_: IllegalArgumentException) { null }

    private fun write(entry: Entry) {
        val cache = disk()
        val edit = cache.openEditor(KEY) ?: return
        try {
            cache.fileSystem.sink(edit.metadata).buffer().use {
                it.writeLong(entry.time).writeUtf8(Json.encodeToString(CoverIndex.serializer(), entry.index))
            }
            cache.fileSystem.sink(edit.data).buffer().use { it.write(entry.bytes) }
            edit.commit()
        } catch (e: IOException) {
            runCatching { edit.abort() }
            throw e
        }
    }
}
