package com.niki914.zafiro.app.ui.chat.composable.text

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hrm.latex.renderer.LatexAutoWrap
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import com.hrm.latex.renderer.model.LatexThemeColors
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.elements.MarkdownParagraph
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.MarkdownInlineContent
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownInlineContent
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes

// WHY: markdown-renderer 0.41.0 drops GFM INLINE_MATH/BLOCK_MATH nodes by default and does not parse \(...\)/\[...\].
@Composable
internal fun rememberMathAnnotator(): MarkdownAnnotator = remember {
    markdownAnnotator { content, child ->
        when (child.type) {
            GFMElementTypes.INLINE_MATH -> {
                val raw = child.getTextInNode(content).toString()
                val latex = raw.removeSurrounding("$", "$")
                if (looksLikeMath(latex)) {
                    appendInlineContent(mathPlaceholderId(MathFormula(latex, false)), latex)
                } else {
                    append(raw)
                }
                true
            }

            GFMElementTypes.BLOCK_MATH -> {
                val raw = child.getTextInNode(content).toString()
                val latex = raw.removeSurrounding("$$", "$$").trim()
                if (looksLikeMath(latex)) {
                    appendInlineContent(mathPlaceholderId(MathFormula(latex, true)), latex)
                } else {
                    append(raw)
                }
                true
            }

            MarkdownTokenTypes.TEXT -> {
                if (child.parent?.type == MarkdownElementTypes.CODE_SPAN) {
                    false
                } else {
                    appendParenMath(child.getTextInNode(content).toString())
                }
            }

            else -> false
        }
    }
}

private fun AnnotatedString.Builder.appendParenMath(raw: String): Boolean {
    var consumed = false
    var cursor = 0
    for (match in findParenMath(raw)) {
        if (!looksLikeMath(match.latex)) continue
        append(raw.substring(cursor, match.start))
        appendInlineContent(mathPlaceholderId(MathFormula(match.latex, match.display)), match.latex)
        cursor = match.end
        consumed = true
    }
    if (!consumed) return false
    append(raw.substring(cursor))
    return true
}

private data class ParenMath(val start: Int, val end: Int, val latex: String, val display: Boolean)

private fun findParenMath(raw: String): List<ParenMath> {
    val found = mutableListOf<ParenMath>()
    var i = 0
    while (i < raw.length - 1) {
        if (raw[i] == '\\' && (raw[i + 1] == '(' || raw[i + 1] == '[') && !isEscaped(raw, i)) {
            val display = raw[i + 1] == '['
            val close = if (display) "\\]" else "\\)"
            val end = findUnescaped(raw, close, i + 2)
            if (end >= 0) {
                found += ParenMath(i, end + 2, raw.substring(i + 2, end), display)
                i = end + 2
                continue
            }
        }
        i++
    }
    return found
}

// WHY: unmeasurable formulas (e.g. mid-stream incomplete LaTeX) are omitted so placeholders fall back to raw source text.
@Composable
internal fun rememberMathInlineContent(text: String): MarkdownInlineContent {
    val measurer = rememberLatexMeasurer()
    val inlineConfig = rememberMathLatexConfig(display = false)
    val displayConfig = rememberMathLatexConfig(display = true)
    val isDarkTheme = isSystemInDarkTheme()
    val entries = remember(text, measurer, inlineConfig, displayConfig, isDarkTheme) {
        collectMathFormulas(text).mapNotNull { formula ->
            val rendered = measurer.inlineContent(
                latex = formula.latex,
                config = if (formula.display) displayConfig else inlineConfig,
                isDarkTheme = isDarkTheme,
            ) ?: return@mapNotNull null
            mathPlaceholderId(formula) to rendered
        }.toMap()
    }
    return markdownInlineContent(entries)
}

@Composable
internal fun rememberMathLatexConfig(display: Boolean): LatexConfig {
    val scale = LocalMarkdownScale.current
    val onSurface = MaterialTheme.colorScheme.onSurface
    return remember(scale, onSurface, display) {
        LatexConfig(
            fontSize = ((if (display) 20f else 17f) * scale).sp,
            theme = LatexTheme.auto(
                light = LatexThemeColors(color = onSurface, backgroundColor = Color.Transparent),
                dark = LatexThemeColors(color = onSurface, backgroundColor = Color.Transparent),
            ),
        )
    }
}

@Composable
internal fun MathParagraph(model: MarkdownComponentModel) {
    val displayConfig = rememberMathLatexConfig(display = true)
    val block = singleBlockMath(model)
    if (block == null) {
        MarkdownParagraph(model.content, model.node, style = model.typography.paragraph)
        return
    }
    if (looksLikeMath(block.latex)) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            LatexAutoWrap(latex = block.latex, config = displayConfig)
        }
    } else {
        // WHY: default annotator silently drops BLOCK_MATH nodes; render non-math $$...$$ as literal text.
        Text(text = block.raw, style = model.typography.paragraph)
    }
}

private data class BlockMath(val raw: String, val latex: String)

private fun singleBlockMath(model: MarkdownComponentModel): BlockMath? {
    val children = model.node.children
    if (children.size != 1) return null
    val block = children[0]
    if (block.type != GFMElementTypes.BLOCK_MATH) return null
    val raw = block.getTextInNode(model.content).toString()
    return BlockMath(raw = raw, latex = raw.removeSurrounding("$$", "$$").trim())
}
