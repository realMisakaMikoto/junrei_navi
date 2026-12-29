package cn.anitabi.navigator.data.offline

import android.content.Context
import android.graphics.BitmapFactory
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.data.discovery.DiscoveryRepository
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.images.createAppImageHttpClient
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.resolveScenes
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source

private const val IMAGE_LIMIT = 8_000_000L
private const val RESERVE = 12_000_000L

internal val Context.offlineLibrary: OfflineLibrary get() = (applicationContext as AnitabiApplication).container.offlineLibrary

private fun File.reference(url: String) = File(this, "references/" + fileKey(url))

/** The normal image loader and camera can open a saved full-screen image even if its temporary cache was cleared. */
internal fun savedImages(context: Context): Interceptor {
    val directory = File(context.applicationContext.filesDir, "offline-v1")
    return Interceptor { chain ->
        val request = chain.request()
        if (request.url.host !in AnitabiImageReference.hosts) return@Interceptor chain.proceed(request)
        val url = request.url.toString()
        val disk = directory.reference(url).takeIf(File::isFile)
            ?: if (request.url.queryParameter("plan") == "h160") {
                AnitabiImageReference.request(url, AnitabiImageVariant.DISPLAY)?.let { directory.reference(it) }?.takeIf(File::isFile)
            } else null
        if (disk == null) chain.proceed(request) else Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("Saved for offline use").header("Cache-Control", "no-store")
            .body(disk.source().buffer().asResponseBody("image/*".toMediaType(), disk.length())).build()
    }
}

