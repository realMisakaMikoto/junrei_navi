package cn.anitabi.navigator.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource

/** Why an update stopped. */
enum class UpdateFailure {
    /** Neither source gave a usable release, or their integrity metadata conflicted. */
    CHECK_FAILED,

    /** The download broke off; the next attempt continues where it stopped. */
    DOWNLOAD_FAILED,

    /** The file does not match the size or SHA-256 GitHub gave. It is deleted and not fetched again by itself. */
    BROKEN_DOWNLOAD,

    /** The APK is not a newer build of this app signed with its key. It is deleted and not fetched again by itself. */
    NOT_INSTALLABLE,

    /** Not enough free storage for the APK. */
    NO_SPACE,

    /** No installer took the APK. */
    INSTALLER_UNAVAILABLE,
}

internal class UpdateException(val failure: UpdateFailure, message: String, cause: Throwable? = null) :
    Exception(message, cause)

internal fun interface DownloadProgress {
    operator fun invoke(bytes: Long)
    fun status(bytes: Long, speed: Long, switching: Boolean) = invoke(bytes)
}

internal interface ApkDownloader {
    /** The APK of [release], downloaded or finished first, matching its size and SHA-256. Throws [UpdateException]. */
    suspend fun fetch(release: AppRelease, onProgress: DownloadProgress): File

    fun accepted() = Unit

    /** The APK of [release] if it is already complete on disk and matches; never touches the network. */
    suspend fun complete(release: AppRelease): File?

    /** Deletes every downloaded or partly downloaded APK. */
    suspend fun clear()
}

/**
 * Downloads release APKs into one private folder. A broken-off download is kept as `.part` and
 * continued with a Range request next time; a finished one is renamed only after its size and
 * SHA-256 match what GitHub published.
 */
