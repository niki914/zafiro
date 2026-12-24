package com.niki914.zafiro.chat.compaction

import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.text.SummaryBlock

object ContextPruner {

    data class PruneResult(
        val messages: List<Message>,
        val hasCompacted: Boolean,
        val prunedCount: Int,
    )

    fun prune(history: List<Message>): PruneResult {
        if (history.isEmpty()) {
            return PruneResult(messages = history, hasCompacted = false, prunedCount = 0)
        }

        var summaryIdx = -1
        var summaryPayload: SummaryBlock.Payload? = null

        for (i in history.indices.reversed()) {
            val msg = history[i]
            if (msg is Message.User) {
                val payload = summaryPayloadOf(msg)
                if (payload != null) {
                    summaryIdx = i
                    summaryPayload = payload
                    break
                }
            }
        }

        if (summaryIdx == -1 || summaryPayload == null) {
            return PruneResult(messages = history, hasCompacted = false, prunedCount = 0)
        }

        val keepTurns = summaryPayload.keepTurns
        var keepStartIndex = summaryIdx

        if (keepTurns > 0) {
            var userCount = 0
            for (i in summaryIdx - 1 downTo 0) {
                val msg = history[i]
                if (msg is Message.User) {
                    if (summaryPayloadOf(msg) != null) {
                        // WHY: never cross an earlier summary checkpoint when counting keepTurns so older compacted history stays excluded.
                        keepStartIndex = i + 1
                        break
                    }
                    userCount++
                    keepStartIndex = i
                    if (userCount == keepTurns) {
                        break
                    }
                }
            }
        }

        val summaryMessage = history[summaryIdx]
        val keptMessages = history.subList(keepStartIndex, summaryIdx)
        val subsequentMessages = history.subList(summaryIdx + 1, history.size)

        val pruned = ArrayList<Message>(1 + keptMessages.size + subsequentMessages.size).apply {
            add(summaryMessage)
            addAll(keptMessages)
            addAll(subsequentMessages)
        }

        return PruneResult(
            messages = pruned,
            hasCompacted = true,
            prunedCount = keepStartIndex,
        )
    }

    private fun summaryPayloadOf(message: Message.User): SummaryBlock.Payload? {
        val text = message.content.filterIsInstance<ContentBlock.Text>().joinToString("\n") { it.text }
        return SummaryBlock.strip(text).payload
    }
}