/** Manifests are authoritative. Shared files are removed only after the last bundle referencing them is removed. */
internal class OfflineLibrary(
    context: Context,
    private val discovery: DiscoveryRepository,
    private val root: File = File(context.applicationContext.filesDir, "offline-v1"),
) {
    private val manifests = File(root, "trips")
    private val io = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy { createAppImageHttpClient() }
    val maps = OpenMapTiles(context.applicationContext, root)
    private val mutableChecks = MutableStateFlow<List<BundleCheck>>(emptyList())
    val checks = mutableChecks.asStateFlow()
    private val localIndex = MutableStateFlow<DiscoverySnapshot?>(null)
    val fallback = localIndex.asStateFlow()
    val revision = MutableStateFlow(0)
    val activity = MutableStateFlow<DownloadStatus?>(null)
    val message = MutableStateFlow<String?>(null)
    @Volatile private var download: Job? = null

    init { checkAgain() }

    fun checkAgain() {
        io.launch { lock.withLock { refresh() } }
    }

    fun hasMaps() = checks.value.isNotEmpty() || manifests.list()?.any { it.endsWith(".json") } == true

    private fun refresh(issueId: String? = null, issue: String? = null) {
        val checks = manifests.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { manifest ->
            runCatching {
                val bundle = json.decodeFromString<OfflineBundle>(manifest.readText())
                inspect(bundle, issue.takeIf { bundle.id == issueId })
            }.getOrElse {
                message.value = "有一份离线资料无法读取，请重新准备"
                null
            }
        }
        mutableChecks.value = checks.sortedByDescending { it.bundle.updated }
        localIndex.value = offlineSnapshot(checks.map { it.bundle }) { root.reference(it).isFile }
    }

    private fun manifest(id: String): File {
        require(id.matches(Regex("[a-f0-9-]{36}")))
        return File(manifests, "$id.json")
    }

    private fun save(bundle: OfflineBundle) {
        manifest(bundle.id).replaceBytes(json.encodeToString(bundle).encodeToByteArray())
    }

    fun remove(id: String) {
        if (activity.value != null) return
        io.launch {
            lock.withLock {
                val removed = checks.value.firstOrNull { it.bundle.id == id }?.bundle ?: return@withLock
                if (!manifest(id).delete()) {
                    message.value = "暂时无法移除这份资料"
                    return@withLock
                }
                refresh()
                val keep = checks.value.map(BundleCheck::bundle)
                val paths = keep.flatMapTo(hashSetOf()) { it.resources }
                removed.resources.filterNot { it in paths }.forEach { maps.file(it).delete() }
                val images = keep.flatMapTo(hashSetOf()) { it.images }
                removed.images.filterNot { it in images }.forEach { root.reference(it).delete() }
                revision.update { it + 1 }
            }
        }
    }

    private fun inspect(bundle: OfflineBundle, issue: String?): BundleCheck {
        val tiles = bundle.resources.map(maps::file)
        val prepared = bundle.scenes.associate { scene ->
            val refs = scene.photos
            scene.id to when {
                scene.personal -> ReferenceReadiness.PLACE
                !scene.detailsLoaded -> ReferenceReadiness.DETAILS
                scene.point.imageUrl.isNullOrBlank() -> ReferenceReadiness.MISSING
                refs.firstOrNull()?.let { root.reference(it).isFile } == true -> ReferenceReadiness.READY
                refs.any { root.reference(it).isFile } -> ReferenceReadiness.SMALL
                else -> ReferenceReadiness.ERROR
            }
        }
        val size = tiles.sumOf(File::length) + bundle.images.sumOf { root.reference(it).length() } + manifest(bundle.id).length()
        return BundleCheck(bundle, tiles.count(File::isFile), tiles.size, prepared, size, issue)
    }

    fun cancel() { download?.cancel() }

    /** A single, explicitly initiated area. Serial requests keep user cancellation and the byte limit predictable. */
    fun start(original: OfflineBundle) {
        if (!activity.compareAndSet(null, DownloadStatus(original.id, "正在核对点位"))) return
        message.value = null
        download = io.launch {
            var issue: String? = null
            try {
                lock.withLock {
                    require(original.area.tiles().size <= MAP_TILE_LIMIT)
                    checkSpace(0)
                    save(original)
                    val updated = details(original)
                    save(updated)
                    refresh()
                    // A map failure must not prevent saving the reference frames and vice versa.
                    val refs = savePictures(updated)
                    refresh()
                    issue = try {
                        saveMap(updated)
                    } catch (_: FileLimit) {
                        "底图超过 50 MB，请另选较小范围"
                    } ?: refs
                }
            } catch (cancelled: CancellationException) {
                issue = "下载已暂停，已完成的部分会保留"
                throw cancelled
            } catch (_: NoSpace) {
                issue = "手机空间不足，请腾出空间后补齐"
            } catch (_: Exception) {
                issue = "下载未完成，稍后可继续补齐"
            } finally {
                withContext(NonCancellable) {
                    lock.withLock {
                        runCatching { refresh(original.id, issue) }
                        message.value = issue
                        revision.update { it + 1 }
                        activity.value = null
                    }
                }
            }
        }
    }

    private suspend fun details(bundle: OfflineBundle): OfflineBundle {
        discovery.initialize()
        val known = discovery.state.value.snapshot.resolveScenes(bundle.scenes)
        val works = known.filterNot { it.detailsLoaded }.mapNotNull { it.work?.subjectId ?: it.id.substringBefore("::").toLongOrNull() }
        works.distinct().forEach { discovery.ensureSubjectDetails(it) }
        return bundle.copy(scenes = discovery.state.value.snapshot.resolveScenes(known))
    }

    private suspend fun saveMap(bundle: OfflineBundle): String? {
        val entries = bundle.resources
        var bytes = entries.sumOf { maps.file(it).length() }
        var failed = 0
        for ((i, path) in entries.withIndex()) {
            currentCoroutineContext().ensureActive()
            activity.value = DownloadStatus(bundle.id, "街道和地名", i, entries.size, bytes)
            if (maps.file(path).isFile) continue
            checkSpace(512_000)
            try {
                bytes += maps.fetch(path, MAP_BYTE_LIMIT - bytes)
            } catch (limit: FileLimit) {
                throw limit
            } catch (_: IOException) {
                if (++failed >= 4) break
            }
        }
        return if (failed > 0) "部分街道或地名未下载，可只补缺失部分" else null
    }

    private suspend fun savePictures(bundle: OfflineBundle): String? {
        var failed = false
        for ((i, scene) in bundle.scenes.withIndex()) {
            currentCoroutineContext().ensureActive()
            activity.value = DownloadStatus(bundle.id, "巡礼资料 · ${scene.name}", i, bundle.scenes.size, sceneId = scene.id)
            for (url in scene.photos) {
                if (savePicture(url)) break
                failed = true
            }
        }
        // One small cover per work. A missing cover never blocks the stills or the street map.
        for (url in bundle.covers) savePicture(url)
        return if (failed) "部分参考图尚未备齐" else null
    }

    private suspend fun savePicture(url: String): Boolean {
        currentCoroutineContext().ensureActive()
        val file = root.reference(url)
        if (file.isFile) return true
        checkSpace(500_000)
        return try {
            val request = Request.Builder().url(url).build()
            val bytes = client.newCall(request).execute().use { answer ->
                if (!answer.isSuccessful) return false
                answer.body.byteStream().boundedBytes(IMAGE_LIMIT)
            }
            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
            if (info.outWidth <= 0 || info.outHeight <= 0) return false
            checkSpace(bytes.size.toLong())
            file.replaceBytes(bytes)
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun checkSpace(bytes: Long) {
        if (!root.exists() && !root.mkdirs() && !root.exists()) throw NoSpace()
        if (root.usableSpace < bytes + RESERVE) throw NoSpace()
    }

    private class NoSpace : Exception()
}