internal class UpdateDownloader(
    private val client: OkHttpClient,
    private val directory: File,
    private val mirror: OkHttpClient? = null,
    private val preferMirror: () -> Boolean = { false },
    private val remember: (Boolean) -> Unit = {},
    private val mirrorUrl: (AppVersion) -> String = ReleaseRules::mirrorUrl,
) : ApkDownloader {
    private var completedOnMirror: Boolean? = null

    override fun accepted() {
        completedOnMirror?.let(remember)
        completedOnMirror = null
    }

    override suspend fun fetch(release: AppRelease, onProgress: DownloadProgress): File {
        val report = onProgress::status
        completedOnMirror = null
        complete(release)?.let { return it }
        val first = mirror != null && preferMirror()
        suspend fun attempt(site: Boolean, monitor: Boolean): File {
            val target = if (site) release.copy(apkUrl = mirrorUrl(release.version)) else release
            val result = fetchFrom(target, if (site) requireNotNull(mirror) else client, monitor, report)
            completedOnMirror = site
            return result
        }
        try {
            return attempt(first, mirror != null)
        } catch (failure: UpdateException) {
            if (mirror == null || failure.failure == UpdateFailure.NO_SPACE) throw failure
            report(partialFile(release).length(), 0, true)
            return attempt(!first, false)
        }
    }

    override suspend fun complete(release: AppRelease): File? = withContext(Dispatchers.IO) {
        val target = apkFile(release)
        when {
            release.matches(target) -> target
            // The app was closed after the last byte and before the check: there is nothing left to download.
            release.matches(partialFile(release)) -> keep(release)
            else -> null
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        directory.listFiles()?.forEach { it.delete() }
        Unit
    }

    private suspend fun fetchFrom(
        release: AppRelease,
        transport: OkHttpClient,
        monitor: Boolean,
        report: (Long, Long, Boolean) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        if (!directory.isDirectory && !directory.mkdirs()) throw UpdateException(UpdateFailure.NO_SPACE, "No update folder")
        val partial = partialFile(release)
        // Older releases, a stale target and stray files go; only this release's partial download stays.
        directory.listFiles()?.filter { it.name != partial.name }?.forEach { it.delete() }
        val resumeFrom = partial.length().takeIf { partial.isFile && it in 1 until release.sizeBytes } ?: 0L
        try {
            download(release, partial, resumeFrom, transport, monitor, report)
        } catch (failure: UpdateException) {
            // What had arrived earlier may be damaged, or be from an APK that was replaced under this
            // version. Only a download in one go says something about the release itself.
            if (resumeFrom == 0L || failure.failure != UpdateFailure.BROKEN_DOWNLOAD) throw failure
            download(release, partial, 0L, transport, monitor, report)
        }
        keep(release) ?: throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download not kept")
    }

    /** Fills [partial] from byte [resumeFrom] on, and deletes it when it is not what GitHub published. */
    private suspend fun download(
        release: AppRelease,
        partial: File,
        resumeFrom: Long,
        transport: OkHttpClient,
        monitor: Boolean,
        report: (Long, Long, Boolean) -> Unit,
    ) = coroutineScope {
        if (resumeFrom == 0L) partial.delete()
        if (!hasRoomFor(release.sizeBytes - resumeFrom + SPACE_MARGIN_BYTES)) {
            throw UpdateException(UpdateFailure.NO_SPACE, "Not enough free storage")
        }
        val request = Request.Builder().url(release.apkUrl)
            .apply { if (resumeFrom > 0) header("Range", "bytes=$resumeFrom-") }
            .build()
        val call = transport.newCall(request)
        val meter = TransferMeter(System.nanoTime())
        val watchdog = launch {
            while (true) {
                delay(250)
                if (meter.stalled(System.nanoTime(), monitor)) {
                    call.cancel()
                    break
                }
            }
        }
        try {
            call.await().use {
                val start = startOffset(it, resumeFrom, release.sizeBytes, partial)
                var last = 0L
                write(this, it.body.source(), partial, start, release.sizeBytes) { bytes ->
                    val now = System.nanoTime()
                    val speed = meter.received(now, bytes - start)
                    if (now - last >= 300_000_000L || last == 0L || bytes == release.sizeBytes) {
                        report(bytes, speed, false)
                        last = now
                    }
                }
            }
        } catch (failure: IOException) {
            throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Transfer failed", failure)
        } finally {
            watchdog.cancel()
        }
        if (partial.length() != release.sizeBytes) throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download broke off")
        if (!release.matches(partial)) {
            partial.delete()
            throw UpdateException(UpdateFailure.BROKEN_DOWNLOAD, "SHA-256 differs from GitHub's")
        }
    }

    private fun apkFile(release: AppRelease) = File(directory, ReleaseRules.apkName(release.version))

    private fun partialFile(release: AppRelease) = File(
        directory, "${ReleaseRules.apkName(release.version)}.${release.sizeBytes}.${release.sha256}.part",
    )

    private fun AppRelease.matches(file: File) = file.isFile && file.length() == sizeBytes && sha256(file) == sha256

    /** Gives the checked download its final name. */
    private fun keep(release: AppRelease): File? {
        val target = apkFile(release)
        target.delete()
        return target.takeIf { partialFile(release).renameTo(it) }
    }

    // Lint suggests StorageManager.allocateBytes, which may clear other apps' caches to make room. A
    // plain check keeps this class off Android APIs; when it says no, Settings asks for free space.
    @Suppress("UsableSpace")
    private fun hasRoomFor(bytes: Long) = directory.usableSpace >= bytes

    /** Where the response's bytes go in the file; a range that does not fit starts over next time. */
    private fun startOffset(response: Response, resumeFrom: Long, size: Long, partial: File): Long = when {
        response.code == HTTP_OK -> 0L
        response.code == HTTP_PARTIAL && resumeFrom > 0 && rangeStart(response, size) == resumeFrom -> resumeFrom
        else -> {
            if (response.code == HTTP_PARTIAL || response.code == HTTP_RANGE_NOT_SATISFIABLE) partial.delete()
            throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download answered ${response.code}")
        }
    }

    private fun write(
        scope: CoroutineScope,
        source: BufferedSource,
        partial: File,
        start: Long,
        size: Long,
        onProgress: (Long) -> Unit,
    ) {
        var written = start
        try {
            FileOutputStream(partial, start > 0).use { output ->
                val buffer = ByteArray(BUFFER_BYTES)
                val input = source.inputStream()
                while (true) {
                    scope.ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (written + read > size) {
                        output.close()
                        partial.delete()
                        throw UpdateException(UpdateFailure.BROKEN_DOWNLOAD, "Longer than GitHub said")
                    }
                    output.write(buffer, 0, read)
                    written += read
                    onProgress(written)
                }
            }
        } catch (failure: IOException) {
            throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download broke off", failure)
        }
    }

    private companion object {
        const val SPACE_MARGIN_BYTES = 32L shl 20
        const val BUFFER_BYTES = 64 * 1024
        const val HTTP_OK = 200
        const val HTTP_PARTIAL = 206
        const val HTTP_RANGE_NOT_SATISFIABLE = 416
        val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""")

        /** The first byte of a Content-Range that runs to the end of a file of [size] bytes. */
        fun rangeStart(response: Response, size: Long): Long? {
            val match = CONTENT_RANGE.matchEntire(response.header("Content-Range") ?: return null) ?: return null
            val (first, last, total) = match.destructured
            return first.toLongOrNull()?.takeIf { last.toLongOrNull() == size - 1 && total.toLongOrNull() == size }
        }
    }
}

/** Lowercase hex SHA-256 of the file's bytes. */
internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHex()
}

internal fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

/** Each attempt counts only bytes received on that line, excluding the resumed prefix. */
internal class TransferMeter(start: Long) {
    private var lastByte = start
    private var lastSample = start
    private var sampleBytes = 0L
    private var total = 0L
    private var speed = 0L
    private val samples = ArrayDeque<Pair<Long, Long>>().apply { add(start to 0L) }

    @Synchronized
    fun received(now: Long, bytes: Long): Long {
        lastByte = now
        total = bytes
        if (now - lastSample >= 500_000_000L) {
            speed = (total - sampleBytes) * SECOND / (now - lastSample)
            sampleBytes = total
            lastSample = now
        }
        return speed
    }

    @Synchronized
    fun stalled(now: Long, checkSpeed: Boolean): Boolean {
        if (now - lastByte >= 5 * SECOND) return true
        if (!checkSpeed) return false
        samples.addLast(now to total)
        while (samples.size > 1 && now - samples[1].first >= 10 * SECOND) samples.removeFirst()
        val (time, bytes) = samples.first()
        return now - time >= 10 * SECOND && (total - bytes) * SECOND < 300_000L * (now - time)
    }

    private companion object { const val SECOND = 1_000_000_000L }
}
