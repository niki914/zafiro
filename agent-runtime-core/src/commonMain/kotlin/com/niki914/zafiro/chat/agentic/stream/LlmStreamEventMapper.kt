package com.niki914.zafiro.chat.agentic.stream

import com.niki914.logging.Logger
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.zafiro.chat.LlmErrorCode
import com.niki914.zafiro.chat.LlmStreamEvent
import com.niki914.zafiro.chat.RetryableErrorClassifier
import com.niki914.zafiro.chat.ToolCallKind
import com.niki914.zafiro.chat.ToolCallStatus
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// WHY: maps OKIA intermediate TurnEvents only; terminal TurnResult status is handled by LlmStreamPipeline.
@OptIn(ExperimentalTime::class)
object LlmStreamEventMapper {
    private const val LOG_TAG = "niki914_zafiro_LlmStreamEventMapper"

    // WHY: OKIA sends the first text delta inside TextStarted.partial, so TextStarted emits fullText and TextDelta slices by prefix.
    private var accumulatedText: String = ""

    // WHY: OKIA content indices are reused across tool rounds, so Mapper assigns monotonic per-turn IDs and resets on TurnFailed so retries overwrite.
    private var nextThinkingId = 0
    private var activeThinkingId: Int? = null
    private var activeThinkingIndex: Int? = null
    private var activeThinkingText: String = ""

    // WHY: tracks RetryScheduled count per turn so RetryExhausted carries structured attempts without string parsing.
    private var retryAttemptsScheduled = 0

    fun map(
        event: TurnEvent,
        startedAtMs: Long,
    ): LlmStreamEvent? {
        val mapped = when (event) {
            is TurnEvent.TurnStarted -> {
                accumulatedText = ""
                resetThinkingState()
                retryAttemptsScheduled = 0
                LlmStreamEvent.RoundStarted
            }

            is TurnEvent.TextStarted -> {
                val fullText = event.partial.textContent()
                accumulatedText = fullText
                LlmStreamEvent.TextDelta(
                    delta = fullText,
                    fullText = fullText,
                    charsPerSecond = charsPerSecond(fullText, startedAtMs),
                    isSegmentStart = true,
                )
            }

            is TurnEvent.TextDelta -> {
                val fullText = event.partial.textContent()
                val delta = fullText.removePrefix(accumulatedText)
                accumulatedText = fullText
                LlmStreamEvent.TextDelta(
                    delta = delta,
                    fullText = fullText,
                    charsPerSecond = charsPerSecond(fullText, startedAtMs),
                )
            }

            is TurnEvent.ToolRunning -> LlmStreamEvent.ToolRunning(event.toolCall.toStatus())

            is TurnEvent.ToolSucceeded -> event.toToolSucceededOrFailed()

            is TurnEvent.ToolFailed -> LlmStreamEvent.ToolFailed(
                call = event.toolCall.toStatus(),
                message = event.outcome.messageTextOf(),
                resultText = event.outcome.contentText(),
            )

            is TurnEvent.TurnCompleted -> {
                accumulatedText = ""
                resetThinkingState()
                // WHY: maps StopReason.Length to OutputTruncated error instead of Completed so UI prompts user to raise max tokens.
                if (event.message.stopReason == StopReason.Length) {
                    LlmStreamEvent.Error(
                        message = null,
                        throwable = null,
                        code = LlmErrorCode.OutputTruncated,
                    )
                } else {
                    LlmStreamEvent.Completed
                }
            }

            is TurnEvent.TurnFailed -> {
                accumulatedText = ""
                resetThinkingState()
                val classified = RetryableErrorClassifier.classify(event.error)
                val rawMessage = event.error.message.trim().ifEmpty { null }
                    ?: event.error.statusCode?.let { "HTTP $it" }
                LlmStreamEvent.Error(
                    message = rawMessage,
                    throwable = event.error.cause,
                    code = classified,
                    attempts = if (classified == LlmErrorCode.RetryExhausted) {
                        retryAttemptsScheduled
                    } else {
                        null
                    },
                )
            }

            // WHY: clears in-flight thinking state on idle timeout without synthesizing ThinkingEnded.
            is TurnEvent.TurnIdleTimeout -> {
                resetThinkingState()
                LlmStreamEvent.Error(
                    message = null,
                    throwable = null,
                    code = LlmErrorCode.IdleTimeout,
                )
            }

            // WHY: suppresses blank ThinkingStarted blocks so empty thinking UI cards are not rendered.
            is TurnEvent.ThinkingStarted -> {
                val startedText = event.partial.thinkingAt(event.index)
                if (startedText.isBlank()) {
                    clearActiveThinking()
                    null
                } else {
                    activeThinkingId = nextThinkingId++
                    activeThinkingIndex = event.index
                    activeThinkingText = startedText
                    LlmStreamEvent.ThinkingStarted(activeThinkingId!!, activeThinkingText)
                }
            }

            is TurnEvent.ThinkingDelta -> thinkingInProgress(
                event.index,
                event.partial.thinkingAt(event.index)
            )

            is TurnEvent.ThinkingEnded -> {
                if (activeThinkingIndex != event.index) {
                    // WHY: ignores duplicate ThinkingEnded events for already-closed blocks.
                    null
                } else {
                    val content = event.content
                    val id = activeThinkingId
                    clearActiveThinking()
                    content.takeIf { it.isNotBlank() }
                        ?.let { LlmStreamEvent.ThinkingEnded(id!!, it) }
                }
            }

            // WHY: resets accumulatedText at TextEnded boundaries between multi-segment or tool-round text blocks.
            is TurnEvent.TextEnded -> {
                accumulatedText = ""
                null
            }

            // WHY: resets accumulatedText on retry so the retried attempt replays cleanly without duplicating partial text.
            is TurnEvent.RetryScheduled -> {
                accumulatedText = ""
                retryAttemptsScheduled = event.attempt
                LlmStreamEvent.Retrying(
                    attempt = event.attempt,
                    maxAttempts = event.maxAttempts,
                    delayMs = event.delayMs,
                    reason = event.reason,
                )
            }

            // WHY: ToolCallStarted is not in partial.content yet, so ToolPending reads identity from event fields; Delta/Ready are skipped.
            is TurnEvent.ToolCallStarted -> LlmStreamEvent.ToolPending(
                ToolCallStatus(
                    callId = event.callId.ifEmpty { null },
                    name = event.toolName,
                )
            )

            is TurnEvent.ToolCallDelta, is TurnEvent.ToolCallReady -> null

            // WHY: user abort is not an error; synthesizes ThinkingEnded if a thinking block was active.
            is TurnEvent.TurnAborted -> {
                accumulatedText = ""
                completeInterruptedThinking()
            }
        }
        if (event !is TurnEvent.TextDelta && event !is TurnEvent.ThinkingDelta) {
            Logger.d(
                LOG_TAG,
                "mapped turnEvent=${event::class.simpleName} " +
                        "-> ${mapped?.let { it::class.simpleName } ?: "null"}"
            )
        }
        return mapped
    }

