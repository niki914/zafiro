package com.niki914.zafiro.business.files

import java.io.File

// WHY: reflects only app-process readability; shell tools running as root/Shizuku may still access PermissionDenied paths.
enum class FileReachability {
    Reachable,

    Missing,

    PermissionDenied,
}

// WHY: File.exists() conflates ENOENT and EACCES; parentFile.list() returns null only on EACCES (empty dir returns empty array).
object FileProbe {

    fun probe(path: String): FileReachability {
        val file = File(path)
        if (file.exists()) {
            val usable = if (file.isDirectory) file.list() != null else file.canRead()
            return if (usable) FileReachability.Reachable else FileReachability.PermissionDenied
        }
        return if (file.parentFile?.list() == null) {
            FileReachability.PermissionDenied
        } else {
            FileReachability.Missing
        }
    }
}
