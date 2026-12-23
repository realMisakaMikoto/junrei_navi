package cn.anitabi.navigator.data.discovery

import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

interface DiscoveryCache {
    fun read(): DiscoverySnapshot?
    fun write(snapshot: DiscoverySnapshot)
}

/**
 * Lives under cacheDir, independent of Room and all saved journeys. The full place list is tens of
 * megabytes of JSON, so it is streamed: a whole-document string exhausts the heap on smaller phones.
 */
@OptIn(ExperimentalSerializationApi::class)
class FileDiscoveryCache(
    directory: File,
    private val trace: DiscoveryLoadTrace = DiscoveryLoadTrace(),
) : DiscoveryCache {
    private val directory = File(directory, "discovery")
    private val current = File(this.directory, "current.json")
    private val previous = File(this.directory, "previous.json")
    private val pending = File(this.directory, "pending.json")
    private val json = Json { ignoreUnknownKeys = true }
    private var readFailure: DiscoveryLoadError? = null

    /** The current file as last known to be good, so that a write need not decode it again. */
    private var verifiedCurrent: VerifiedFile? = null

    @Synchronized
    override fun read(): DiscoverySnapshot? {
        val reading = trace.begin(DiscoveryLoadPhase.CACHE_READ)
        trace.increment(DiscoveryLoadCounter.CACHE_READ_BYTES, 0)
        readFailure = null
        // Left behind when the app was ended in the middle of a write.
        pending.delete()
        val snapshot = readFile(current) ?: readFile(previous)?.copy(endVersionVerified = false)
        val outcome = when {
            snapshot != null -> DiscoveryLoadOutcome.OBSERVED
            readFailure != null -> DiscoveryLoadOutcome.FAILED
            else -> DiscoveryLoadOutcome.EMPTY
        }
        trace.end(reading, outcome, error = if (outcome == DiscoveryLoadOutcome.FAILED) readFailure else null,
            itemCount = snapshot?.points?.size?.toLong() ?: 0)
        if (snapshot != null) trace.increment(DiscoveryLoadCounter.CACHE_READ_HIT_COUNT)
        return snapshot
    }

    @Synchronized
    override fun write(snapshot: DiscoverySnapshot) {
        val writing = trace.begin(DiscoveryLoadPhase.CACHE_WRITE)
        trace.increment(DiscoveryLoadCounter.CACHE_WRITE_COUNT)
        trace.increment(DiscoveryLoadCounter.CACHE_WRITE_BYTES, 0)
        try {
            require(valid(snapshot)) { "Invalid discovery snapshot" }
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Discovery cache directory unavailable")
            FileOutputStream(pending).use { stream ->
                json.encodeToStream(DiscoverySnapshot.serializer(), snapshot, stream)
                if (trace.enabled) trace.increment(DiscoveryLoadCounter.CACHE_WRITE_BYTES, pending.length())
                stream.fd.sync()
            }
            // Never promote a corrupted current file over the last usable generation.
            val oldVersion = verifiedCurrent?.takeIf { it.matches(current) }?.version ?: readFile(current)?.version
            if (oldVersion != null && oldVersion != snapshot.version) {
                Files.copy(current.toPath(), previous.toPath(), StandardCopyOption.REPLACE_EXISTING)
                if (trace.enabled) trace.increment(DiscoveryLoadCounter.CACHE_WRITE_BYTES, previous.length())
            }
            Files.move(
                pending.toPath(), current.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
            verifiedCurrent = VerifiedFile(current, snapshot.version)
            trace.end(writing, itemCount = snapshot.points.size.toLong())
        } catch (failure: Exception) {
            trace.end(writing, DiscoveryLoadOutcome.FAILED, when (failure) {
                is IOException, is SecurityException -> DiscoveryLoadError.STORAGE
                else -> DiscoveryLoadError.INVALID_DATA
            })
            throw failure
        } finally {
            // Half a list is as large as the space that was left, and trips and settings need that space.
            pending.delete()
        }
    }

    private fun readFile(file: File): DiscoverySnapshot? = runCatching {
        if (!file.isFile) return null
        if (file.length() > 128L * 1024 * 1024) {
            readFailure = DiscoveryLoadError.INVALID_DATA
            return null
        }
        val decoded = (if (trace.enabled) observed(file) else file.inputStream()).use {
            json.decodeFromStream(DiscoverySnapshot.serializer(), it)
        }
        decoded.takeIf(::valid)?.reconcileCompletion().also {
            if (it == null) readFailure = DiscoveryLoadError.INVALID_DATA
            else if (file == current) verifiedCurrent = VerifiedFile(file, it.version)
        }
    }.getOrElse { failure ->
        readFailure = when (failure) {
            is IOException, is SecurityException -> DiscoveryLoadError.STORAGE
            else -> DiscoveryLoadError.INVALID_DATA
        }
        null
    }

    private fun observed(file: File): InputStream = object : FilterInputStream(file.inputStream()) {
        override fun read(): Int = `in`.read().also {
            if (it >= 0) trace.increment(DiscoveryLoadCounter.CACHE_READ_BYTES)
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int = `in`.read(bytes, offset, length).also {
            if (it > 0) trace.increment(DiscoveryLoadCounter.CACHE_READ_BYTES, it.toLong())
        }
    }

    private fun valid(snapshot: DiscoverySnapshot): Boolean {
        if (snapshot.pageSize <= 0 || snapshot.subjects.isEmpty() || snapshot.modified <= 0) return false
        if (!snapshot.version.startsWith("${snapshot.modified}:")) return false
        val subjectIds = snapshot.subjects.map { it.id }.toSet()
        if (subjectIds.size != snapshot.subjects.size) return false
        val pointIds = snapshot.points.map { it.id }.toSet()
        if (pointIds.size != snapshot.points.size) return false
        if (snapshot.points.any { it.subjectId !in subjectIds }) return false
        if (snapshot.subjects.any { subject -> subject.pointIds.any { it !in pointIds || !it.startsWith("${subject.id}::") } }) return false
        if (snapshot.subjects.flatMap { it.pointIds }.toSet() != pointIds) return false
        if (!subjectIds.containsAll(snapshot.currentSubjectIds)) return false
        return snapshot.loadedPages.all { it in 0 until snapshot.pageCount }
    }

    private class VerifiedFile(file: File, val version: String) {
        private val length = file.length()
        private val modifiedAt = file.lastModified()

        fun matches(file: File): Boolean = file.length() == length && file.lastModified() == modifiedAt
    }
}
