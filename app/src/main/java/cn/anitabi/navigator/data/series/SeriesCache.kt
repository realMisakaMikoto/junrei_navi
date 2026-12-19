package cn.anitabi.navigator.data.series

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface SeriesCache {
    /** Every group written last, or none when there is no file that can be read. */
    fun read(): List<SeriesGroup>

    @Throws(IOException::class)
    fun write(groups: List<SeriesGroup>)
}

/** Lives under cacheDir: the system may clear it at any time, and then works are simply asked about again. */
class FileSeriesCache(directory: File) : SeriesCache {
    private val directory = File(directory, "series")
    private val current = File(this.directory, "groups.json")
    private val pending = File(this.directory, "pending.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Contents(val format: Int, val groups: List<SeriesGroup>)

    @Synchronized
    override fun read(): List<SeriesGroup> {
        if (!current.isFile || current.length() > MAX_FILE_BYTES) return emptyList()
        val contents = try {
            json.decodeFromString(Contents.serializer(), current.readText())
        } catch (_: IOException) {
            return emptyList()
        } catch (_: IllegalArgumentException) {
            // Also what a broken or foreign document throws; the next write replaces it.
            return emptyList()
        }
        return if (contents.format == FORMAT) contents.groups.filter(::valid) else emptyList()
    }

    @Synchronized
    override fun write(groups: List<SeriesGroup>) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Series cache directory unavailable")
        FileOutputStream(pending).use { stream ->
            stream.write(json.encodeToString(Contents.serializer(), Contents(FORMAT, groups)).encodeToByteArray())
            stream.fd.sync()
        }
        Files.move(pending.toPath(), current.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun valid(group: SeriesGroup): Boolean =
        group.members.isNotEmpty() && (group.members + group.related).all { it > 0 } && group.members.containsAll(group.story) && group.checkedAtMillis > 0

    private companion object {
        /** Raised when the rules for putting a series together change, so old answers are not reused. */
        const val FORMAT = 1

        /** Far above what every work on the map would need. */
        const val MAX_FILE_BYTES = 4L * 1024 * 1024
    }
}
