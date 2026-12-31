package com.niki914.zafiro.apple

import com.niki914.okia.ImageLoader
import com.niki914.okia.ImageSaver
import com.niki914.zafiro.chat.CodeModeSessionHandle
import com.niki914.zafiro.chat.ImageFileIngestResult
import com.niki914.zafiro.chat.RuntimePlatformHooks
import com.niki914.zafiro.chat.agentic.IngestedImage
import com.niki914.zafiro.chat.agentic.codemode.CodeModeRuntime
import com.niki914.zafiro.chat.agentic.codemode.DefaultCodeModeSessionHandle

internal class AppleRuntimePlatformHooks(
    private val paths: ZafiroApplePaths,
) : RuntimePlatformHooks {
    private val codec = AppleImageCodec(imageCacheDir = paths.imageCacheDir)

    override val imageLoader: ImageLoader = ImageLoader { path ->
        codec.loadImage(path)
    }

    private val imageSaver: ImageSaver = ImageSaver { base64 ->
        codec.saveImageBase64(base64)
    }

    override suspend fun ensureImageSaver(): ImageSaver = imageSaver

    override suspend fun ingestUserImage(uriString: String): IngestedImage? =
        codec.ingestUserImage(uriString)

    override suspend fun ingestImageFile(path: String): ImageFileIngestResult =
        codec.ingestImageFile(path)

    override suspend fun sandboxPaths(): Set<String> = setOf(
        paths.workspaceDir,
        paths.toolOutputDir,
        paths.imageCacheDir,
        paths.sandboxRootDir,
        paths.cachesDir,
    )

    override fun createCodeModeSession(): CodeModeSessionHandle =
        DefaultCodeModeSessionHandle(CodeModeRuntime())
}
