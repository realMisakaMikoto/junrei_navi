package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.data.offline.boundedBytes
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.*

private const val MANIFEST = "journal.json"
private const val MAX_MANIFEST = 24_000_000L
private val dataJson = Json { encodeDefaults = true; ignoreUnknownKeys = false }

internal fun Transfer.manifest(): ByteArray = dataJson.encodeToString(this).encodeToByteArray()
    .also { require(it.size <= MAX_MANIFEST) }

internal fun Transfer.writeArchive(output: OutputStream, source: (FrameFile) -> File) {
    validate()
    ZipOutputStream(output.buffered()).use { zip ->
        zip.setLevel(1)
        zip.putNextEntry(ZipEntry(MANIFEST))
        zip.write(manifest())
        zip.closeEntry()
        for (ref in files) {
            val photo = source(ref)
            require(photo.isFile && photo.length() == ref.bytes)
            zip.putNextEntry(ZipEntry("photos/" + ref.name))
            photo.inputStream().use { require(it.copyTo(zip) == ref.bytes) }
            zip.closeEntry()
        }
    }
}

/** Require the manifest first. Archive entry names are never used as unchecked filesystem paths. */
internal fun readArchive(
    input: InputStream,
    folder: File,
    expected: FileKind,
    checkActive: () -> Unit = {},
    verify: (File) -> Unit,
): Transfer {
    require(folder.isDirectory && folder.list()?.isEmpty() == true)
    ZipInputStream(input.buffered()).use { zip ->
        require(zip.nextEntry?.name == MANIFEST)
        val payload = dataJson.decodeFromString<Transfer>(zip.boundedBytes(MAX_MANIFEST).decodeToString())
        require(payload.kind == expected)
        payload.validate()
        val wanted = payload.files.associateBy { "photos/" + it.name }.toMutableMap()
        require(payload.size <= (folder.usableSpace - 20_000_000L).coerceAtLeast(0))
        val block = ByteArray(64 * 1024)
        while (true) {
            val item = zip.nextEntry ?: break
            val photo = requireNotNull(wanted.remove(item.name))
            val copy = File(folder, photo.name)
            require(copy.createNewFile())
            var bytes = 0L
            copy.outputStream().use { out ->
                while (true) {
                    checkActive()
                    val n = zip.read(block)
                    if (n < 0) break
                    bytes += n
                    require(bytes <= photo.bytes)
                    out.write(block, 0, n)
                }
            }
            require(bytes == photo.bytes)
            verify(copy)
        }
        require(wanted.isEmpty()) { "文件中缺少 ${wanted.size} 张照片" }
        return payload
    }
}

internal fun Journal.footprintGeoJson(): String = buildJsonObject {
    put("type", "FeatureCollection")
    put("features", buildJsonArray {
        for (visit in footprints()) addJsonObject {
            put("type", "Feature")
            putJsonObject("geometry") {
                put("type", "Point")
                put("coordinates", buildJsonArray { visit.scene.point.coordinate.toGeoJsonPosition().forEach { add(it) } })
            }
            putJsonObject("properties") {
                put("name", visit.scene.name)
                put("work", visit.scene.workName)
                put("date", visit.date.toString())
                put("status", visit.status.label)
            }
        }
    })
}.toString()
