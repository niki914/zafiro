package com.niki914.zafiro.api.text

// WHY: for LLM response previews only; search snippets, tool logs, and approval commands keep raw characters.
object PreviewMarkers {
    private val MARKERS = Regex("""[*#`_~>]""")

    fun strip(text: String): String = text.replace(MARKERS, "")
}