    private fun thinkingInProgress(index: Int, text: String): LlmStreamEvent? {
        if (text.isBlank()) return null
        // WHY: allocates a new thinking ID if ThinkingDelta arrives without a preceding ThinkingStarted.
        if (activeThinkingIndex != index || activeThinkingId == null) {
            activeThinkingId = nextThinkingId++
        }
        activeThinkingIndex = index
        activeThinkingText = text
        return LlmStreamEvent.ThinkingStarted(activeThinkingId!!, text)
    }

    private fun completeInterruptedThinking(): LlmStreamEvent? {
        val id = activeThinkingId ?: return null
        val text = activeThinkingText
        resetThinkingState()
        return LlmStreamEvent.ThinkingEnded(id, text)
    }

    private fun resetThinkingState() {
        nextThinkingId = 0
        clearActiveThinking()
    }

    // WHY: clears only the active block while preserving nextThinkingId to prevent cross-round merging.
    private fun clearActiveThinking() {
        activeThinkingId = null
        activeThinkingIndex = null
        activeThinkingText = ""
    }

    private fun TurnEvent.ToolSucceeded.toToolSucceededOrFailed(): LlmStreamEvent {
        val call = toolCall.toStatus()
        val outcome = this.outcome
        return when (outcome) {
            is ToolCallOutcome.Success -> LlmStreamEvent.ToolSucceeded(
                call,
                outcome.content,
                outcome.images
            )

            is ToolCallOutcome.Intercepted ->
                if (outcome.isError) LlmStreamEvent.ToolFailed(
                    call,
                    outcome.reason,
                    outcome.content
                )
                else LlmStreamEvent.ToolSucceeded(call, outcome.content)

            else -> LlmStreamEvent.ToolFailed(call, outcome.messageTextOf(), outcome.contentText())
        }
    }

    private fun ToolCallOutcome.messageTextOf(): String = when (this) {
        is ToolCallOutcome.Success -> ""
        is ToolCallOutcome.Failure -> message
        is ToolCallOutcome.Intercepted -> reason
        is ToolCallOutcome.Interrupted -> "interrupted"
        is ToolCallOutcome.Unknown -> message
    }

    private fun ToolCallOutcome.contentText(): String? = when (this) {
        is ToolCallOutcome.Success -> content
        is ToolCallOutcome.Failure -> content
        is ToolCallOutcome.Intercepted -> content
        is ToolCallOutcome.Interrupted -> content
        is ToolCallOutcome.Unknown -> content
    }

    private fun ContentBlock.ToolCall.toStatus(): ToolCallStatus =
        ToolCallStatus(
            callId = id,
            name = name,
            label = name,
            kind = ToolCallKind.Unknown,
            argumentsJson = argumentsJson,
        )

    private fun AssistantMessage.textContent(): String =
        content.filterIsInstance<ContentBlock.Text>().joinToString("") { it.text }

    private fun AssistantMessage.thinkingContent(): String =
        content.filterIsInstance<ContentBlock.Thinking>().joinToString("") { it.text }

    // WHY: partials carry every committed block plus the in-progress one at event.index; only that block's text belongs to this thinking segment.
    private fun AssistantMessage.thinkingAt(index: Int): String =
        (content.getOrNull(index) as? ContentBlock.Thinking)?.text ?: thinkingContent()

    private fun charsPerSecond(fullText: String, startedAtMs: Long): Float {
        val elapsedMs = (Clock.System.now().toEpochMilliseconds() - startedAtMs).coerceAtLeast(1)
        return fullText.length * 1000f / elapsedMs
    }
}