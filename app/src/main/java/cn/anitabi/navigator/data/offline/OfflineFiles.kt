package cn.anitabi.navigator.data.offline

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Only fully written downloads are ever visible to the map, the camera and the backup writer. */
internal fun File.replaceBytes(bytes: ByteArray) {
    val dir = requireNotNull(parentFile)
    if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建保存目录")
    val temp = File.createTempFile("write-", ".part", dir)
    try {
        temp.outputStream().use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

internal class FileLimit : IOException("超出单包大小")

internal fun InputStream.boundedBytes(limit: Long): ByteArray {
    val result = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        if (result.size().toLong() + read > limit) throw FileLimit()
        result.write(buffer, 0, read)
    }
    return result.toByteArray()
}

internal fun fileKey(source: String): String = MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
