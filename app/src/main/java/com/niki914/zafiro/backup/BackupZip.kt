package com.niki914.zafiro.backup

import com.niki914.zafiro.api.util.tryOrNull
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal fun writeZip(file: File, entries: List<ArchiveEntry>) {
    file.parentFile?.mkdirs()
    ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zip ->
        entries.forEach { entry ->
            check(zipPathSegments(entry.name).none { it == ".." })
            zip.putNextEntry(ZipEntry(entry.name))
            zip.write(entry.bytes)
            zip.closeEntry()
        }
    }
}

// WHY: writes one entry at a time straight to disk, so a whole archive is never assembled in memory first.
internal class StreamingZipWriter(file: File) : Closeable {
    private val zip = ZipOutputStream(BufferedOutputStream(FileOutputStream(file)))

    suspend fun entry(name: String, write: suspend (OutputStream) -> Unit) {
        check(zipPathSegments(name).none { it == ".." })
        zip.putNextEntry(ZipEntry(name))
        write(zip)
        zip.closeEntry()
    }

    suspend fun bytesEntry(name: String, bytes: ByteArray) = entry(name) { it.write(bytes) }

    override fun close() = zip.close()
}

// WHY: reads entries on demand by name; callers stream large entries instead of loading the whole archive.
internal class StreamingZipReader(file: File) : Closeable {
    private val zip = ZipFile(file)
    val names: List<String> = zip.entries().toList().map { it.name }
    val unsafe: Boolean = names.any { unsafeZipPath(it) }

    fun stream(name: String): InputStream? = zip.getEntry(name)?.let { zip.getInputStream(it) }

    fun bytes(name: String): ByteArray? = stream(name)?.use { it.readBytes() }

    fun bytesByPrefix(prefix: String): Map<String, ByteArray> =
        names.filter { it.startsWith(prefix) }.associateWith { bytes(it) ?: ByteArray(0) }

    override fun close() = zip.close()
}

private val EMPTY_BYTES = ByteArray(0)

internal fun readZip(
    file: File,
    shouldReadBytes: (String) -> Boolean = { true },
): ZipRead? {
    val zip = tryOrNull { ZipFile(file) } ?: return null
    return zip.use { opened ->
        val names = mutableListOf<String>()
        val entries = opened.entries()
        while (entries.hasMoreElements()) {
            names += entries.nextElement().name
        }
        if (names.any { unsafeZipPath(it) }) {
            return@use ZipRead.Unsafe
        }
        val bytes = LinkedHashMap<String, ByteArray>()
        names.forEach { name ->
            val entry = opened.getEntry(name) ?: return@forEach
            bytes[name] = if (shouldReadBytes(name)) {
                opened.getInputStream(entry).use { it.readBytes() }
            } else {
                EMPTY_BYTES
            }
        }
        ZipRead.Ok(bytes)
    }
}

internal sealed interface ZipRead {
    data class Ok(val entries: Map<String, ByteArray>) : ZipRead
    data object Unsafe : ZipRead
}

internal fun unsafeZipPath(name: String): Boolean {
    if (name.startsWith("/") || name.startsWith("\\")) return true
    return zipPathSegments(name).any { it == ".." }
}

private fun zipPathSegments(name: String): List<String> {
    return name.split('/', '\\')
}
