package com.niki914.zafiro.chat.agentic.js

import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpResponse
import com.niki914.okia.transport.StreamResponse

internal fun testSandboxPaths(): JsSandboxPaths = JsSandboxPaths(
    workspaceDir = "/sandbox/Zafiro/workspace",
    sandboxRootDir = "/sandbox/Zafiro",
    cacheRootDir = "/cache/Zafiro",
    toolOutputDir = "/sandbox/Zafiro/tool_output",
    skillsDir = "/sandbox/Zafiro/skills",
    logsDir = "/sandbox/Zafiro/logs",
    dataDir = "/sandbox/Zafiro/data",
)

internal class FakeJsSandboxFileSystem(
    paths: JsSandboxPaths = testSandboxPaths(),
) : JsSandboxFileSystem {
    private val dirs = linkedSetOf<String>()
    private val files = linkedMapOf<String, ByteArray>()
    private val modified = linkedMapOf<String, Long>()
    private var clock = 1_000L

    init {
        listOf(
            paths.sandboxRootDir,
            paths.workspaceDir,
            paths.cacheRootDir,
            paths.toolOutputDir,
            paths.skillsDir,
            paths.logsDir,
            paths.dataDir,
        ).forEach { mkdirs(it) }
    }

    override fun canonicalize(path: String): String {
        val segments = ArrayDeque<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeLast()
                else -> segments.addLast(part)
            }
        }
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
    }

    override fun exists(path: String): Boolean {
        val norm = canonicalize(path)
        return norm in dirs || norm in files
    }

    override fun stat(path: String): JsFileStat {
        val norm = canonicalize(path)
        return when {
            norm in dirs -> JsFileStat(
                path = norm,
                exists = true,
                isDirectory = true,
                isFile = false,
                size = 0L,
                modifiedMs = modified[norm] ?: 0L,
            )

            norm in files -> JsFileStat(
                path = norm,
                exists = true,
                isDirectory = false,
                isFile = true,
                size = files.getValue(norm).size.toLong(),
                modifiedMs = modified[norm] ?: 0L,
            )

            else -> JsFileStat(
                path = norm,
                exists = false,
                isDirectory = false,
                isFile = false,
                size = 0L,
                modifiedMs = 0L,
            )
        }
    }

    override fun list(dirPath: String): List<JsFileEntry> {
        val norm = canonicalize(dirPath)
        if (norm !in dirs) throw IllegalArgumentException("Not a directory: $norm")
        val prefix = if (norm == "/") "/" else "$norm/"
        val result = mutableListOf<JsFileEntry>()
        for (dir in dirs) {
            if (dir != norm && dir.startsWith(prefix)) {
                val remainder = dir.removePrefix(prefix)
                if ('/' !in remainder) {
                    result.add(
                        JsFileEntry(
                            name = remainder,
                            path = dir,
                            isDirectory = true,
                            size = 0L,
                            modifiedMs = modified[dir] ?: 0L,
                        ),
                    )
                }
            }
        }
        for ((filePath, bytes) in files) {
            if (filePath.startsWith(prefix)) {
                val remainder = filePath.removePrefix(prefix)
                if ('/' !in remainder) {
                    result.add(
                        JsFileEntry(
                            name = remainder,
                            path = filePath,
                            isDirectory = false,
                            size = bytes.size.toLong(),
                            modifiedMs = modified[filePath] ?: 0L,
                        ),
                    )
                }
            }
        }
        return result.sortedBy { it.name }
    }

    override fun readBytes(path: String): ByteArray {
        val norm = canonicalize(path)
        return files[norm]?.copyOf() ?: throw IllegalArgumentException("File not found: $norm")
    }

    override fun writeBytes(path: String, bytes: ByteArray) {
        val norm = canonicalize(path)
        if (norm in dirs) throw IllegalArgumentException("Is a directory: $norm")
        files[norm] = bytes.copyOf()
        modified[norm] = ++clock
    }

    override fun appendBytes(path: String, bytes: ByteArray) {
        val norm = canonicalize(path)
        if (norm in dirs) throw IllegalArgumentException("Is a directory: $norm")
        val existing = files[norm] ?: ByteArray(0)
        files[norm] = existing + bytes
        modified[norm] = ++clock
    }

    override fun mkdirs(path: String) {
        val norm = canonicalize(path)
        if (norm in files) throw IllegalArgumentException("File exists at path: $norm")
        var current = ""
        for (part in norm.split('/').filter { it.isNotEmpty() }) {
            current += "/$part"
            if (current !in dirs) {
                dirs.add(current)
                modified[current] = ++clock
            }
        }
    }

    override fun delete(path: String, recursive: Boolean) {
        val norm = canonicalize(path)
        if (norm in files) {
            files.remove(norm)
            modified.remove(norm)
            return
        }
        if (norm !in dirs) throw IllegalArgumentException("Path not found: $norm")
        val prefix = "$norm/"
        val childFiles = files.keys.filter { it.startsWith(prefix) }
        val childDirs = dirs.filter { it.startsWith(prefix) }
        if ((childFiles.isNotEmpty() || childDirs.isNotEmpty()) && !recursive) {
            throw IllegalStateException("Directory not empty: $norm")
        }
        childFiles.forEach {
            files.remove(it)
            modified.remove(it)
        }
        childDirs.forEach {
            dirs.remove(it)
            modified.remove(it)
        }
        dirs.remove(norm)
        modified.remove(norm)
    }

    override fun move(src: String, dst: String) {
        val normSrc = canonicalize(src)
        val normDst = canonicalize(dst)
        copy(normSrc, normDst)
        delete(normSrc, recursive = true)
    }

    override fun copy(src: String, dst: String) {
        val normSrc = canonicalize(src)
        val normDst = canonicalize(dst)
        if (normSrc in files) {
            writeBytes(normDst, files.getValue(normSrc))
            return
        }
        if (normSrc !in dirs) throw IllegalArgumentException("Source not found: $normSrc")
        mkdirs(normDst)
        val prefix = "$normSrc/"
        for (dir in dirs.filter { it.startsWith(prefix) }.toList()) {
            mkdirs(normDst + dir.removePrefix(normSrc))
        }
        for ((filePath, bytes) in files.entries.filter { it.key.startsWith(prefix) }.toList()) {
            writeBytes(normDst + filePath.removePrefix(normSrc), bytes)
        }
    }
}

internal class FakeHttpEngine(
    private val handler: suspend (HttpRequest) -> HttpResponse = {
        HttpResponse(statusCode = 200, headers = emptyMap(), body = "ok".encodeToByteArray())
    },
) : HttpEngine {
    val recordedRequests = mutableListOf<HttpRequest>()

    override suspend fun stream(request: HttpRequest): StreamResponse {
        throw UnsupportedOperationException("stream is unused in execute_js")
    }

    override suspend fun unary(request: HttpRequest): HttpResponse {
        recordedRequests.add(request)
        return handler(request)
    }

    override fun close() = Unit
}
