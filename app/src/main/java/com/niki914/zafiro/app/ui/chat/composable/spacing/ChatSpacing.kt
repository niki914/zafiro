package com.niki914.zafiro.app.ui.chat.composable.spacing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val LocalChatSpacingDebug = compositionLocalOf { false }

internal val UserAttachmentToTextGap: Dp = 8.dp
internal val ContinuousUserBubbleGap: Dp = 3.dp
internal val UserBubbleToActionGap: Dp = 6.dp
internal val UserToAssistantGap: Dp = BlockSpacing
internal val AssistantSectionGap: Dp = BlockSpacing
internal val AssistantToActionGap: Dp = 6.dp
internal val TurnSeparatorGap: Dp = 24.dp

@Composable
private fun ChatSpacingSlot(
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val isDebug = LocalChatSpacingDebug.current
    if (!isDebug) {
        Spacer(
            modifier = modifier
                .fillMaxWidth()
                .height(height),
        )
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .background(Color.Black),
        )
    }
}

@Composable
fun UserAttachmentToTextSpacing(modifier: Modifier = Modifier) {
    ChatSpacingSlot(height = UserAttachmentToTextGap, modifier = modifier)
}

@Composable
fun ContinuousUserBubbleSpacing(modifier: Modifier = Modifier) {
    ChatSpacingSlot(height = ContinuousUserBubbleGap, modifier = modifier)
}

@Composable
fun UserBubbleToActionSpacing(modifier: Modifier = Modifier) {
    ChatSpacingSlot(height = UserBubbleToActionGap, modifier = modifier)
}

@Composable
fun UserToAssistantSpacing(modifier: Modifier = Modifier) {
    ChatSpacingSlot(height = UserToAssistantGap, modifier = modifier)
}

@Composable
fun AssistantSectionSpacing(modifier: Modifier = Modifier) {
    ChatSpacingSlot(height = AssistantSectionGap, modifier = modifier)
}

@Composable
fun AssistantToActionSpacing(modifier: Modifier = Modifier) {
    ChatSpacingSlot(height = AssistantToActionGap, modifier = modifier)
}

@Composable
fun TurnSeparatorSpacing(modifier: Modifier = Modifier) {
    ChatSpacingSlot(height = TurnSeparatorGap, modifier = modifier)
}
