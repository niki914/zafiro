package com.niki914.zafiro.app.ui.chat.composable.action

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.niki914.zafiro.app.ui.chat.composable.body.ActionBodyDispatcher
import com.niki914.zafiro.app.ui.chat.model.ActionBodyUi
import com.niki914.zafiro.app.ui.chat.model.ActionUiModel
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockIconDot

@Composable
internal fun EmbeddedActionStep(
    action: ActionUiModel,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val canToggle = !action.nonCollapsible
    val contentHorizontalPad = if (action.body is ActionBodyUi.Custom.Command) 0.dp else (BlockIconDot / 2)

    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        ActionHeader(
            action = action,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (canToggle) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = action.onToggle,
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(vertical = 7.dp),
        )

        AnimatedVisibility(
            visible = action.isExpanded,
            enter = expandVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
            ) + fadeIn(
                animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow),
            ),
            exit = shrinkVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
            ) + fadeOut(
                animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium),
            ),
            modifier = Modifier.clipToBounds(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .blockClicksWhenCollapsing(action.isExpanded)
                    .padding(
                        start = contentHorizontalPad,
                        end = contentHorizontalPad,
                        top = 4.dp,
                        bottom = 6.dp,
                    ),
            ) {
                ActionBodyDispatcher(ui = action.body)
            }
        }
    }
}

// WHY: consume Down/Up during collapse animation to prevent accidental child taps while passing Move through for list scroll.
private fun Modifier.blockClicksWhenCollapsing(isExpanded: Boolean): Modifier =
    if (isExpanded) this else pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { change ->
                    if (change.changedToDownIgnoreConsumed() || change.changedToUpIgnoreConsumed()) {
                        change.consume()
                    }
                }
            }
        }
    }
