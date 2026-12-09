package com.niki914.zafiro.app.ui.home.composer.attach

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.FileProvider
import com.niki914.logging.Logger
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryOrNull
import java.io.File

private const val ATTACH_LOG_TAG = "niki914_zafiro_HomePageContent_Attach"

internal data class CameraTarget(val uri: Uri, val file: File)

// WHY: must match the capture path in res/xml/file_paths.xml.
private const val CAMERA_CAPTURE_DIR = "capture"

// WHY: fall back to declared MIME when URI has no extension (e.g. DownloadManager numeric docIds).
internal fun isImportableImage(context: Context, uri: Uri, declaredType: String?): Boolean {
    val extension = uri.lastPathSegment.orEmpty()
        .substringAfterLast('.', missingDelimiterValue = "")
        .lowercase()
    val isImage = if (extension.isNotEmpty()) {
        extension in IMPORTABLE_IMAGE_EXTENSIONS
    } else {
        declaredType?.startsWith("image/") == true
    }
    if (!isImage) return false
    // WHY: reject oversized images here so they route as file attachments instead of failing silently in image ingest.
    val size = tryOrNull {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
    }
    return size == null || size <= IMAGE_MAX_BYTES
}

// WHY: HEIC/HEIF are excluded because BitmapFactory on API 26/27 cannot decode them.
private val IMPORTABLE_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

// WHY: matches agent-runtime's internal ImageFormat.MAX_IMAGE_BYTES.
private const val IMAGE_MAX_BYTES = 12 * 1024 * 1024L

internal fun createCameraTarget(context: Context): CameraTarget? = runCatchingCancellable {
    val dir = File(context.cacheDir, CAMERA_CAPTURE_DIR).apply { mkdirs() }
    val file = File(dir, "zafiro_capture_${System.currentTimeMillis()}.jpg")
    CameraTarget(
        uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file),
        file = file,
    )
}.onFailure {
    Logger.w(ATTACH_LOG_TAG, "camera target create failed error=${it.message}")
}.getOrNull()

// WHY: unlike ActivityResultContracts.TakePicture, attaches clipData URI grants for FileProvider and preserves raw resultCode.
internal class GrantingTakePicture : ActivityResultContract<Uri, ActivityResult>() {

    override fun createIntent(context: Context, input: Uri): Intent {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, input)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        // WHY: setClipData returns Unit and must be paired with grant flags so the camera UID receives URI permission.
        intent.clipData = ClipData.newUri(context.contentResolver, "camera_output", input)
        return intent
    }

    override fun parseResult(resultCode: Int, intent: Intent?): ActivityResult =
        ActivityResult(resultCode, intent)
}
