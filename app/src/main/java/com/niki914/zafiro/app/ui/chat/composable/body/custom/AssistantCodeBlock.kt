package com.niki914.zafiro.app.ui.chat.composable.body.custom

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.LocalMarkdownPadding
import com.mikepenz.markdown.compose.elements.MarkdownCodeBackground
import com.niki914.zafiro.app.ui.chat.helper.CopyBtnGap
import com.niki914.zafiro.app.ui.chat.helper.CopyBtnSize
import com.niki914.zafiro.app.ui.chat.helper.MiniCopyButton
import com.niki914.zafiro.app.ui.chat.helper.OutputBtnInset

@Composable
internal fun AssistantCodeBlock(
    code: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val backgroundCodeColor = LocalMarkdownColors.current.codeBackground
    val surfaceColor = MaterialTheme.colorScheme.surface
    // WHY: composite codeBackground over surface because the fade gradient needs an opaque stop matching the rendered card.
    val actualBackgroundColor = remember(backgroundCodeColor, surfaceColor) {
        backgroundCodeColor.compositeOver(surfaceColor)
    }

    val codeBackgroundCornerSize = LocalMarkdownDimens.current.codeBackgroundCornerSize
    val codeBlockPadding = LocalMarkdownPadding.current.codeBlock
    val isNotBlank = remember(code) { code.isNotBlank() }
    val shape = RoundedCornerShape(codeBackgroundCornerSize)
    val textColor = style.color.takeOrElse { LocalMarkdownColors.current.text }

    // WHY: force LTR so code stays left-aligned and the copy button stays top-right under RTL layouts.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        MarkdownCodeBackground(
            color = backgroundCodeColor,
            shape = shape,
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            showHeader = false,
            code = code,
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = code,
                    color = textColor,
                    style = style,
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(codeBlockPadding)
                        .padding(end = if (isNotBlank) OutputBtnInset else 0.dp),
                )

                if (isNotBlank) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .width(CopyBtnSize + 16.dp)
                            .height(CopyBtnSize + 8.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color.Transparent,
                                        actualBackgroundColor.copy(alpha = 0.85f),
                                        actualBackgroundColor,
                                    )
                                )
                            ),
                    )

                    MiniCopyButton(
                        text = code,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = CopyBtnGap, end = CopyBtnGap),
                    )
                }
            }
        }
    }
}
