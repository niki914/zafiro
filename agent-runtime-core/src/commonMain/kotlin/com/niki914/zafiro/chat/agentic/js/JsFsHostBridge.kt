package com.niki914.zafiro.chat.agentic.js

import com.niki914.zafiro.api.util.runCatchingCancellable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
internal class JsFsHostBridge(
    private val paths: JsSandboxPaths,
    private val fileSystem: JsSandboxFileSystem,
    private val pathGuard: JsSandboxPathGuard = JsSandboxPathGuard(paths, fileSystem),
    private val json: Json = Json,
) {
    fun dispatch(op: String, argsJson: String?): String {
        return runCatchingCancellable {
            val args = parseArgs(argsJson)
            val result: JsonElement = when (op) {
                "cwd" -> JsonPrimitive(paths.workspaceDir)
                "ls" -> handleLs(args)
                "stat" -> handleStat(args)
                "exists" -> handleExists(args)
                "glob" -> handleGlob(args)
                "grep" -> handleGrep(args)
                "read" -> handleRead(args)
                "readBase64" -> handleReadBase64(args)
                "writeBase64" -> handleWriteBase64(args)
                "write" -> handleWrite(args)
                "append" -> handleAppend(args)
                "edit" -> handleEdit(args)
                "mkdir" -> handleMkdir(args)
                "rm" -> handleRm(args)
                "mv" -> handleMv(args)
                "cp" -> handleCp(args)
                else -> throw IllegalArgumentException("Unknown fs operation: $op")
            }
            encodeOk(result)
        }.getOrElse { error ->
            encodeError(error.message ?: error::class.simpleName ?: "Filesystem operation failed")
        }
    }

    private fun handleLs(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.optionalString(0))
        val entries = fileSystem.list(target).sortedBy { it.name }
        return JsonArray(
            entries.map { entry ->
                buildJsonObject {
                    put("name", entry.name)
                    put("path", entry.path)
                    put("isDirectory", entry.isDirectory)
                    put("size", entry.size)
                    put("modifiedMs", entry.modifiedMs)
                }
            },
        )
    }

    private fun handleStat(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        val stat = fileSystem.stat(target)
        return buildJsonObject {
            put("path", stat.path)
            put("exists", stat.exists)
            put("isDirectory", stat.isDirectory)
            put("isFile", stat.isFile)
            put("size", stat.size)
            put("modifiedMs", stat.modifiedMs)
        }
    }

    private fun handleExists(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        return JsonPrimitive(fileSystem.exists(target))
    }

    private fun handleGlob(args: JsonArray): JsonElement {
        val pattern = args.requireString(0, "pattern")
        val base = pathGuard.resolveAndGuard(args.optionalString(1))
        if (!fileSystem.exists(base)) return JsonArray(emptyList())
        val baseStat = fileSystem.stat(base)
        if (!baseStat.isDirectory) return JsonArray(emptyList())

        val matchFullPath = pattern.trim().startsWith("/")
        val regex = JsGlobMatcher.toRegex(pattern)
        val matches = mutableListOf<String>()
        val queue = ArrayDeque<String>()
        val visitedDirs = hashSetOf(base)
        queue.addLast(base)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_WALK_ENTRIES) {
            val dir = queue.removeFirst()
            val entries = fileSystem.list(dir)
            for (entry in entries) {
                visited++
                if (visited > MAX_WALK_ENTRIES) break
                val canonicalEntry = runCatchingCancellable {
                    pathGuard.resolveAndGuard(entry.path)
                }.getOrNull() ?: continue
                val targetForMatch = if (matchFullPath) {
                    canonicalEntry
                } else {
                    relativePath(base, canonicalEntry)
                }
                if (regex.matches(targetForMatch)) {
                    matches.add(canonicalEntry)
                }
                if (entry.isDirectory && visitedDirs.add(canonicalEntry)) {
                    queue.addLast(canonicalEntry)
                }
            }
        }
        matches.sort()
        return JsonArray(matches.map { JsonPrimitive(it) })
    }

    private fun handleGrep(args: JsonArray): JsonElement {
        val pattern = args.requireString(0, "pattern")
        val target = pathGuard.resolveAndGuard(args.optionalString(1))
        val options = args.optionalObject(2)
        val ignoreCase = (options?.get("ignoreCase") as? JsonPrimitive)?.booleanOrNull ?: false
        val maxResults = (options?.get("maxResults") as? JsonPrimitive)?.intOrNull
            ?.coerceIn(1, MAX_GREP_RESULTS_CAP) ?: DEFAULT_MAX_GREP_RESULTS
        val regex = Regex(
            pattern = pattern,
            options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet(),
        )

        if (!fileSystem.exists(target)) return JsonArray(emptyList())
        val stat = fileSystem.stat(target)
        val results = mutableListOf<JsonObject>()

        if (stat.isFile) {
            grepFile(target, stat.size, regex, maxResults, results)
        } else if (stat.isDirectory) {
            val queue = ArrayDeque<String>()
            val visitedDirs = hashSetOf(target)
            queue.addLast(target)
            var visited = 0
            while (queue.isNotEmpty() && visited < MAX_WALK_ENTRIES && results.size < maxResults) {
                val dir = queue.removeFirst()
                val entries = fileSystem.list(dir).sortedBy { it.name }
                for (entry in entries) {
                    visited++
                    if (visited > MAX_WALK_ENTRIES || results.size >= maxResults) break
                    val entryPath = runCatchingCancellable {
                        pathGuard.resolveAndGuard(entry.path)
                    }.getOrNull() ?: continue
                    if (entry.isDirectory) {
                        if (visitedDirs.add(entryPath)) {
                            queue.addLast(entryPath)
                        }
                    } else {
                        grepFile(entryPath, entry.size, regex, maxResults, results)
                    }
                }
            }
        }
        return JsonArray(results)
    }

    private fun grepFile(
        path: String,
        reportedSize: Long,
        regex: Regex,
        maxResults: Int,
        results: MutableList<JsonObject>,
    ) {
        if (reportedSize > MAX_GREP_FILE_BYTES) return
        val bytes = runCatchingCancellable { fileSystem.readBytes(path) }.getOrNull() ?: return
        if (bytes.size > MAX_GREP_FILE_BYTES) return
        val text = bytes.decodeToString()
        val lines = text.split("\n")
        for (index in lines.indices) {
            if (results.size >= maxResults) return
            val lineText = lines[index]
            if (regex.containsMatchIn(lineText)) {
                results.add(
                    buildJsonObject {
                        put("path", path)
                        put("line", index + 1)
                        put("text", lineText)
                    },
                )
            }
        }
    }

    private fun handleRead(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        val options = args.optionalObject(1)
        val text = readTextWithinLimit(target)
        val offset = (options?.get("offset") as? JsonPrimitive)?.intOrNull
        val limit = (options?.get("limit") as? JsonPrimitive)?.intOrNull
        if (offset == null && limit == null) {
            return JsonPrimitive(text)
        }
        val startIndex = ((offset ?: 1).coerceAtLeast(1)) - 1
        if (limit != null && limit <= 0) {
            return JsonPrimitive("")
        }
        val lines = text.split("\n")
        if (startIndex >= lines.size) {
            return JsonPrimitive("")
        }
        val endExclusive = if (limit != null) {
            minOf(lines.size, startIndex + limit)
        } else {
            lines.size
        }
        return JsonPrimitive(lines.subList(startIndex, endExclusive).joinToString("\n"))
    }

    private fun handleReadBase64(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        val bytes = readBytesWithinLimit(target)
        return JsonPrimitive(Base64.encode(bytes))
    }

    private fun handleWriteBase64(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        val encoded = args.requireString(1, "base64")
        val bytes = Base64.decode(encoded)
        ensureParentDir(target)
        fileSystem.writeBytes(target, bytes)
        return JsonNull
    }

    private fun handleWrite(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        val content = args.requireString(1, "content")
        ensureParentDir(target)
        fileSystem.writeBytes(target, content.encodeToByteArray())
        return JsonNull
    }

    private fun handleAppend(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        val content = args.requireString(1, "content")
        ensureParentDir(target)
        fileSystem.appendBytes(target, content.encodeToByteArray())
        return JsonNull
    }

    private fun handleEdit(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        val oldText = args.requireString(1, "oldText")
        val newText = args.requireString(2, "newText")
        if (oldText.isEmpty()) {
            throw IllegalArgumentException("oldText must not be empty")
        }
        val existing = readTextWithinLimit(target)
        val firstIndex = existing.indexOf(oldText)
        if (firstIndex < 0) {
            throw IllegalArgumentException("oldText not found in $target")
        }
        val secondIndex = existing.indexOf(oldText, startIndex = firstIndex + oldText.length)
        if (secondIndex >= 0) {
            throw IllegalArgumentException("oldText matched multiple times in $target; provide more context")
        }
        val updated = buildString(existing.length - oldText.length + newText.length) {
            append(existing, 0, firstIndex)
            append(newText)
            append(existing, firstIndex + oldText.length, existing.length)
        }
        fileSystem.writeBytes(target, updated.encodeToByteArray())
        return JsonNull
    }

    private fun handleMkdir(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        fileSystem.mkdirs(target)
        return JsonNull
    }

    private fun handleRm(args: JsonArray): JsonElement {
        val target = pathGuard.resolveAndGuard(args.requireString(0, "path"))
        if (pathGuard.isProtectedRoot(target)) {
            throw IllegalArgumentException("Cannot delete sandbox root directory: $target")
        }
        val options = args.optionalObject(1)
        val recursive = (options?.get("recursive") as? JsonPrimitive)?.booleanOrNull ?: false
        fileSystem.delete(target, recursive)
        return JsonNull
    }

    private fun handleMv(args: JsonArray): JsonElement {
        val src = pathGuard.resolveAndGuard(args.requireString(0, "src"))
        val dst = pathGuard.resolveAndGuard(args.requireString(1, "dst"))
        if (pathGuard.isProtectedRoot(src)) {
            throw IllegalArgumentException("Cannot move sandbox root directory: $src")
        }
        if (pathGuard.isProtectedRoot(dst)) {
            throw IllegalArgumentException("Cannot overwrite sandbox root directory: $dst")
        }
        val srcStat = fileSystem.stat(src)
        if (srcStat.exists && srcStat.isDirectory && (dst == src || dst.startsWith("$src/"))) {
            throw IllegalArgumentException("Cannot move directory into itself or its descendant: $src -> $dst")
        }
        ensureParentDir(dst)
        fileSystem.move(src, dst)
        return JsonNull
    }

    private fun handleCp(args: JsonArray): JsonElement {
        val src = pathGuard.resolveAndGuard(args.requireString(0, "src"))
        val dst = pathGuard.resolveAndGuard(args.requireString(1, "dst"))
        if (pathGuard.isProtectedRoot(dst)) {
            throw IllegalArgumentException("Cannot overwrite sandbox root directory: $dst")
        }
        val srcStat = fileSystem.stat(src)
        if (srcStat.exists && srcStat.isDirectory && (dst == src || dst.startsWith("$src/"))) {
            throw IllegalArgumentException("Cannot copy directory into itself or its descendant: $src -> $dst")
        }
        ensureParentDir(dst)
        fileSystem.copy(src, dst)
        return JsonNull
    }

    private fun readTextWithinLimit(path: String): String {
        return readBytesWithinLimit(path).decodeToString()
    }

    private fun readBytesWithinLimit(path: String): ByteArray {
        val stat = fileSystem.stat(path)
        if (stat.exists && stat.isFile && stat.size > MAX_READ_BYTES) {
            throw IllegalArgumentException(
                "File exceeds ${MAX_READ_BYTES / (1024 * 1024)} MiB read limit (${stat.size} bytes): $path",
            )
        }
        val bytes = fileSystem.readBytes(path)
        if (bytes.size > MAX_READ_BYTES) {
            throw IllegalArgumentException(
                "File exceeds ${MAX_READ_BYTES / (1024 * 1024)} MiB read limit (${bytes.size} bytes): $path",
            )
        }
        return bytes
    }

    private fun ensureParentDir(canonicalPath: String) {
        val parent = pathGuard.parentDirInSandbox(canonicalPath) ?: return
        if (!fileSystem.exists(parent)) {
            fileSystem.mkdirs(parent)
        }
    }

    private fun relativePath(base: String, target: String): String {
        if (base == "/") return target.removePrefix("/")
        val prefix = "$base/"
        return if (target.startsWith(prefix)) target.removePrefix(prefix) else target
    }

    private fun parseArgs(argsJson: String?): JsonArray {
        if (argsJson.isNullOrBlank()) return JsonArray(emptyList())
        return json.parseToJsonElement(argsJson) as? JsonArray
            ?: throw IllegalArgumentException("Expected JSON array of arguments")
    }

    private fun JsonArray.requireString(index: Int, name: String): String {
        val element = getOrNull(index) as? JsonPrimitive
            ?: throw IllegalArgumentException("Argument '$name' must be a string")
        if (!element.isString) {
            throw IllegalArgumentException("Argument '$name' must be a string")
        }
        return element.content
    }

    private fun JsonArray.optionalString(index: Int): String? {
        val element = getOrNull(index) ?: return null
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive
            ?: throw IllegalArgumentException("Expected string argument at index $index")
        if (!primitive.isString) {
            throw IllegalArgumentException("Expected string argument at index $index")
        }
        return primitive.content
    }

    private fun JsonArray.optionalObject(index: Int): JsonObject? {
        val element = getOrNull(index) ?: return null
        if (element is JsonNull) return null
        return element as? JsonObject
            ?: throw IllegalArgumentException("Expected options object at index $index")
    }

    private fun encodeOk(value: JsonElement): String {
        val envelope = buildJsonObject {
            put("ok", true)
            put("value", value)
        }
        return json.encodeToString(JsonObject.serializer(), envelope)
    }

    private fun encodeError(message: String): String {
        val envelope = buildJsonObject {
            put("ok", false)
            put("message", message)
        }
        return json.encodeToString(JsonObject.serializer(), envelope)
    }

    companion object {
        const val MAX_READ_BYTES = 8 * 1024 * 1024
        const val MAX_GREP_FILE_BYTES = 2 * 1024 * 1024
        const val MAX_WALK_ENTRIES = 5_000
        const val DEFAULT_MAX_GREP_RESULTS = 200
        const val MAX_GREP_RESULTS_CAP = 1_000
    }
}
