package com.niki914.zafiro.app.ui.chat.composable

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.niki914.zafiro.app.ui.chat.composable.section.SectionList
import com.niki914.zafiro.app.ui.chat.model.TurnSection
import com.niki914.zafiro.app.ui.chat.model.TurnUiModel
import com.niki914.zafiro.app.ui.chat.composable.action.PendingSteeringActionRow
import com.niki914.zafiro.app.ui.chat.composable.action.TurnActionRow
import com.niki914.zafiro.app.ui.chat.composable.attachment.HomeChatAttachmentRow
import com.niki914.zafiro.app.ui.chat.composable.bubble.UserBubbleCornerRadius
import com.niki914.zafiro.app.ui.chat.composable.bubble.UserBubblePosition
import com.niki914.zafiro.app.ui.chat.composable.bubble.UserMessageBubble
import com.niki914.zafiro.app.ui.chat.composable.spacing.AssistantToActionSpacing
import com.niki914.zafiro.app.ui.chat.composable.spacing.TurnSeparatorSpacing
import com.niki914.zafiro.app.ui.chat.composable.spacing.UserAttachmentToTextSpacing
import com.niki914.zafiro.app.ui.chat.composable.spacing.UserBubbleToActionSpacing
import com.niki914.zafiro.app.ui.chat.composable.spacing.UserToAssistantSpacing
import com.niki914.zafiro.app.ui.model.home.ActionSource
import com.niki914.zafiro.app.ui.model.home.HomePendingSteering
import com.niki914.zafiro.app.ui.model.home.MessageActionsDisplay

internal const val PENDING_STEERING_BUBBLE_ALPHA = 0.45f
private const val PROMOTED_STEERING_FADE_MS = 220
private const val PENDING_STEERING_ENTER_MS = 180

