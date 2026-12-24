package com.niki914.store

interface PlatformFileSystem {
    fun readText(relativePath: String): String?
    fun writeTextAtomically(relativePath: String, text: String)
}

expect fun platformFileSystem(baseDir: String): PlatformFileSystem

// WHY: relativePath 只来自 descriptor，但穿越校验必须在接口边界一处挡死
internal fun requireSafeRelativePath(relativePath: String) {
    require(relativePath.isNotBlank()) { "relativePath must not be blank" }
    require(!relativePath.startsWith("/")) { "relativePath must be relative: $relativePath" }
    require(relativePath.split('/').none { it == ".." }) { "relativePath must not escape baseDir: $relativePath" }
}
