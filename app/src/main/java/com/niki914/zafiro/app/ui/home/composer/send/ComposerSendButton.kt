package com.niki914.zafiro.app.ui.home.composer.send

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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

private const val SEND_ICON_FADE_MS = 150

enum class ComposerSendButtonMode {
    Send,
    Stop,
    Steer,
}

@Composable
internal fun ComposerSendButton(
    mode: ComposerSendButtonMode,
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
            onClick = if (mode == ComposerSendButtonMode.Stop) onStopClick else onSendClick,
            modifier = modifier
                .offset(x = 6.dp)
                .then(ringModifier),
            enabled = true,
        ) {
            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    fadeIn(animationSpec = tween(SEND_ICON_FADE_MS)) togetherWith
                        fadeOut(animationSpec = tween(SEND_ICON_FADE_MS))
                },
                contentAlignment = Alignment.Center,
                label = "composer_send_stop_icon",
            ) { currentMode ->
                when (currentMode) {
                    ComposerSendButtonMode.Stop -> {
                        ZafiroLoadingIndicator(
                            modifier = Modifier.clearAndSetSemantics {
                                contentDescription = "Stop Button"
                            },
                            color = contentColor,
                            size = 22.dp,
                            petalSize = 28.dp,
                            strokeWidth = 2.dp,
                        )
                    }
                    ComposerSendButtonMode.Steer -> {
                        Icon(
                            painter = painterResource(R.drawable.ic_steer),
                            contentDescription = "Steer Button",
                        )
                    }
                    ComposerSendButtonMode.Send -> {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_up),
                            contentDescription = "Send Button",
                        )
                    }
                }
            }
        }
    }
}
