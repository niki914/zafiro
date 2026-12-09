package com.niki914.zafiro.app.ui.model.home

import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.ToolInvocation
import com.niki914.zafiro.api.model.ToolOutcome
import com.niki914.zafiro.api.model.TurnBlock
import com.niki914.zafiro.api.model.TurnFailureCode
import com.niki914.zafiro.app.ui.model.ToolPresentation
import com.niki914.zafiro.chat.LlmErrorCode

// WHY: HomeChatTurn.id uses turnIndex to match the contract TurnId ("t$index") for stable expansion and intent keys.
internal fun Conversation.toHomeTurns(): List<HomeChatTurn> =
    turns.mapIndexed { turnIndex, turn ->
        HomeChatTurn(
            id = turnIndex.toLong(),
            userText = turn.userText,
            images = turn.images.map { it.toHomeImage() },
            files = turn.files.map { it.toHomeFile() },
            blocks = turn.blocks.mapIndexed { blockIndex, block -> block.toHomeBlock(blockIndex) },
            isCompactedDivider = turn.isCompactedDivider,
            isCompacting = turn.isCompacting,
        )
    }

internal fun DraftImage.toHomeImage(): HomeChatImage? = when (this) {
    is DraftImage.Pending -> null
    is DraftImage.Ready -> attachment.toHomeImage()
}

internal fun Attachment.toHomeImage(): HomeChatImage =
    HomeChatImage(id = path.hashCode().toString(), path = path)

internal fun FileRef.toHomeFile(): HomeChatFile =
    HomeChatFile(id = path.hashCode().toString(), path = path)

private fun TurnBlock.toHomeBlock(blockIndex: Int): HomeChatBlock = when (this) {
    is TurnBlock.Text -> HomeChatBlock.Text(text)
    is TurnBlock.Thinking -> HomeChatBlock.Thinking(
        id = blockIndex,
        text = text,
        isComplete = isComplete
    )

    is TurnBlock.Tool -> HomeChatBlock.Tool(invocation.toStatus(outcome))
    is TurnBlock.Failure -> HomeChatBlock.Error(
        message = message,
        code = code.toLlmErrorCode(),
        attempts = attempts,
    )

    is TurnBlock.Retrying -> HomeChatBlock.Retrying(attempt, maxAttempts, delayMs, reason)
}

private fun ToolInvocation.toStatus(outcome: ToolOutcome?): HomeToolStatus {
    val (state, resultText, failedReason) = when (outcome) {
        null -> Triple(HomeToolState.Running, null, null)
        is ToolOutcome.Succeeded -> Triple(HomeToolState.Succeeded, outcome.resultText, null)
        is ToolOutcome.Failed -> Triple(HomeToolState.Failed, outcome.resultText, outcome.message)
    }
    return HomeToolStatus(
        callId = id.takeUnless { it == name },
        name = label,
        state = state,
        resultText = resultText,
        failedReason = failedReason,
        displayNameRes = ToolPresentation.displayNameResOf(name),
        inputText = ToolPresentation.inputOf(name, argumentsJson),
        subtitle = ToolPresentation.subtitleOf(name, argumentsJson),
        images = (outcome as? ToolOutcome.Succeeded)?.images.orEmpty().map { it.toHomeImage() },
    )
}

private fun TurnFailureCode?.toLlmErrorCode(): LlmErrorCode? = when (this) {
    null -> null
    TurnFailureCode.ConfigRequired -> LlmErrorCode.ConfigRequired
    TurnFailureCode.Auth -> LlmErrorCode.Auth
    TurnFailureCode.Quota -> LlmErrorCode.Quota
    TurnFailureCode.RateLimit -> LlmErrorCode.RateLimit
    TurnFailureCode.Overloaded -> LlmErrorCode.Overloaded
    TurnFailureCode.Transport -> LlmErrorCode.Transport
    TurnFailureCode.Parse -> LlmErrorCode.Parse
    TurnFailureCode.RetryExhausted -> LlmErrorCode.RetryExhausted
    TurnFailureCode.HookFailed -> LlmErrorCode.HookFailed
    TurnFailureCode.ToolExecutionFailed -> LlmErrorCode.ToolExecutionFailed
    TurnFailureCode.IdleTimeout -> LlmErrorCode.IdleTimeout
    TurnFailureCode.OutputTruncated -> LlmErrorCode.OutputTruncated
    TurnFailureCode.Repetition -> LlmErrorCode.Repetition
}
