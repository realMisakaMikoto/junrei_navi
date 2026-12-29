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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    transfer.validate()
    fun missingPhoto(ref: FrameFile): Boolean {
        val file = journal.media(ref)
        return file.length() != ref.bytes || runCatching { inspectPhoto(file) }.isFailure
    }
    val missing = buildList {
        for (visit in book.visits) for (ref in visit.files) {
            if (missingPhoto(ref)) add("${visit.date} · ${visit.scene.name} · " + if (ref == visit.photo) "原图" else "对比图")
        }
        for (note in book.notes) if (note.photo != null && missingPhoto(note.photo)) add("${note.date} · 旅途随拍")
    }
    BackupCheck(transfer, missing, trips.unreadable, draft.problem?.name?.let { it != "MISSING" } ?: false,
        transfer.size + transfer.manifest().size)
}

internal suspend fun writeCompanion(context: Context, store: JournalStore, transfer: Transfer, output: OutputStream) {
    require(transfer.kind == FileKind.COMPANION)
    transfer.validate()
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

    suspend fun applyTo(journal: JournalStore, tours: TourRepository) {
        val caller = currentCoroutineContext()
        // Even when cancelled before dispatch, enter the cleanup scope for the staged files.
        withContext(Dispatchers.IO + NonCancellable) { install(journal, tours) { caller.ensureActive() } }
    }

    private suspend fun install(journal: JournalStore, tours: TourRepository, checkActive: () -> Unit) {
        val placed = mutableListOf<File>()
        try {
            val media = payload.mediaCopies()
            val updated = payload.rekeyed(media)
            for (file in payload.files) {
                checkActive()
                val original = File(folder, file.name)
                val into = journal.media(media.getValue(file.name))
                into.parentFile?.mkdirs()
                check(original.length() == file.bytes && !into.exists())
                Files.move(original.toPath(), into.toPath(), StandardCopyOption.ATOMIC_MOVE)
                placed += into
            }
            checkActive()
            // Once this transaction starts, the route copies and the index must finish together.
            tours.restoreCopies(updated.routes.map { it.trip to it.savedAt }) {
                journal.update { current -> current.plusCopy(updated) }
            }
        } catch (e: Throwable) {
            placed.forEach { it.delete() }
            throw e
        } finally {
            discard()
        }
    }
}

internal suspend fun readIncoming(context: Context, uri: Uri, backup: Boolean): Incoming {
    require(uri.scheme == "content")
    var staged: File? = null
    try {
        return withContext(Dispatchers.IO) {
            val folder = Files.createTempDirectory(context.cacheDir.toPath(), "receiving-").toFile()
            staged = folder
            val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("无法打开文件")
            val kind = if (backup) FileKind.BACKUP else FileKind.COMPANION
            val job = currentCoroutineContext()
            Incoming(folder, readArchive(stream, folder, kind, { job.ensureActive() }) { inspectPhoto(it) })
        }
    } catch (failure: Throwable) {
        withContext(Dispatchers.IO + NonCancellable) { staged?.deleteRecursively() }
        throw failure
    }
}
