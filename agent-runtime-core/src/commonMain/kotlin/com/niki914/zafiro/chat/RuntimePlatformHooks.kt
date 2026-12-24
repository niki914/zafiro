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

interface RuntimePlatformHooks {
    val imageLoader: ImageLoader? get() = null

    suspend fun ensureImageSaver(): ImageSaver? = null

    suspend fun ingestUserImage(uriString: String): IngestedImage? = null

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
