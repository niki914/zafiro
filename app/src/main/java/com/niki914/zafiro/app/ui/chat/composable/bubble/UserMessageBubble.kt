package com.niki914.zafiro.app.ui.chat.composable.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.niki914.uikit.infra.shape.G2FieldShape
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.viewer.LocalViewerOpener
import com.niki914.zafiro.app.ui.viewer.ViewerContent

enum class UserBubblePosition {
    Single,
    GroupFirst,
    GroupMid,
    GroupLast,
}

private val UserBubbleInnerCorner = 2.dp
internal val UserBubbleCornerRadius = 24.dp

@Composable
fun UserMessageBubble(
    text: String,
    modifier: Modifier = Modifier,
    position: UserBubblePosition = UserBubblePosition.Single,
    maxHeight: Dp = Dp.Unspecified,
) {
    val colorScheme = MaterialTheme.colorScheme
    val bubbleBg = colorScheme.primary.copy(alpha = 0.18f)
    // WHY: composite bubbleBg over background so the overflow fade gradient has an opaque stop matching the rendered bubble.
    val actualBubbleBg = remember(bubbleBg, colorScheme.background) {
        bubbleBg.compositeOver(colorScheme.background)
    }
    val bubbleShape = when (position) {
        UserBubblePosition.Single -> G2FieldShape(
            topStart = 24.dp,
            topEnd = 24.dp,
            bottomEnd = 0.dp,
            bottomStart = 24.dp,
        )

        UserBubblePosition.GroupFirst -> G2FieldShape(
            topStart = 24.dp,
            topEnd = 24.dp,
            bottomEnd = UserBubbleInnerCorner,
            bottomStart = 24.dp,
        )

        UserBubblePosition.GroupMid -> G2FieldShape(
            topStart = 24.dp,
            topEnd = UserBubbleInnerCorner,
            bottomEnd = UserBubbleInnerCorner,
            bottomStart = 24.dp,
        )

        UserBubblePosition.GroupLast -> G2FieldShape(
            topStart = 24.dp,
            topEnd = UserBubbleInnerCorner,
            bottomEnd = 0.dp,
            bottomStart = 24.dp,
        )
    }
    val hasTail = position == UserBubblePosition.Single || position == UserBubblePosition.GroupLast
    val isHeightCapped = maxHeight != Dp.Unspecified && maxHeight > 0.dp

    var hasVisualOverflow by remember(text, maxHeight) { mutableStateOf(false) }

    val textStyle = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val singleLineHeightPx = remember(textStyle, density) {
        with(density) {
            if (textStyle.lineHeight.isSpecified) {
                textStyle.lineHeight.toPx()
            } else {
                24.dp.toPx()
            }
        }
    }
    val verticalPaddingPx = with(density) { 24.dp.toPx() }
    val maxLines = remember(isHeightCapped, maxHeight, density, singleLineHeightPx) {
        if (isHeightCapped && singleLineHeightPx > 0) {
            val availableHeightPx = with(density) { maxHeight.toPx() } - verticalPaddingPx
            (availableHeightPx / singleLineHeightPx).toInt().coerceAtLeast(1)
        } else {
            Int.MAX_VALUE
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterEnd,
    ) {
        val bubbleModifier = Modifier
            .widthIn(max = maxWidth * 0.82f)
            .then(if (hasTail) Modifier.drawBehind { drawUserBubbleTail(bubbleBg) } else Modifier)
            .clip(bubbleShape)
            .background(bubbleBg, bubbleShape)

        Box(
            modifier = bubbleModifier,
            contentAlignment = Alignment.CenterEnd,
        ) {
            SelectionContainer(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Text(
                    text = text,
                    style = textStyle,
                    color = colorScheme.onSurface,
                    textAlign = TextAlign.Start,
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layoutResult ->
                        if (isHeightCapped) {
                            val overflow = layoutResult.hasVisualOverflow ||
                                (layoutResult.lineCount > 0 && layoutResult.isLineEllipsized(layoutResult.lineCount - 1))
                            if (hasVisualOverflow != overflow) {
                                hasVisualOverflow = overflow
                            }
                        }
                    },
                )
            }

            val openViewer = LocalViewerOpener.current

            if (isHeightCapped && hasVisualOverflow) {
                val transparentBg = actualBubbleBg.copy(alpha = 0f)
                val mirrorFade = LocalLayoutDirection.current == LayoutDirection.Rtl

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(with(density) { singleLineHeightPx.toDp() } + 12.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    transparentBg,
                                    actualBubbleBg.copy(alpha = 0.5f),
                                    actualBubbleBg,
                                ).let { colors -> if (mirrorFade) colors.asReversed() else colors }
                            )
                        )
                )

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    transparentBg,
                                    actualBubbleBg,
                                ).let { colors -> if (mirrorFade) colors.asReversed() else colors }
                            )
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { openViewer(ViewerContent.Text(text)) },
                        )
                        .padding(start = 24.dp, end = 18.dp, bottom = 12.dp, top = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ui_action_view),
                        color = colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    )
                }
            }
        }
    }
}

// WHY: tail path is authored for physical right and mirrored horizontally around bubble center in RTL.
private fun DrawScope.drawUserBubbleTail(color: Color) {
    val w = size.width
    val h = size.height
    val tw = 5.dp.toPx()
    val th = 8.dp.toPx()
    val rTop = 4.dp.toPx()
    val rBot = UserBubbleInnerCorner.toPx()
    val path = Path().apply {
        moveTo(w, h)
        lineTo(w + tw - rBot, h)
        quadraticTo(w + tw, h, w + tw, h - rBot)
        lineTo(w + tw, h - th + rTop)
        quadraticTo(w + tw, h - th, w + tw - rTop, h - th)
        lineTo(w, h - th)
        close()
    }
    if (layoutDirection == LayoutDirection.Rtl) {
        scale(scaleX = -1f, scaleY = 1f) {
            drawPath(path, color)
        }
    } else {
        drawPath(path, color)
    }
}
