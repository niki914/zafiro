package com.niki914.zafiro.app.conversation

import com.niki914.logging.Logger
import com.niki914.zafiro.conversation.ConversationSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ConversationSearchRepo {
    private const val LOG_TAG = "niki914_zafiro_ConversationSearchRepo"

    suspend fun searchConversations(query: String): List<ConversationSearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val startedAtMs = System.currentTimeMillis()
        val dao = ConversationRepo.dao()
        val branches = dao.listLatestBranches().map { with(ConversationRepo) { it.toSummary() } }
        val matchingEntries = dao.searchEntries(trimmed)
        val entriesByConversationId = matchingEntries.groupBy { it.conversationId }

        val results = branches.mapNotNull { summary ->
            val titleMatches = summary.title.contains(trimmed, ignoreCase = true)
            var matchedSnippet: String? = null
            var bodyMatches = false

            val candidateEntries = entriesByConversationId[summary.id].orEmpty()
            for (entryEntity in candidateEntries) {
                val entry = with(ConversationRepo) { entryEntity.toConversationEntry() } ?: continue
                val cleanText = ConversationFormatter.previewTextOf(entry.message)
                if (cleanText.contains(trimmed, ignoreCase = true)) {
                    matchedSnippet = SearchSnippetHelper.extractSnippet(cleanText, trimmed)
                    bodyMatches = true
                    break
                }
            }

            if (!bodyMatches && summary.lastMessagePreview.contains(trimmed, ignoreCase = true)) {
                matchedSnippet = SearchSnippetHelper.extractSnippet(summary.lastMessagePreview, trimmed)
                bodyMatches = true
            }

            if (titleMatches || bodyMatches) {
                ConversationSearchResult(
                    summary = summary,
                    matchedSnippet = matchedSnippet,
                    matchedInTitle = titleMatches,
                    matchedInBody = bodyMatches,
                )
            } else {
                null
            }
        }

        Logger.d(
            LOG_TAG,
            "searchConversations query=\"$trimmed\" totalBranches=${branches.size} " +
                    "matchingEntries=${matchingEntries.size} results=${results.size} " +
                    "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
        )
        results
    }
}
