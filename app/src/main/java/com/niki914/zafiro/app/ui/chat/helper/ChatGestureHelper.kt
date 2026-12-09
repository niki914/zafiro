package com.niki914.zafiro.app.ui.chat.helper

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.withTimeoutOrNull

// WHY: use requireUnconsumed = false and longPressTimeoutMillis so SelectionContainer handles long-presses while unconsumed quick taps open the viewer.
internal fun Modifier.tapToOpenViewer(
    enabled: Boolean = true,
    onTap: () -> Unit,
): Modifier = if (!enabled) this else pointerInput(onTap) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            waitForUpOrCancellation()
        }
        if (up != null && !up.isConsumed) {
            up.consume()
            onTap()
        }
    }
}
