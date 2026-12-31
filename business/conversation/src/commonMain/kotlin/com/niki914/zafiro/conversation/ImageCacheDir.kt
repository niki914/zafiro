package com.niki914.zafiro.conversation

import com.niki914.logging.Logger
import com.niki914.zafiro.api.AgentManager
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.service.findService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

const val IMAGE_CACHE_DIR_NAME = "image_cache"

data class CachedImageFile(
    val name: String,
    val lastModifiedMs: Long,
)

interface ImageCacheDir {
    fun listFiles(): List<CachedImageFile>
    fun delete(fileName: String): Boolean
}

expect fun platformImageCacheDir(baseDir: String): ImageCacheDir

internal fun isSafeCacheFileName(fileName: String): Boolean {
    return fileName.isNotBlank() &&
        fileName != "." &&
        fileName != ".." &&
        !fileName.contains('/') &&
        !fileName.contains('\\')
}

internal class OrphanImageCleaner(
    private val dao: ConversationDao,
    private val imageCacheDir: ImageCacheDir?,
    private val ioDispatcher: CoroutineDispatcher,
    private val nowMs: () -> Long,
) {
    suspend fun cleanOrphanImages(candidates: Set<String>): Int = withContext(ioDispatcher) {
        if (candidates.isEmpty()) return@withContext 0
        val cacheDir = imageCacheDir ?: return@withContext 0

        val remainingJsons = dao.listAllImageMessageJsons()
        val referencedImages = remainingJsons.flatMap { extractImageFileNames(it) }.toSet()
        val draftImages = findService<AgentManager>()?.mainFlow?.value?.draft?.value?.images
            ?.filterIsInstance<DraftImage.Ready>()
            ?.map { fileNameOf(it.attachment.path) }
            ?.toSet()
            .orEmpty()

        val orphans = candidates.filterNot { it in referencedImages || it in draftImages }
        if (orphans.isEmpty()) return@withContext 0

        var deletedCount = 0
        orphans.forEach { fileName ->
            if (isValidImageFileName(fileName)) {
                if (cacheDir.delete(fileName)) {
                    deletedCount++
                    Logger.d(LOG_TAG, "deleted orphan image: $fileName")
                } else {
                    Logger.w(LOG_TAG, "failed to delete orphan image: $fileName")
                }
            }
        }
        Logger.i(LOG_TAG, "cleanOrphanImages completed: candidates=${candidates.size}, deleted=$deletedCount")
        deletedCount
    }

    // WHY: skip files within the 5-minute grace period so newly picked draft images are not deleted.
    suspend fun cleanAllOrphanImages(gracePeriodMs: Long): Int = withContext(ioDispatcher) {
        val cacheDir = imageCacheDir ?: return@withContext 0
        val now = nowMs()
        val candidates = cacheDir.listFiles()
            .filter { file -> isValidImageFileName(file.name) && (now - file.lastModifiedMs > gracePeriodMs) }
            .map { it.name }
            .toSet()
        if (candidates.isEmpty()) return@withContext 0
        cleanOrphanImages(candidates)
    }

    fun extractImageFileNames(messageJson: String): Set<String> {
        if (!messageJson.contains(IMAGE_CACHE_DIR_NAME)) return emptySet()
        return IMAGE_CACHE_REGEX.findAll(messageJson)
            .map { it.groupValues[1] }
            .filter { isValidImageFileName(it) }
            .toSet()
    }

    private fun isValidImageFileName(name: String): Boolean {
        if (name.isEmpty() || name.length > 80) return false
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in IMAGE_EXTENSIONS) return false
        return name.all { char -> char.isLetterOrDigit() || char == '.' || char == '_' || char == '-' }
    }

    private fun fileNameOf(path: String): String =
        path.substringAfterLast('/').substringAfterLast('\\')

    companion object {
        private const val LOG_TAG = "niki914_zafiro_OrphanImageCleaner"
        const val DEFAULT_ORPHAN_GRACE_PERIOD_MS = 5 * 60 * 1000L
        private val IMAGE_CACHE_REGEX = Regex("""image_cache[/\\]+([a-zA-Z0-9_.-]+)""")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    }
}
