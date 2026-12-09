package com.niki914.zafiro.runtime.client

import com.niki914.zafiro.runtime.ipc.RenderFrame
import com.niki914.zafiro.runtime.ipc.ToolItem

sealed interface AssistantFrame {
    val isFirst: Boolean
    val isFinal: Boolean

    data class Update(
        val content: String = "",
        val thinking: Thinking? = null,
        val tools: List<ToolItem> = emptyList(),
        override val isFirst: Boolean = false,
        override val isFinal: Boolean = false,
    ) : AssistantFrame {
        data class Thinking(
            val text: String,
            val isComplete: Boolean,
        )
    }

    data class Error(
        val message: String,
        override val isFirst: Boolean = false,
        override val isFinal: Boolean = true,
    ) : AssistantFrame
}

fun RenderFrame.toAssistantFrame(): AssistantFrame {
    val thinkingObj = if (!thinking.isNullOrBlank()) {
        AssistantFrame.Update.Thinking(
            text = thinking,
            isComplete = isThinkingComplete,
        )
    } else null

    return AssistantFrame.Update(
        content = content,
        thinking = thinkingObj,
        tools = tools,
        isFirst = isFirst,
        isFinal = isFinal,
    )
}
