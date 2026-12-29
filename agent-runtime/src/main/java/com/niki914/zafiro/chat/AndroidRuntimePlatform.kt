package com.niki914.zafiro.chat

import com.niki914.okia.ImageLoader
import com.niki914.okia.ImageSaver
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.xposed.api.util.LockState
import com.niki914.zafiro.chat.agentic.IngestedImage
import com.niki914.zafiro.chat.agentic.SharedImageCodec
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.image.IngestError
import com.niki914.zafiro.chat.agentic.image.IngestResult
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.chat.agentic.buildin.impl.AppPatchBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.CodeModeBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.EditFileBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ExecutePythonBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.FindInstalledAppsBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.LoadSkillBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.MemoryBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.NotifyBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.OpenBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.PyMetaToolsBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ScreenOperationBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ScreensBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ScreenshotBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ShellBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.SshBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ViewImageBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.WriteFileBuiltin
import com.niki914.zafiro.chat.agentic.codemode.CodeModeRuntime
import com.niki914.zafiro.chat.agentic.codemode.CodeModeSessionContext
import com.niki914.zafiro.chat.agentic.python.CustomPyToolExecutor
import com.niki914.zafiro.chat.agentic.python.PyRuntime
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import kotlin.coroutines.CoroutineContext

object AndroidBuiltinTools {
    fun all(): List<BuiltinTool> = listOf(
        CodeModeBuiltin(),
        ExecutePythonBuiltin(),
        WriteFileBuiltin(),
        EditFileBuiltin(),
        PyMetaToolsBuiltin(),
        MemoryBuiltin(),
        NotifyBuiltin(),
        LoadSkillBuiltin(),
        AppPatchBuiltin(),
        ShellBuiltin(),
        SshBuiltin(),
        FindInstalledAppsBuiltin(),
        ScreenOperationBuiltin(),
        ScreenshotBuiltin(),
        OpenBuiltin(),
        ScreensBuiltin(),
        ViewImageBuiltin(),
    )

    fun registry(): BuiltinToolRegistry = BuiltinToolRegistry(all())
}

class AndroidRuntimePlatformHooks : RuntimePlatformHooks {
    private val imageManager = ImageIngestionManager()
    private val customPyToolExecutor = CustomPyToolExecutor()

    override val imageLoader: ImageLoader?
        get() = imageManager.imageLoader

    override suspend fun ensureImageSaver(): ImageSaver? =
        imageManager.ensureImageSaver()

    override suspend fun ingestUserImage(uriString: String): IngestedImage? =
        imageManager.ingestUserImage(uriString)

    override suspend fun ingestImageFile(path: String): ImageFileIngestResult? {
        val codec = SharedImageCodec.get() ?: return null
        return when (val result = codec.ingestFile(path)) {
            is IngestResult.Ok -> ImageFileIngestResult.Success(
                StoredImageFile(
                    path = result.image.path,
                    mimeType = result.image.mimeType,
                    width = result.image.width,
                    height = result.image.height,
                    bytes = result.image.bytes.toLong(),
                )
            )

            is IngestResult.Err -> {
                val (reason, detail) = when (val error = result.error) {
                    IngestError.FileNotFound -> ImageFileIngestFailure.FILE_NOT_FOUND to ""
                    IngestError.EmptyContent -> ImageFileIngestFailure.EMPTY_CONTENT to ""
                    is IngestError.TooLarge -> ImageFileIngestFailure.IMAGE_TOO_LARGE to
                        "Image exceeds size limit (${error.bytes / 1024 / 1024}MB)."

                    IngestError.UnsupportedFormat -> ImageFileIngestFailure.UNSUPPORTED_FORMAT to ""
                    is IngestError.DecodeFailed -> ImageFileIngestFailure.DECODE_FAILED to
                        (error.cause?.message ?: "unknown")

                    is IngestError.IoFailed -> ImageFileIngestFailure.IO_FAILED to
                        (error.cause?.message ?: "unknown")
                }
                ImageFileIngestResult.Failure(reason = reason, detail = detail)
            }
        }
    }

    override suspend fun sandboxPaths(): Set<String> =
        imageManager.sandboxPaths()

    override suspend fun isDeviceUnlocked(): Boolean =
        LockState.isUnlocked()

    override fun createCodeModeSession(): CodeModeSessionHandle =
        AndroidCodeModeSessionHandle(CodeModeRuntime())

    override fun drainPendingNotifications(): List<String> =
        TerminalSessionPool.drainPendingNotifications()

    override suspend fun onBeforeStopTools() {
        PyRuntime.kill()
        TerminalSessionPool.closeAll()
        SessionRegistry.clear()
    }

    override suspend fun onCloseTenant(tenantId: String) {
        TerminalSessionPool.closeTenantSessions(tenantId)
    }

    override suspend fun onResetConversation() {
        PyRuntime.kill()
        TerminalSessionPool.closeAll()
        SessionRegistry.clear()
    }

    override suspend fun executeCustomPyTool(
        tool: LocalTool.Py,
        argumentsJson: String,
    ): String = customPyToolExecutor.execute(tool, argumentsJson)
}

private class AndroidCodeModeSessionHandle(
    private val runtime: CodeModeRuntime,
) : CodeModeSessionHandle {
    override fun coroutineContextElement(
        toolRegistry: ToolRegistry,
        isCustomPyTool: (String) -> Boolean,
    ): CoroutineContext.Element = CodeModeSessionContext(
        runtime = runtime,
        toolRegistry = toolRegistry,
        isCustomPyTool = isCustomPyTool,
    )

    override suspend fun abortActive() {
        runtime.abortActive()
    }

    override suspend fun reset() {
        runtime.reset()
    }
}
