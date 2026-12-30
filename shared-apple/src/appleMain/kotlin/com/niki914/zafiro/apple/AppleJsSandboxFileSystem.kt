package com.niki914.zafiro.apple

import com.niki914.zafiro.chat.agentic.js.JsFileEntry
import com.niki914.zafiro.chat.agentic.js.JsFileStat
import com.niki914.zafiro.chat.agentic.js.JsSandboxFileSystem
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.free
import platform.posix.fwrite
import platform.posix.memcpy
import platform.posix.realpath

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class AppleJsSandboxFileSystem : JsSandboxFileSystem {

    private val fileManager = NSFileManager.defaultManager

    override fun canonicalize(path: String): String {
        val raw = path.trim()
        if (raw.isEmpty()) return "/"
        posixRealpath(raw)?.let { return normalizeTrailingSlash(it) }

        var resolvedBase = if (raw.startsWith("/")) "/" else (posixRealpath(".") ?: "/")
        val unresolvedTail = ArrayList<String>()

        for (segment in raw.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> {
                    if (unresolvedTail.isNotEmpty()) {
                        unresolvedTail.removeAt(unresolvedTail.lastIndex)
                    } else if (resolvedBase != "/") {
                        val parent = resolvedBase.substringBeforeLast('/', "")
                        resolvedBase = parent.ifEmpty { "/" }
                    }
                }
                unresolvedTail.isNotEmpty() -> {
                    unresolvedTail.add(segment)
                }
                else -> {
                    val candidate = joinPath(resolvedBase, segment)
                    val real = posixRealpath(candidate)
                    if (real != null) {
                        resolvedBase = normalizeTrailingSlash(real)
                    } else {
                        unresolvedTail.add(segment)
                    }
                }
            }
        }

        var result = resolvedBase
        for (segment in unresolvedTail) {
            result = joinPath(result, segment)
        }
        return normalizeTrailingSlash(result)
    }

    override fun exists(path: String): Boolean = fileManager.fileExistsAtPath(path)

    override fun stat(path: String): JsFileStat {
        val resolved = posixRealpath(path) ?: return JsFileStat(
            path = path,
            exists = false,
            isDirectory = false,
            isFile = false,
            size = 0L,
            modifiedMs = 0L,
        )
        val attrs = fileManager.attributesOfItemAtPath(resolved, null) ?: return JsFileStat(
            path = path,
            exists = false,
            isDirectory = false,
            isFile = false,
            size = 0L,
            modifiedMs = 0L,
        )
        val fileType = attrs[NSFileType] as? String
        val isDirectory = fileType == NSFileTypeDirectory
        val isFile = fileType == NSFileTypeRegular
        val size = if (isDirectory) 0L else ((attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L)
        val modifiedMs = (attrs[NSFileModificationDate] as? NSDate)
            ?.timeIntervalSince1970
            ?.let { (it * 1000.0).toLong() }
            ?: 0L
        return JsFileStat(
            path = path,
            exists = true,
            isDirectory = isDirectory,
            isFile = isFile,
            size = size,
            modifiedMs = modifiedMs,
        )
    }

    override fun list(dirPath: String): List<JsFileEntry> {
        val info = stat(dirPath)
        if (!info.exists || !info.isDirectory) {
            throw IllegalArgumentException("Not a directory: $dirPath")
        }
        val names = memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            val entries = fileManager.contentsOfDirectoryAtPath(dirPath, err.ptr)
                ?: throw IllegalStateException(
                    err.value?.localizedDescription ?: "Failed to list directory: $dirPath"
                )
            entries.mapNotNull { it as? String }.sorted()
        }
        return names.map { name ->
            val childPath = joinPath(dirPath, name)
            val childStat = stat(childPath)
            JsFileEntry(
                name = name,
                path = childPath,
                isDirectory = childStat.isDirectory,
                size = childStat.size,
                modifiedMs = childStat.modifiedMs,
            )
        }
    }

    override fun readBytes(path: String): ByteArray {
        val info = stat(path)
        if (!info.exists) {
            throw IllegalArgumentException("File not found: $path")
        }
        if (info.isDirectory) {
            throw IllegalArgumentException("Path is a directory: $path")
        }
        val data = NSData.dataWithContentsOfFile(path)
            ?: throw IllegalStateException("Failed to read file: $path")
        val lengthLong = data.length.toLong()
        if (lengthLong < 0L || lengthLong > Int.MAX_VALUE.toLong()) {
            throw IllegalStateException("File too large to read into memory: $path")
        }
        val length = lengthLong.toInt()
        if (length == 0) return ByteArray(0)
        val src = data.bytes ?: throw IllegalStateException("Failed to read bytes from: $path")
        val bytes = ByteArray(length)
        bytes.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, data.length)
        }
        return bytes
    }

    override fun writeBytes(path: String, bytes: ByteArray) {
        ensureParentDir(path)
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.convert())
            }
        }
        if (!data.writeToFile(path, atomically = true)) {
            throw IllegalStateException("Failed to write file: $path")
        }
    }

    override fun appendBytes(path: String, bytes: ByteArray) {
        ensureParentDir(path)
        if (!fileManager.fileExistsAtPath(path)) {
            writeBytes(path, bytes)
            return
        }
        if (bytes.isEmpty()) return
        val fp = fopen(path, "ab")
            ?: throw IllegalStateException("Failed to open file for append: $path")
        try {
            val written = bytes.usePinned { pinned ->
                fwrite(pinned.addressOf(0), 1uL, bytes.size.convert(), fp)
            }
            if (written.toLong() != bytes.size.toLong()) {
                throw IllegalStateException("Incomplete append write to: $path")
            }
        } finally {
            fclose(fp)
        }
    }

    override fun mkdirs(path: String) {
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            if (!fileManager.createDirectoryAtPath(path, true, null, err.ptr)) {
                throw IllegalStateException(
                    err.value?.localizedDescription ?: "Failed to create directory: $path"
                )
            }
        }
    }

    override fun delete(path: String, recursive: Boolean) {
        val attrs = fileManager.attributesOfItemAtPath(path, null)
            ?: throw IllegalArgumentException("Path does not exist: $path")
        val isDir = attrs[NSFileType] as? String == NSFileTypeDirectory
        if (isDir && !recursive) {
            val children = fileManager.contentsOfDirectoryAtPath(path, null)
            if (!children.isNullOrEmpty()) {
                throw IllegalStateException("Directory is not empty: $path")
            }
        }
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            if (!fileManager.removeItemAtPath(path, err.ptr)) {
                throw IllegalStateException(
                    err.value?.localizedDescription ?: "Failed to delete: $path"
                )
            }
        }
    }

    override fun move(src: String, dst: String) {
        if (!fileManager.fileExistsAtPath(src)) {
            throw IllegalArgumentException("Source does not exist: $src")
        }
        if (canonicalize(src) == canonicalize(dst)) return
        ensureParentDir(dst)
        if (fileManager.fileExistsAtPath(dst)) {
            delete(dst, recursive = true)
        }
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            if (!fileManager.moveItemAtPath(src, dst, err.ptr)) {
                throw IllegalStateException(
                    err.value?.localizedDescription ?: "Failed to move $src to $dst"
                )
            }
        }
    }

    override fun copy(src: String, dst: String) {
        if (!fileManager.fileExistsAtPath(src)) {
            throw IllegalArgumentException("Source does not exist: $src")
        }
        if (canonicalize(src) == canonicalize(dst)) return
        ensureParentDir(dst)
        if (fileManager.fileExistsAtPath(dst)) {
            delete(dst, recursive = true)
        }
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            if (!fileManager.copyItemAtPath(src, dst, err.ptr)) {
                throw IllegalStateException(
                    err.value?.localizedDescription ?: "Failed to copy $src to $dst"
                )
            }
        }
    }

    private fun ensureParentDir(path: String) {
        val parent = path.trimEnd('/').substringBeforeLast('/', "")
        if (parent.isNotEmpty() && !fileManager.fileExistsAtPath(parent)) {
            mkdirs(parent)
        }
    }

    private fun posixRealpath(path: String): String? {
        val resolved = realpath(path, null) ?: return null
        return try {
            resolved.toKString()
        } finally {
            free(resolved)
        }
    }

    private fun joinPath(base: String, child: String): String =
        if (base == "/") "/$child" else "${base.trimEnd('/')}/$child"

    private fun normalizeTrailingSlash(path: String): String =
        if (path == "/") "/" else path.trimEnd('/')
}
