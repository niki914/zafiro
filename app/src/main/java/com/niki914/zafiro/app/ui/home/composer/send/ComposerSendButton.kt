package com.niki914.zafiro.app.ui.home.composer.send

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niki914.uikit.button.ZafiroActionButton
import com.niki914.uikit.control.ZafiroLoadingIndicator
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.home.composer.drawContextRingOverlay

private const val SEND_STOP_ENTER_MS = 160
private const val SEND_STOP_EXIT_MS = 120
private const val SEND_STOP_SCALE = 0.8f

@Composable
internal fun ComposerSendButton(
    isGenerating: Boolean,
    contextProgress: Float?,
    onSendClick: () -> Unit,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val buttonDiameter = with(density) { 48.sp.toDp() }

    val ringModifier = Modifier.drawContextRingOverlay(
        progress = contextProgress,
        buttonDiameter = buttonDiameter,
    )

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        ZafiroActionButton(
            onClick = if (isGenerating) onStopClick else onSendClick,
            modifier = modifier
                .offset(x = 6.dp)
                .then(ringModifier),
            enabled = true,
        ) {
            AnimatedContent(
                targetState = isGenerating,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(SEND_STOP_ENTER_MS)) +
                        scaleIn(initialScale = SEND_STOP_SCALE, animationSpec = tween(SEND_STOP_ENTER_MS)))
                        .togetherWith(
                            fadeOut(animationSpec = tween(SEND_STOP_EXIT_MS)) +
                                scaleOut(targetScale = SEND_STOP_SCALE, animationSpec = tween(SEND_STOP_EXIT_MS)),
                        )
                },
                contentAlignment = Alignment.Center,
                label = "composer_send_stop_icon",
            ) { showingStop ->
                if (showingStop) {
                    ZafiroLoadingIndicator(
                        modifier = Modifier.clearAndSetSemantics {
                            contentDescription = "Stop Button"
                        },
                        color = contentColor,
                        size = 22.dp,
                        petalSize = 28.dp,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_up),
                        contentDescription = "Send Button",
                    )
                }
            }
        }
    }
}
