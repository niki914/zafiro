package com.niki914.zafiro.chat

import com.niki914.logging.Logger
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.SegmentBoundaryHolder
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.model.SteeringMessage
import com.niki914.zafiro.api.text.FilesBlock
import kotlinx.coroutines.channels.SendChannel

internal class SteeringInjectionHook(
    private val drainSteering: () -> SteeringMessage?,
    private val currentChannel: () -> SendChannel<LlmStreamEvent>?,
) : Hooks {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_SteeringHook"
        const val DEFAULT_IMAGE_MIME = "image/jpeg"
    }

    override suspend fun beforeNextSegment(boundary: SegmentBoundaryHolder) {
        val steering = drainSteering()?.takeIf { it.isNotEmpty } ?: return
        val filesPrefix = FilesBlock.block(steering.files)
        val effectiveText = when {
            filesPrefix != null && steering.text.isNotBlank() -> "$filesPrefix\n\n${steering.text}"
            filesPrefix != null -> filesPrefix
            else -> steering.text
        }
        val blocks = buildList {
            if (effectiveText.isNotBlank()) {
                add(ContentBlock.Text(effectiveText))
            }
            steering.images.forEach { image ->
                add(ContentBlock.Image(image.path, image.mimeType ?: DEFAULT_IMAGE_MIME))
            }
        }
        if (blocks.isEmpty()) return
        boundary.append(listOf(Message.User(blocks)))
        currentChannel()?.send(LlmStreamEvent.SteeringCommitted(steering))
        Logger.i(
            LOG_TAG,
            "steering injected textLength=${steering.text.length} " +
                "images=${steering.images.size} files=${steering.files.size}",
        )
    }
}
