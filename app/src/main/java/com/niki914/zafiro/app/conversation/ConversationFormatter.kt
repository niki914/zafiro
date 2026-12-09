package com.niki914.zafiro.app.conversation

import com.niki914.logging.Logger
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.MessageEntry
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.message.contextTokens
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.api.model.ConversationTurn
import com.niki914.zafiro.api.model.ToolInvocation
import com.niki914.zafiro.api.model.ToolOutcome
import com.niki914.zafiro.api.model.TurnBlock
import com.niki914.zafiro.api.text.FilesBlock
import com.niki914.zafiro.api.text.PreviewMarkers
import com.niki914.zafiro.api.text.SummaryBlock
import com.niki914.zafiro.business.agent.blockIdAt
import com.niki914.zafiro.business.agent.turnIdAt

enum class ConversationOriginKind {
    Regenerate,
    Fork,
    Rewind,
}

data class ParsedConversationTitle(
    val cleanTitle: String,
    val originKind: ConversationOriginKind?,
)

object ConversationFormatter {
    private const val LOG_TAG = "niki914_zafiro_ConversationFormatter"
    private const val MAX_TITLE_LENGTH = 40
    private const val MAX_PREVIEW_LENGTH = 120
    private const val ELLIPSIS = "..."
    const val COMPACTED_PREVIEW_TEXT = "Conversation compacted"

    private val REGENERATE_KEYWORDS = setOf(
        "Regenerate",
        "Regenerated",
        "Regenerar",
        "Regenerado",
        "重新生成",
        "重新產生",
        "再生成",
    )

    private val FORK_KEYWORDS = setOf(
        "Fork",
        "Forked",
        "派生",
        "分支",
    )

    private val REWIND_KEYWORDS = setOf(
        "Rewind",
        "倒回",
        "回退",
    )