@Composable
internal fun TurnItem(
    turn: TurnUiModel,
    userBubblePosition: UserBubblePosition = UserBubblePosition.Single,
    isUserGroupTail: Boolean = true,
    userRowEligible: Boolean = true,
    userGroupTappable: Boolean = true,
    userGroupText: String = turn.userText,
    showUserActionRow: Boolean = false,
    showAgentActionRow: Boolean = false,
    canToggleAgentAction: Boolean = true,
    actionsDisplay: MessageActionsDisplay = MessageActionsDisplay.OnTap,
    onContentTap: () -> Unit = {},
    onToggleUserAction: () -> Unit = {},
    onToggleAgentAction: () -> Unit = {},
    onCopyText: (String) -> Unit = {},
    onReGenerate: () -> Unit = {},
    onFork: () -> Unit = {},
    onRewind: () -> Unit = {},
    branchIndex: Int = 1,
    branchCount: Int = 1,
    onSwitchBranch: (Int) -> Unit = {},
    safeZoneMinHeight: Dp = 0.dp,
    userMessageMaxHeight: Dp = Dp.Unspecified,
    promotedFromSteering: Boolean = false,
    onContentHeightChanged: ((Int) -> Unit)? = null,
    pendingSteeringContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val alwaysVisible = actionsDisplay == MessageActionsDisplay.Always
    val rootModifier = if (safeZoneMinHeight > 0.dp) {
        modifier.fillMaxWidth().heightIn(min = safeZoneMinHeight)
    } else {
        modifier.fillMaxWidth()
    }
    val userBubbleAlpha = remember(turn.id) {
        Animatable(if (promotedFromSteering) PENDING_STEERING_BUBBLE_ALPHA else 1f)
    }
    LaunchedEffect(turn.id, promotedFromSteering) {
        if (promotedFromSteering && userBubbleAlpha.value < 1f) {
            userBubbleAlpha.animateTo(1f, animationSpec = tween(durationMillis = PROMOTED_STEERING_FADE_MS))
        }
    }
    val contentModifier = if (onContentHeightChanged != null) {
        Modifier
            .fillMaxWidth()
            .onSizeChanged { onContentHeightChanged(it.height) }
    } else {
        Modifier.fillMaxWidth()
    }

    Column(modifier = rootModifier) {
        Column(modifier = contentModifier) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = userBubbleAlpha.value },
            ) {
                val hasAttachments = turn.userImages.isNotEmpty() || turn.userFiles.isNotEmpty()
                if (hasAttachments) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        HomeChatAttachmentRow(
                            images = turn.userImages,
                            files = turn.userFiles,
                            cardSize = 120.dp,
                            cornerRadius = UserBubbleCornerRadius,
                            modifier = Modifier.widthIn(max = maxWidth * 0.82f),
                        )
                    }
                }

                if (hasAttachments && turn.userText.isNotEmpty()) {
                    UserAttachmentToTextSpacing()
                }

                if (turn.userText.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    onContentTap()
                                    if (!alwaysVisible && userGroupTappable) {
                                        onToggleUserAction()
                                    }
                                },
                            ),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        UserMessageBubble(
                            text = turn.userText,
                            position = userBubblePosition,
                            maxHeight = userMessageMaxHeight,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isUserGroupTail && userRowEligible && (alwaysVisible || showUserActionRow),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    UserBubbleToActionSpacing()
                    TurnActionRow(
                        source = ActionSource.User,
                        onCopy = { onCopyText(userGroupText) },
                        onReGenerate = onReGenerate,
                        onFork = onFork,
                        onRewind = onRewind,
                    )
                }
            }

            if (turn.sections.isNotEmpty()) {
                UserToAssistantSpacing()
                Column(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SectionList(
                        sections = turn.sections,
                        onContentTap = {
                            onContentTap()
                            if (!alwaysVisible) {
                                onToggleAgentAction()
                            }
                        },
                    )

                    AnimatedVisibility(
                        visible = canToggleAgentAction && (alwaysVisible || showAgentActionRow),
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AssistantToActionSpacing()
                            TurnActionRow(
                                source = ActionSource.Agent,
                                onCopy = {
                                    val allText = turn.sections
                                        .filterIsInstance<TurnSection.Text>()
                                        .joinToString("\n\n") { it.text }
                                    onCopyText(allText)
                                },
                                onReGenerate = onReGenerate,
                                onFork = onFork,
                                onRewind = onRewind,
                                branchIndex = branchIndex,
                                branchCount = branchCount,
                                onSwitchBranch = onSwitchBranch,
                            )
                        }
                    }
                }
            }
        }

        pendingSteeringContent?.invoke()
    }
}

@Composable
internal fun PendingSteeringBubble(
    steering: HomePendingSteering,
    userMessageMaxHeight: Dp,
    onCopy: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // WHY: enter-only fade avoids a double-bubble overlap when steering promotes directly into Turn N+1 on the same frame.
    val enterAlpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enterAlpha.animateTo(1f, animationSpec = tween(durationMillis = PENDING_STEERING_ENTER_MS))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = enterAlpha.value },
    ) {
        TurnSeparatorSpacing()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = PENDING_STEERING_BUBBLE_ALPHA },
        ) {
            val hasAttachments = steering.images.isNotEmpty() || steering.files.isNotEmpty()
            if (hasAttachments) {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    HomeChatAttachmentRow(
                        images = steering.images,
                        files = steering.files,
                        cardSize = 120.dp,
                        cornerRadius = UserBubbleCornerRadius,
                        modifier = Modifier.widthIn(max = maxWidth * 0.82f),
                    )
                }
            }

            if (hasAttachments && steering.text.isNotEmpty()) {
                UserAttachmentToTextSpacing()
            }

            if (steering.text.isNotEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    UserMessageBubble(
                        text = steering.text,
                        position = UserBubblePosition.Single,
                        maxHeight = userMessageMaxHeight,
                    )
                }
            }
        }

        UserBubbleToActionSpacing()
        PendingSteeringActionRow(
            onCopy = onCopy,
            onUndo = onUndo,
            onDismiss = onDismiss,
        )
    }
}
