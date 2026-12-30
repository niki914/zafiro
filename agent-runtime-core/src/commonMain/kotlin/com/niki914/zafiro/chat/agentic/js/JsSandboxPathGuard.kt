package com.niki914.zafiro.chat.agentic.js

internal class JsSandboxPathGuard(
    private val paths: JsSandboxPaths,
    private val fileSystem: JsSandboxFileSystem,
) {
    private val canonicalWorkspace: String by lazy {
        normalizePath(fileSystem.canonicalize(paths.workspaceDir))
    }

    private val canonicalAllowedRoots: List<String> by lazy {
        paths.allowedRoots
            .map { normalizePath(fileSystem.canonicalize(it)) }
            .distinct()
    }

    fun resolveAndGuard(rawPath: String?): String {
        val trimmed = rawPath?.trim().orEmpty()
        val candidate = when {
            trimmed.isEmpty() || trimmed == "." -> canonicalWorkspace
            trimmed.startsWith("/") -> trimmed
            else -> joinPath(canonicalWorkspace, trimmed)
        }
        val canonical = normalizePath(fileSystem.canonicalize(candidate))
        if (!isInsideAllowedRoots(canonical)) {
            throw IllegalArgumentException("Path escapes app sandbox: ${rawPath ?: ""}")
        }
        return canonical
    }

    fun isProtectedRoot(canonicalPath: String): Boolean {
        val normalized = normalizePath(canonicalPath)
        return canonicalAllowedRoots.any { it == normalized }
    }

    fun parentDirInSandbox(canonicalPath: String): String? {
        val normalized = normalizePath(canonicalPath)
        val slash = normalized.lastIndexOf('/')
        if (slash <= 0) return null
        val parent = normalized.substring(0, slash)
        return parent.takeIf { isInsideAllowedRoots(it) }
    }

    private fun isInsideAllowedRoots(canonicalPath: String): Boolean {
        return canonicalAllowedRoots.any { root ->
            canonicalPath == root || (root == "/" && canonicalPath.startsWith("/")) ||
                canonicalPath.startsWith("$root/")
        }
    }

    companion object {
        fun normalizePath(path: String): String {
            if (path == "/") return "/"
            val trimmed = path.trimEnd('/')
            return trimmed.ifEmpty { "/" }
        }

        private fun joinPath(base: String, relative: String): String {
            val cleanBase = normalizePath(base)
            return if (cleanBase == "/") "/$relative" else "$cleanBase/$relative"
        }
    }
}