    private val ALL_PREFIX_KEYWORDS = (REGENERATE_KEYWORDS + FORK_KEYWORDS + REWIND_KEYWORDS)
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }

    // WHY: match only middle-dot/colon delimiters so dots in filenames are not treated as prefixes.
    private val PREFIX_REGEX = Regex(
        """^\s*($ALL_PREFIX_KEYWORDS)\s*[·•:：]\s*""",
        RegexOption.IGNORE_CASE,
    )

    private const val UNPAIRED_TOOL_REASON = ""

    fun titleFromFirstInput(firstUserInput: String): String {
        return firstUserInput.trim().take(MAX_TITLE_LENGTH)
    }

    fun parseDisplayTitle(rawTitle: String): ParsedConversationTitle {
        var remainder = rawTitle.trim()
        var firstKind: ConversationOriginKind? = null

        while (true) {
            val match = PREFIX_REGEX.find(remainder) ?: break
            if (match.range.first != 0) break

            val keyword = match.groupValues[1]
            if (firstKind == null) {
                firstKind = when {
                    REGENERATE_KEYWORDS.any {
                        keyword.equals(
                            it,
                            ignoreCase = true
                        )
                    } -> ConversationOriginKind.Regenerate

                    FORK_KEYWORDS.any {
                        keyword.equals(
                            it,
                            ignoreCase = true
                        )
                    } -> ConversationOriginKind.Fork

                    REWIND_KEYWORDS.any {
                        keyword.equals(
                            it,
                            ignoreCase = true
                        )
                    } -> ConversationOriginKind.Rewind

                    else -> null
                }
            }
            remainder = remainder.substring(match.range.last + 1).trimStart()
        }

        return ParsedConversationTitle(
            cleanTitle = remainder.trim(),
            originKind = firstKind,
        )
    }

    fun sanitizeDisplayTitle(rawTitle: String): String {
        return parseDisplayTitle(rawTitle).cleanTitle
    }

    fun previewFromText(text: String): String {
        val flattened = PreviewMarkers.strip(text).replace(Regex("""\s+"""), " ").trim()
        if (flattened.length <= MAX_PREVIEW_LENGTH) return flattened
        return flattened.take(MAX_PREVIEW_LENGTH) + ELLIPSIS
    }

    fun previewFromEntries(entries: List<ConversationEntry>): String {
        val text = entries.asReversed().firstNotNullOfOrNull { entry ->
            previewTextOf(entry.message).takeIf { it.isNotEmpty() }
        }.orEmpty()
        return previewFromText(text)
    }

    fun previewFromMessages(messages: List<MessageEntry>): String {
        val text = messages.asReversed().firstNotNullOfOrNull { entry ->
            previewTextOf(entry.message).takeIf { it.isNotEmpty() }
        }.orEmpty()
        return previewFromText(text)
    }

    internal fun previewTextOf(message: Message?): String {
        val text = when (message) {
            // WHY: strip injected blocks so machine markup (<zfr-files>/<zfr-summary>) does not leak into list previews.
            is Message.User -> {
                val raw = message.textBlocks().joinToString("\n")
                val summaryStripped = SummaryBlock.strip(raw)
                if (summaryStripped.payload != null) {
                    val remainingText = FilesBlock.strip(summaryStripped.text).text.trim()
                    if (remainingText.isEmpty()) COMPACTED_PREVIEW_TEXT else remainingText
                } else {
                    FilesBlock.strip(raw).text
                }
            }
            is Message.Assistant -> message.message.textBlocks().joinToString("\n")
            else -> ""
        }
        return text.trim()
    }

    // WHY: fall back to the last entry when leafId is null per OKIA recovery semantics.
    fun projectLeaf(entries: List<ConversationEntry>, leafId: String?): List<ConversationEntry> {
        if (entries.isEmpty()) return emptyList()
        val byId = entries.associateBy { it.id }
        val target = leafId ?: entries.lastOrNull()?.id
        val visited = HashSet<String>()
        val chain = buildList {
            var cursor = byId[target]
            while (cursor != null) {
                if (!visited.add(cursor.id)) {
                    Logger.w(LOG_TAG, "cycle detected in projectLeaf at entryId=${cursor.id}")
                    break
                }
                add(cursor)
                cursor = cursor.parentId?.let(byId::get)
            }
        }
        return chain.reversed()
    }

    fun toConversation(snapshot: SessionSnapshot): Conversation {
        val startedAtMs = System.currentTimeMillis()
        val history = projectLeaf(snapshot.entries, snapshot.leafId)
        val turns = mutableListOf<ConversationTurn>()
        var contextTokens: Long? = null

        history.forEach { entry ->
            when (val message = entry.message) {
                is Message.User -> {
                    // WHY: strip injected blocks for display; compacted checkpoints become divider turns with hidden summary text.
                    val rawText = message.textBlocks().joinToString("\n")
                    val summaryStripped = SummaryBlock.strip(rawText)
                    if (summaryStripped.payload != null) {
                        turns += ConversationTurn(
                            id = turnIdAt(turns.size),
                            userText = "",
                            isCompactedDivider = true,
                        )
                    } else {
                        val stripped = FilesBlock.strip(rawText)
                        turns += ConversationTurn(
                            id = turnIdAt(turns.size),
                            userText = stripped.text,
                            images = message.content.filterIsInstance<ContentBlock.Image>()
                                .map { Attachment(path = it.path, mimeType = it.mimeType) },
                            files = stripped.files,
                            isCompactedDivider = false,
                        )
                    }
                }

                is Message.Assistant -> {
                    message.message.usage?.contextTokens?.let { contextTokens = it }
                    val target = turns.lastOrNull()
                    if (target == null) {
                        // WHY: discard orphan assistant entries with no preceding user turn instead of creating an empty turn.
                        Logger.w(
                            LOG_TAG,
                            "assistant entry skipped entryId=${entry.id} reason=noUserTurn",
                        )
                    } else {
                        turns[turns.lastIndex] =
                            target.appendAssistantContent(message.message, turns.lastIndex)
                    }
                }

                is Message.ToolResult -> {
                    val target = turns.lastOrNull() ?: return@forEach
                    turns[turns.lastIndex] = target.applyToolOutcome(message)
                }
            }
        }

        return Conversation(
            id = ConversationId(snapshot.id),
            turns = turns,
            contextTokens = contextTokens,
        ).also { assembled ->
            Logger.i(
                LOG_TAG,
                "assemble conversation entries=${history.size} turns=${assembled.turns.size} " +
                        "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
        }
    }

    // WHY: preserve assistant.content order (not grouped by type) so index-based block ids match stream reduction.
    private fun ConversationTurn.appendAssistantContent(
        assistant: AssistantMessage,
        turnIndex: Int,
    ): ConversationTurn {
        var result = this
        assistant.content.forEach { block ->
            result = when (block) {
                is ContentBlock.Thinking -> {
                    if (block.text.isBlank()) {
                        result
                    } else {
                        result.copy(
                            blocks = result.blocks + TurnBlock.Thinking(
                                id = blockIdAt(turnIndex, result.blocks.size),
                                text = block.text,
                                isComplete = true,
                            ),
                        )
                    }
                }

                is ContentBlock.Text -> {
                    if (block.text.isBlank()) {
                        result
                    } else {
                        result.appendText(
                            text = block.text,
                            id = blockIdAt(turnIndex, result.blocks.size),
                        )
                    }
                }

                is ContentBlock.ToolCall -> result.copy(
                    blocks = result.blocks + TurnBlock.Tool(
                        id = blockIdAt(turnIndex, result.blocks.size),
                        invocation = ToolInvocation(
                            id = block.id,
                            name = block.name,
                            label = block.name,
                            argumentsJson = block.argumentsJson,
                        ),
                        // WHY: default to Failed; applyToolOutcome overwrites when a matching ToolResult exists.
                        outcome = ToolOutcome.Failed(message = UNPAIRED_TOOL_REASON),
                    ),
                )

                is ContentBlock.Image -> result
            }
        }
        return result
    }

    private fun ConversationTurn.appendText(text: String, id: String): ConversationTurn {
        val last = blocks.lastOrNull()
        return if (last is TurnBlock.Text) {
            copy(blocks = blocks.dropLast(1) + last.copy(text = last.text + text))
        } else {
            copy(blocks = blocks + TurnBlock.Text(id = id, text = text))
        }
    }

    private fun ConversationTurn.applyToolOutcome(message: Message.ToolResult): ConversationTurn {
        val index = blocks.indexOfLast { block ->
            block is TurnBlock.Tool && block.invocation.matches(message.callId)
        }
        if (index == -1) return this
        val block = blocks[index] as TurnBlock.Tool
        return copy(
            blocks = blocks.toMutableList().also {
                it[index] = block.copy(outcome = message.outcome.toToolOutcome())
            },
        )
    }

    private fun ToolInvocation.matches(callId: String): Boolean = id == callId

    private fun ToolCallOutcome.toToolOutcome(): ToolOutcome = when (this) {
        is ToolCallOutcome.Success -> ToolOutcome.Succeeded(
            resultText = content,
            images = images.map { Attachment(it.path, it.mimeType) },
        )

        is ToolCallOutcome.Failure -> ToolOutcome.Failed(message = message, resultText = content)
        is ToolCallOutcome.Intercepted -> if (isError) {
            ToolOutcome.Failed(message = reason, resultText = content)
        } else {
            ToolOutcome.Succeeded(resultText = content)
        }

        is ToolCallOutcome.Interrupted -> ToolOutcome.Failed(
            message = "Interrupted",
            resultText = content
        )

        is ToolCallOutcome.Unknown -> ToolOutcome.Failed(message = message, resultText = content)
    }

    private fun Message.User.textBlocks(): List<String> =
        content.filterIsInstance<ContentBlock.Text>().map { it.text }

    private fun AssistantMessage.textBlocks(): List<String> =
        content.filterIsInstance<ContentBlock.Text>().map { it.text }
}
