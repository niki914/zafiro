package com.niki914.zafiro.business.files

import android.net.Uri
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.CancellationException

sealed interface FileAttachResult {

    data class Ok(val file: FileRef) : FileAttachResult

    data object Unresolvable : FileAttachResult

    data object NoPermission : FileAttachResult

    data object Unreadable : FileAttachResult
}

interface FilesService {

    fun resolve(uri: String): FileRef?

    suspend fun attach(uri: String): FileAttachResult
}

// WHY: main-process only because PermissionManager is registered only in the main process.
class FilesServiceImpl : FilesService {

    private val permissions: PermissionManager get() = requireService()
    private val appService: ApplicationService get() = requireService()

    override fun resolve(uri: String): FileRef? {
        val parsedUri = Uri.parse(uri)
        val resolver = runCatching { appService.getApplication().contentResolver }.getOrNull()
        return DocumentPathResolver.resolve(parsedUri, resolver)?.let(::FileRef)
    }

    override suspend fun attach(uri: String): FileAttachResult {
        // WHY: MediaStore queries for Downloads/Recent docIds may fail without storage permission, so retry resolve() after requesting it.
        val file = resolve(uri) ?: run {
            if (!ensureStorageAccess()) return FileAttachResult.NoPermission
            resolve(uri) ?: return FileAttachResult.Unresolvable
        }
        if (!ensureStorageAccess()) return FileAttachResult.NoPermission
        return when (FileProbe.probe(file.path)) {
            FileReachability.Reachable -> FileAttachResult.Ok(file)
            FileReachability.Missing, FileReachability.PermissionDenied -> FileAttachResult.Unreadable
        }
    }

    private suspend fun ensureStorageAccess(): Boolean {
        if (permissions.status(Permission.STORAGE) == PermissionState.GRANTED) return true
        val result = try {
            permissions.request(Permission.STORAGE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return false
        }
        return result.finalState == PermissionState.GRANTED
    }
}
