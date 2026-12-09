package com.niki914.zafiro.app.ui.chat.helper

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest

@Composable
internal fun rememberScrollFollowState(
    interactionSource: InteractionSource,
    isScrollInProgress: () -> Boolean,
    isAtEnd: () -> Boolean,
): MutableState<Boolean> {
    val followState = rememberSaveable { mutableStateOf(true) }
    var hasPendingUserScrollDecision by remember { mutableStateOf(false) }
    val isUserDragging by interactionSource.collectIsDraggedAsState()

    LaunchedEffect(isUserDragging) {
        if (isUserDragging) {
            followState.value = false
            hasPendingUserScrollDecision = true
        }
    }
    LaunchedEffect(interactionSource) {
        snapshotFlow { isScrollInProgress() }
            .collectLatest { inProgress ->
                if (!inProgress && hasPendingUserScrollDecision) {
                    followState.value = isAtEnd()
                    hasPendingUserScrollDecision = false
                }
            }
    }
    return remember {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = followState.value
                set(next) {
                    followState.value = next
                    hasPendingUserScrollDecision = false
                }

            override fun component1(): Boolean = followState.value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }
}
