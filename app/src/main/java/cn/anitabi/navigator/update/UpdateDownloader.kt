package cn.anitabi.navigator.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource

/** Why an update stopped. */
enum class UpdateFailure {
    /** GitHub could not be reached or answered with an error. */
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

internal interface ApkDownloader {
    /** The APK of [release], downloaded or finished first, matching its size and SHA-256. Throws [UpdateException]. */
    suspend fun fetch(release: AppRelease, onProgress: (downloadedBytes: Long) -> Unit): File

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
internal class UpdateDownloader(private val client: OkHttpClient, private val directory: File) : ApkDownloader {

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

    override suspend fun fetch(release: AppRelease, onProgress: (Long) -> Unit): File = withContext(Dispatchers.IO) {
        complete(release)?.let { return@withContext it }
        if (!directory.isDirectory && !directory.mkdirs()) throw UpdateException(UpdateFailure.NO_SPACE, "No update folder")
        val partial = partialFile(release)
        // Older releases, a stale target and stray files go; only this release's partial download stays.
        directory.listFiles()?.filter { it.name != partial.name }?.forEach { it.delete() }
        val resumeFrom = partial.length().takeIf { partial.isFile && it in 1 until release.sizeBytes } ?: 0L
        try {
            download(release, partial, resumeFrom, onProgress)
        } catch (failure: UpdateException) {
            // What had arrived earlier may be damaged, or be from an APK that was replaced under this
            // version. Only a download in one go says something about the release itself.
            if (resumeFrom == 0L || failure.failure != UpdateFailure.BROKEN_DOWNLOAD) throw failure
            download(release, partial, resumeFrom = 0L, onProgress)
        }
        keep(release) ?: throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download not kept")
    }

    /** Fills [partial] from byte [resumeFrom] on, and deletes it when it is not what GitHub published. */
    private suspend fun download(
        release: AppRelease,
        partial: File,
        resumeFrom: Long,
        onProgress: (Long) -> Unit,
    ) = coroutineScope {
        if (resumeFrom == 0L) partial.delete()
        if (!hasRoomFor(release.sizeBytes - resumeFrom + SPACE_MARGIN_BYTES)) {
            throw UpdateException(UpdateFailure.NO_SPACE, "Not enough free storage")
        }
        val request = Request.Builder().url(release.apkUrl)
            .apply { if (resumeFrom > 0) header("Range", "bytes=$resumeFrom-") }
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (failure: IOException) {
            throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download did not start", failure)
        }
        response.use {
            val start = startOffset(it, resumeFrom, release.sizeBytes, partial)
            write(this, it.body.source(), partial, start, release.sizeBytes, onProgress)
        }
        if (partial.length() != release.sizeBytes) throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download broke off")
        if (!release.matches(partial)) {
            partial.delete()
            throw UpdateException(UpdateFailure.BROKEN_DOWNLOAD, "SHA-256 differs from GitHub's")
        }
    }

    private fun apkFile(release: AppRelease) = File(directory, ReleaseRules.apkName(release.version))

    private fun partialFile(release: AppRelease) = File(directory, ReleaseRules.apkName(release.version) + PARTIAL_SUFFIX)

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
        var reported = start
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
                    if (written - reported >= PROGRESS_STEP_BYTES || written == size) {
                        reported = written
                        onProgress(written)
                    }
                }
            }
        } catch (failure: IOException) {
            throw UpdateException(UpdateFailure.DOWNLOAD_FAILED, "Download broke off", failure)
        }
    }

    private companion object {
        const val PARTIAL_SUFFIX = ".part"
        const val SPACE_MARGIN_BYTES = 32L shl 20
        const val BUFFER_BYTES = 64 * 1024
        const val PROGRESS_STEP_BYTES = 512L * 1024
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
