package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.xposed.api.util.ContextProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

internal object FileOperationSupport {

    // WHY: 锁表常驻不淘汰，进程内每触及一个新文件留一把 Mutex（按文件数有界，远小于会话内文件总量级）；膨胀到成千上万文件时再加引用计数淘汰。
    private val locks = ConcurrentHashMap<String, Mutex>()

    fun defaultAnchorDir(): File? = ContextProvider.awaitIfAvailable()?.filesDir

    suspend fun ensureFileOpActive() = currentCoroutineContext().ensureActive()

    fun resolveToAnchor(path: String, anchorDir: File?): File {
        val file = File(path)
        val resolved = if (file.isAbsolute) file else File(requireNotNull(anchorDir), path)
        return resolved.canonicalFile
    }

    suspend fun <T> withFileLock(file: File, block: suspend () -> T): T {
        val mutex = locks.computeIfAbsent(file.canonicalPath) { Mutex() }
        return mutex.withLock { block() }
    }

    class BinaryFileException : Exception("File is not valid UTF-8 text.")

    // WHY: edit 按 UTF-8 文本语义工作；有损解码会静默腐蚀二进制文件，严格模式下非法序列直接拒绝。
    fun readTextStrict(file: File): String {
        val bytes = file.readBytes()
        if (bytes.any { it == 0.toByte() }) throw BinaryFileException()
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) {
            throw BinaryFileException().apply { initCause(e) }
        }
    }

    data class FileSnapshot(val lastModified: Long, val length: Long)

    fun snapshot(file: File): FileSnapshot = FileSnapshot(file.lastModified(), file.length())

    fun snapshotUnchanged(file: File, snapshot: FileSnapshot): Boolean =
        file.lastModified() == snapshot.lastModified && file.length() == snapshot.length
}

internal fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull
