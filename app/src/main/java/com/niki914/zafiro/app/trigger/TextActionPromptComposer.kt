package com.niki914.zafiro.app.trigger

// WHY: output is user-visible (no hidden <zfr-*> block), placing NOTE context first, quoted selection next, and template last.
object TextActionPromptComposer {

    private const val NOTE_LINE = "> [NOTE]: The text below was copied from another app."
    private const val CAPTURE_FAILED_NOTE_LINE =
        "> [NOTE]: Zafiro's screen capture failed; no screenshot is attached."

    fun compose(
        template: String,
        selectedText: String?,
        captureFailed: Boolean = false,
        captureFailure: String? = null,
    ): String {
        val notes = buildList {
            if (captureFailed) {
                val detail = captureFailure?.takeIf { it.isNotBlank() }
                add(if (detail == null) CAPTURE_FAILED_NOTE_LINE else "$CAPTURE_FAILED_NOTE_LINE $detail")
            }
            if (!selectedText.isNullOrBlank()) add(NOTE_LINE)
        }
        if (notes.isEmpty()) return template.trim()
        val body = if (selectedText.isNullOrBlank()) {
            notes
        } else {
            val quoted = selectedText.trim().lineSequence()
                .joinToString("\n") { line -> "> $line" }
            notes + ">" + quoted
        }
        return body.joinToString("\n") + "\n\n${template.trim()}"
    }
}
