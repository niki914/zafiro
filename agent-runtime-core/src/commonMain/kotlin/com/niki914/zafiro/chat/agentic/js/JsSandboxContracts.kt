package com.niki914.zafiro.chat.agentic.js

data class JsSandboxPaths(
    val workspaceDir: String,
    val sandboxRootDir: String,
    val cacheRootDir: String,
    val toolOutputDir: String,
    val skillsDir: String,
    val logsDir: String,
    val dataDir: String,
) {
    val allowedRoots: List<String>
        get() = listOf(sandboxRootDir, cacheRootDir).distinct()
}

data class JsFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMs: Long,
)

data class JsFileStat(
    val path: String,
    val exists: Boolean,
    val isDirectory: Boolean,
    val isFile: Boolean,
    val size: Long,
    val modifiedMs: Long,
)

interface JsSandboxFileSystem {
    fun canonicalize(path: String): String
    fun exists(path: String): Boolean
    fun stat(path: String): JsFileStat
    fun list(dirPath: String): List<JsFileEntry>
    fun readBytes(path: String): ByteArray
    fun writeBytes(path: String, bytes: ByteArray)
    fun appendBytes(path: String, bytes: ByteArray)
    fun mkdirs(path: String)
    fun delete(path: String, recursive: Boolean)
    fun move(src: String, dst: String)
    fun copy(src: String, dst: String)
}
