package com.niki914.zafiro.chat

import com.niki914.okia.ImageLoader
import com.niki914.okia.ImageSaver
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.zafiro.chat.agentic.IngestedImage
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.service.findService
import kotlin.coroutines.CoroutineContext

const val CODEMODE_TOOL_NAME = "codemode"

interface CodeModeSessionHandle {
    fun coroutineContextElement(
        toolRegistry: ToolRegistry,
        isCustomPyTool: (String) -> Boolean,
    ): CoroutineContext.Element

    suspend fun abortActive() {}

    suspend fun reset() {}
}

data class StoredImageFile(
    val path: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val bytes: Long,
)

enum class ImageFileIngestFailure {
    FILE_NOT_FOUND,
    EMPTY_CONTENT,
    IMAGE_TOO_LARGE,
    UNSUPPORTED_FORMAT,
    DECODE_FAILED,
    IO_FAILED,
}

sealed interface ImageFileIngestResult {
    data class Success(val image: StoredImageFile) : ImageFileIngestResult
    data class Failure(
        val reason: ImageFileIngestFailure,
        val detail: String = "",
    ) : ImageFileIngestResult
}

interface RuntimePlatformHooks {
    val imageLoader: ImageLoader? get() = null

    suspend fun ensureImageSaver(): ImageSaver? = null

    suspend fun ingestUserImage(uriString: String): IngestedImage? = null

    suspend fun ingestImageFile(path: String): ImageFileIngestResult? = null

    suspend fun sandboxPaths(): Set<String> = emptySet()

    suspend fun isDeviceUnlocked(): Boolean = true

    fun createCodeModeSession(): CodeModeSessionHandle? = null

    fun drainPendingNotifications(): List<String> = emptyList()

    suspend fun onBeforeStopTools() {}

    suspend fun onCloseTenant(tenantId: String) {}

    suspend fun onResetConversation() {}

    suspend fun executeCustomPyTool(
        tool: LocalTool.Py,
        argumentsJson: String,
    ): String = BuiltinToolResult.failure(
        code = "UNSUPPORTED_CAPABILITY",
        message = "Custom Python tool '${tool.name}' is not supported on this platform.",
        hint = "Disable custom Python tools or run on a platform with Python runtime support.",
    ).toJsonString()
}

internal object DefaultRuntimePlatformHooks : RuntimePlatformHooks

internal fun currentRuntimePlatformHooks(): RuntimePlatformHooks =
    findService<RuntimePlatformHooks>() ?: DefaultRuntimePlatformHooks
