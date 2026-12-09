package com.niki914.zafiro.business.files

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

internal object DocumentPathResolver {

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents"
    private const val MEDIA_AUTHORITY = "com.android.providers.media.documents"

    private val PATH_AUTHORITIES = setOf(
        EXTERNAL_STORAGE_AUTHORITY,
        DOWNLOADS_AUTHORITY,
        MEDIA_AUTHORITY,
    )

    private const val PRIMARY_VOLUME = "primary"
    private const val RAW_PREFIX = "raw:"
    private const val MSF_PREFIX = "msf:"
    private const val TREE_SEGMENT = "tree"

    fun resolve(uri: Uri, contentResolver: ContentResolver? = null): String? {
        val authority = uri.authority
        val docId = uri.lastPathSegment
        val isTree = uri.pathSegments.firstOrNull() == TREE_SEGMENT

        if (authority !in PATH_AUTHORITIES || docId == null) {
            return null
        }

        if (docId.startsWith(RAW_PREFIX)) {
            return rawPath(docId, isTree)
        }

        if (authority == DOWNLOADS_AUTHORITY && docId.startsWith(MSF_PREFIX)) {
            val mediaId = docId.removePrefix(MSF_PREFIX).toLongOrNull()
            if (mediaId != null && contentResolver != null) {
                val path = queryMediaStoreData(
                    contentResolver,
                    MediaStore.Files.getContentUri("external"),
                    mediaId
                )
                if (path != null) {
                    return if (isTree) path.trimEnd('/') + "/" else path
                }
            }
        }

        if (authority == MEDIA_AUTHORITY) {
            val type = docId.substringBefore(':', missingDelimiterValue = "")
            val mediaId = docId.substringAfter(':', missingDelimiterValue = "").toLongOrNull()
            if (mediaId != null && contentResolver != null) {
                val baseUri = when (type) {
                    "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    else -> MediaStore.Files.getContentUri("external")
                }
                val path = queryMediaStoreData(contentResolver, baseUri, mediaId)
                if (path != null) {
                    return if (isTree) path.trimEnd('/') + "/" else path
                }
            }
        }

        if (authority == DOWNLOADS_AUTHORITY) {
            val downloadId = docId.toLongOrNull()
            if (downloadId != null && contentResolver != null) {
                val path = queryMediaStoreData(
                    contentResolver,
                    MediaStore.Files.getContentUri("external"),
                    downloadId
                )
                    ?: runCatching {
                        val legacyUri = ContentUris.withAppendedId(
                            Uri.parse("content://downloads/public_downloads"),
                            downloadId,
                        )
                        queryDataColumn(contentResolver, legacyUri)
                    }.getOrNull()
                if (path != null) {
                    return if (isTree) path.trimEnd('/') + "/" else path
                }
            }
        }

        val root = Environment.getExternalStorageDirectory()?.path
        return toPath(docId = docId, root = root, isTree = isTree)
    }

    internal fun toPath(docId: String, root: String?, isTree: Boolean): String? {
        if (docId.startsWith(RAW_PREFIX)) return rawPath(docId, isTree)
        val volume = docId.substringBefore(':', missingDelimiterValue = "")
        val relative = docId.substringAfter(':', missingDelimiterValue = "").trim('/')

        val basePath = when {
            volume == PRIMARY_VOLUME && root != null -> {
                if (relative.isEmpty()) root else "$root/$relative"
            }

            volume.isNotEmpty() && volume != PRIMARY_VOLUME && volume.matches(UUID_PATTERN) -> {
                // WHY: Android mounts removable SD/USB volumes at /storage/<UUID>.
                val sdRoot = "/storage/$volume"
                if (relative.isEmpty()) sdRoot else "$sdRoot/$relative"
            }

            else -> null
        } ?: return null

        return if (isTree) basePath.trimEnd('/') + "/" else basePath
    }

    private fun rawPath(docId: String, isTree: Boolean): String? {
        val path = docId.removePrefix(RAW_PREFIX).trimEnd('/')
        if (!path.startsWith("/") || path == "/") return null
        return if (isTree) "$path/" else path
    }

    private fun queryMediaStoreData(
        contentResolver: ContentResolver,
        baseUri: Uri,
        id: Long,
    ): String? = runCatching {
        val uri = ContentUris.withAppendedId(baseUri, id)
        queryDataColumn(contentResolver, uri)
    }.getOrNull()

    private fun queryDataColumn(contentResolver: ContentResolver, uri: Uri): String? = runCatching {
        contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DATA),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (idx != -1) cursor.getString(idx)?.takeIf { it.isNotEmpty() } else null
            } else null
        }
    }.getOrNull()

    private val UUID_PATTERN =
        Regex("^[0-9a-fA-F]{4}-[0-9a-fA-F]{4}$|^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
}
