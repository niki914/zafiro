package com.niki914.zafiro.chat.compaction

import com.niki914.logging.Logger
import com.niki914.okia.Okia
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.zafiro.api.text.SummaryBlock
import com.niki914.zafiro.api.util.runCatchingCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

class Compactor(
    private val summaryGenerator: SummaryGenerator,
    var thresholdRatio: Float = DEFAULT_THRESHOLD_RATIO,
    private val keepTurns: Int = DEFAULT_KEEP_TURNS,
) {

    fun interface SummaryGenerator {
        suspend fun generate(systemPrompt: String, userPrompt: String): String
    }

    companion object {
        private const val LOG_TAG = "niki914_zafiro_Compactor"

        const val DEFAULT_THRESHOLD_RATIO = 0.70f

        const val DEFAULT_KEEP_TURNS = 2

        const val TOOL_RESULT_MAX_CHARS = 2000

        fun shouldCompact(
            contextTokens: Long,
            contextWindow: Long,
            thresholdRatio: Float = DEFAULT_THRESHOLD_RATIO,
        ): Boolean {
            if (thresholdRatio <= 0f || contextWindow <= 0L || contextTokens <= 0L) return false
            val thresholdTokens = (contextWindow * thresholdRatio).toLong()
            return contextTokens >= thresholdTokens
        }

        fun serializeConversation(
            messages: List<Message>,
            maxToolResultChars: Int = TOOL_RESULT_MAX_CHARS,
        ): String {
            val parts = mutableListOf<String>()

            for (msg in messages) {
                when (msg) {
                    is Message.User -> {
                        val text = msg.content
                            .filterIsInstance<ContentBlock.Text>()
                            .joinToString("\n") { it.text }
                            .trim()
                        if (text.isNotEmpty()) {
                            val stripped = SummaryBlock.strip(text)
                            if (stripped.payload != null) {
                                if (stripped.text.isNotBlank()) {
                                    parts.add("[User]: ${stripped.text.trim()}")
                                }
                            } else {
                                parts.add("[User]: $text")
                            }
                        }
                    }

                    is Message.Assistant -> {
                        val textBlocks = msg.message.content
                            .filterIsInstance<ContentBlock.Text>()
                            .map { it.text.trim() }
                            .filter { it.isNotEmpty() }
                        if (textBlocks.isNotEmpty()) {
                            parts.add("[Assistant]: ${textBlocks.joinToString("\n")}")
                        }
                        val toolCalls = msg.message.content.filterIsInstance<ContentBlock.ToolCall>()
                        if (toolCalls.isNotEmpty()) {
                            val callsStr = toolCalls.joinToString("; ") { call ->
                                "${call.name}(${call.argumentsJson})"
                            }
                            parts.add("[Assistant tool calls]: $callsStr")
                        }
                        // WHY: Thinking blocks are omitted from compaction serialization to save tokens and avoid format conflicts.
                    }

                    is Message.ToolResult -> {
                        val rawContent = when (val outcome = msg.outcome) {
                            is ToolCallOutcome.Success -> outcome.content
                            is ToolCallOutcome.Failure -> outcome.content ?: outcome.message
                            is ToolCallOutcome.Intercepted -> outcome.content ?: outcome.reason
                            is ToolCallOutcome.Interrupted -> outcome.content ?: "Interrupted"
                            is ToolCallOutcome.Unknown -> outcome.content ?: outcome.message
                        }
                        val content = truncateForSummary(rawContent, maxToolResultChars)
                        if (content.isNotBlank()) {
                            parts.add("[Tool result]: $content")
                        }
                    }
                }
            }

            return parts.joinToString("\n\n")
        }

        private fun truncateForSummary(text: String, maxChars: Int): String {
            if (text.length <= maxChars) return text
            val truncatedChars = text.length - maxChars
            return "${text.take(maxChars)}\n\n[... $truncatedChars more characters truncated]"
        }
    }

    // WHY: CancellationException propagates uncaught so canceled compactions never append to the session tree.
    suspend fun compact(
        session: Okia,
        force: Boolean = false,
        contextTokens: Long = 0L,
        contextWindow: Long = 0L,
    ): Boolean {
        val entries = session.conversation.value.history
        if (entries.isEmpty()) return false
        val history = entries.map { it.message }

        val userTurnsCount = history.count { msg ->
            msg is Message.User && SummaryBlock.strip(textOf(msg)).payload == null
        }

        val isThresholdTriggered = shouldCompact(contextTokens, contextWindow, thresholdRatio)

        if (!force && !isThresholdTriggered) {
            return false
        }

        Logger.i(
            LOG_TAG,
            "starting compaction: force=$force threshold=$isThresholdTriggered " +
                    "historySize=${history.size} userTurns=$userTurnsCount"
        )

        val previousSummary = history.mapNotNull { msg ->
            if (msg is Message.User) SummaryBlock.strip(textOf(msg)).payload?.summary else null
        }.lastOrNull()

        val conversationText = serializeConversation(history)
        if (conversationText.isBlank()) return false

        val userPrompt = CompactorPrompts.buildSummarizationUserPrompt(conversationText, previousSummary)
        val systemPrompt = CompactorPrompts.SUMMARIZATION_SYSTEM_PROMPT

        val summaryResult = runCatchingCancellable {
            summaryGenerator.generate(systemPrompt, userPrompt)
        }.getOrElse { e ->
            Logger.w(LOG_TAG, "compaction failed gracefully due to error, skipping", e)
            return false
        }

        if (summaryResult.isBlank()) {
            Logger.w(LOG_TAG, "compaction generator returned empty summary, aborting")
            return false
        }

        currentCoroutineContext().ensureActive()

        val payload = SummaryBlock.Payload(keepTurns = keepTurns, summary = summaryResult.trim())
        val blockText = SummaryBlock.block(payload)
        val checkpointMessage = Message.User(listOf(ContentBlock.Text(blockText)))

        session.append(checkpointMessage)
        Logger.i(LOG_TAG, "compaction committed successfully with keepTurns=$keepTurns")
        return true
    }

    private fun textOf(user: Message.User): String =
        user.content.filterIsInstance<ContentBlock.Text>().joinToString("\n") { it.text }
}
