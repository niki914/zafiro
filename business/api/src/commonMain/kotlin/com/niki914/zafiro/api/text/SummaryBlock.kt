package com.niki914.zafiro.api.text

object SummaryBlock {

    const val TAG = "summary"

    const val PREFIX_KEEP_TURNS = "keep-turns:"

    const val TAG_SUMMARY_OPEN = "<summary>"

    const val TAG_SUMMARY_CLOSE = "</summary>"

    // WHY: prompt text for the LLM; must remain unlocalized.
    const val PROMPT_INTRO = "The conversation history before this point was compacted into the following summary:"

    data class Payload(
        val keepTurns: Int,
        val summary: String,
    )

    fun block(payload: Payload): String {
        require(payload.keepTurns >= 0) { "keepTurns must be non-negative: ${payload.keepTurns}" }
        val body = buildString {
            append(PREFIX_KEEP_TURNS).append(' ').append(payload.keepTurns).append("\n\n")
            append(PROMPT_INTRO).append('\n')
            append(TAG_SUMMARY_OPEN).append('\n')
            append(payload.summary.trim())
            append('\n').append(TAG_SUMMARY_CLOSE)
        }
        return TurnTextComposer.wrapBlock(TAG, body)
    }

    fun parse(body: String): Payload? {
        val lines = body.lines()
        val keepTurnsLine = lines.firstOrNull { it.startsWith(PREFIX_KEEP_TURNS) } ?: return null
        val keepTurns = keepTurnsLine.removePrefix(PREFIX_KEEP_TURNS).trim().toIntOrNull() ?: return null
        if (keepTurns < 0) return null

        val startSummary = lines.indexOfFirst { it.trim() == TAG_SUMMARY_OPEN }
        val endSummary = lines.indexOfLast { it.trim() == TAG_SUMMARY_CLOSE }
        if (startSummary == -1 || endSummary == -1 || endSummary <= startSummary) return null

        val summary = lines.subList(startSummary + 1, endSummary).joinToString("\n").trim()
        return Payload(keepTurns = keepTurns, summary = summary)
    }

    data class Stripped(val text: String, val payload: Payload?)

    fun strip(text: String): Stripped {
        val cut = TurnTextComposer.cutLeadingBlocks(text)
        return Stripped(text = cut.text, payload = of(cut.blocks))
    }

    fun of(blocks: List<TurnTextComposer.Block>): Payload? =
        blocks.firstOrNull { it.tag == TAG }?.let { parse(it.body) }

    fun hasBlock(text: String): Boolean = strip(text).payload != null
}
