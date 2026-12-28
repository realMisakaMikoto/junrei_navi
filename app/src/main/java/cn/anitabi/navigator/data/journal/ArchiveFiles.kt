package cn.anitabi.navigator.data.journal

import android.content.Context
import android.net.Uri
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.data.repository.TourRepository
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal data class BackupCheck(
    val transfer: Transfer,
    val missing: List<String>,
    val unreadableTrips: Int,
    val skippedDraft: Boolean,
    val bytes: Long,
) {
    val ok get() = missing.isEmpty() && unreadableTrips == 0 && !skippedDraft
}

internal suspend fun AppContainer.checkBackup(book: Journal): BackupCheck = withContext(Dispatchers.IO) {
    val trips = tourRepository.getSavedTrips()
    val draft = plannerDraftRepository.awaitLoaded()
    val transfer = Transfer(FileKind.BACKUP, book,
        trips.records.map { RouteCopy(it.tour.storedTour, it.savedAtEpochMillis) }, draft.draft)
    val missing = book.visits.flatMap { visit ->
        visit.files.mapNotNull { ref ->
            val file = journal.media(ref)
            val present = file.length() == ref.bytes && runCatching { inspectPhoto(file) }.isSuccess
            if (present) null else "${visit.date} · ${visit.scene.name} · " + if (ref == visit.photo) "原图" else "对比图"
        }
    }
    BackupCheck(transfer, missing, trips.unreadable, draft.problem?.name?.let { it != "MISSING" } ?: false,
        transfer.size + transfer.manifest().size)
}

internal suspend fun writeCompanion(context: Context, store: JournalStore, transfer: Transfer, output: OutputStream) {
    require(transfer.kind == FileKind.COMPANION)
    val temp = Files.createTempDirectory(context.cacheDir.toPath(), "sending-").toFile()
    try {
        val media = mutableMapOf<String, FrameFile>()
        for (ref in transfer.files) {
            val source = store.media(ref)
            require(source.isFile && source.length() == ref.bytes)
            val image = loadFrame(context, source, 3072) ?: throw IOException("照片打不开")
            val copy = File(temp, newId() + ".jpg")
            copy.outputStream().use { savePixels(image, it) }
            media[ref.name] = FrameFile(copy.name, copy.length())
        }
        val safe = transfer.copy(journal = transfer.journal.copy(visits = transfer.journal.visits.map { visit ->
            visit.copy(photo = visit.photo?.let { media.getValue(it.name) }, comparison = visit.comparison?.let { media.getValue(it.name) })
        }))
        safe.writeArchive(output) { File(temp, it.name) }
    } finally {
        temp.deleteRecursively()
    }
}

internal class Incoming(private val folder: File, val payload: Transfer) {
    fun discard() { folder.deleteRecursively() }

    suspend fun applyTo(journal: JournalStore, tours: TourRepository) = withContext(Dispatchers.IO + NonCancellable) {
        val updated = payload.rekeyed()
        val placed = mutableListOf<File>()
        try {
            val files = updated.files
            require(payload.files.size == files.size)
            for ((index, file) in payload.files.withIndex()) {
                val original = File(folder, file.name)
                val into = journal.media(files[index])
                into.parentFile?.mkdirs()
                check(original.length() == file.bytes && !into.exists())
                Files.move(original.toPath(), into.toPath(), StandardCopyOption.ATOMIC_MOVE)
                placed += into
            }
            tours.restoreCopies(updated.routes.map { it.trip to it.savedAt }) {
                journal.update { current -> current.plusCopy(updated) }
            }
        } catch (e: Exception) {
            placed.forEach { it.delete() }
            throw e
        } finally {
            discard()
        }
    }
}

internal suspend fun readIncoming(context: Context, uri: Uri, backup: Boolean): Incoming = withContext(Dispatchers.IO) {
    require(uri.scheme == "content")
    val folder = Files.createTempDirectory(context.cacheDir.toPath(), "receiving-").toFile()
    try {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("无法打开文件")
        val payload = readArchive(stream, folder, if (backup) FileKind.BACKUP else FileKind.COMPANION) { inspectPhoto(it) }
        Incoming(folder, payload)
    } catch (failure: Throwable) {
        folder.deleteRecursively()
        throw failure
    }
}
