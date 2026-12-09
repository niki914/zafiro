package com.niki914.zafiro.app.ui.chat.composable.text

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import com.niki914.zafiro.app.ui.chat.composable.spacing.ResultScrollMaxHeight
import com.niki914.zafiro.app.ui.chat.helper.rememberScrollFollowState

// WHY: consume fling delta in nested scroll so inner text flings do not propagate to the outer chat list.
private val BlockFlingScrollPropagation: NestedScrollConnection = object : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = when {
        source == NestedScrollSource.Fling -> available.copy(x = 0f)
        else -> Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(x = 0f, y = available.y)
}

@Composable
internal fun ToolResultText(
    text: String,
    style: TextStyle,
    color: Color,
    autoScrollToEnd: Boolean = false,
) {
    var overflow by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val shouldFollow by rememberScrollFollowState(
        interactionSource = scrollState.interactionSource,
        isScrollInProgress = { scrollState.isScrollInProgress },
        isAtEnd = { !scrollState.canScrollForward },
    )

    LaunchedEffect(autoScrollToEnd, shouldFollow, scrollState.maxValue) {
        if (autoScrollToEnd && shouldFollow) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = ResultScrollMaxHeight)
            .let {
                if (overflow) {
                    it
                        .nestedScroll(BlockFlingScrollPropagation)
                        .verticalScroll(scrollState)
                } else {
                    it
                }
            },
        contentAlignment = Alignment.TopStart,
    ) {
        SelectionContainer {
            Text(
                text = text,
                style = style,
                color = color,
                maxLines = if (overflow) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = overflow,
                onTextLayout = { layoutResult ->
                    if (!overflow && layoutResult.hasVisualOverflow) {
                        overflow = true
                    }
                },
            )
        }
    }
}
