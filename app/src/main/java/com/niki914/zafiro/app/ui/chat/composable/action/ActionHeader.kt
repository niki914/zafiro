package com.niki914.zafiro.app.ui.chat.composable.action

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.niki914.uikit.control.ZafiroLoadingIndicator
import com.niki914.zafiro.app.ui.chat.helper.MiniCopyButton
import com.niki914.zafiro.app.ui.chat.model.ActionBodyUi
import com.niki914.zafiro.app.ui.chat.model.ActionUiModel
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockCircularLoaderSize
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockIconDot
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockLoaderSize
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockRowChevron
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockRowGap
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockRowIcon
import com.niki914.zafiro.app.ui.model.ToolPresentation

// WHY: failure states never tint the header icon or title red to keep step rows visually uniform.
@Composable
internal fun ActionHeader(
    action: ActionUiModel,
    modifier: Modifier = Modifier,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (action.isExpanded) 90f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "actionChevron",
    )
    val titleColor by animateColorAsState(
        targetValue = if (action.isExpanded) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        },
        animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium),
        label = "actionTitle",
    )

    val titleText = buildString {
        append(action.titleRes?.let { stringResource(it) } ?: action.title.orEmpty())
        action.subtitlePreview?.let { preview ->
            append(" · ")
            append(preview)
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(BlockIconDot)
                .background(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (val icon = action.iconSource) {
                is ToolPresentation.IconSource.Vector -> {
                    Icon(
                        imageVector = icon.vector,
                        contentDescription = null,
                        modifier = Modifier.size(BlockRowIcon),
                        tint = titleColor,
                    )
                }
                is ToolPresentation.IconSource.DrawableRes -> {
                    Icon(
                        painter = painterResource(icon.resId),
                        contentDescription = null,
                        modifier = Modifier.size(BlockRowIcon),
                        tint = titleColor,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(BlockRowGap))

        Text(
            text = titleText,
            style = MaterialTheme.typography.labelLarge,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        Spacer(modifier = Modifier.width(BlockRowGap))

        val copyableErrorText = (action.body as? ActionBodyUi.Custom.ErrorDetail)
            ?.takeIf { it.showCopyButton && !it.body.isNullOrBlank() }
            ?.body

        if (action.nonCollapsible) {
            if (copyableErrorText != null) {
                Box(
                    modifier = Modifier.size(BlockIconDot),
                    contentAlignment = Alignment.Center,
                ) {
                    MiniCopyButton(
                        text = copyableErrorText,
                    )
                }
            } else {
                Spacer(Modifier.size(BlockIconDot))
            }
        } else {
            Box(
                modifier = Modifier
                    .size(BlockIconDot)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (action.isRunning) {
                    ZafiroLoadingIndicator(
                        color = titleColor,
                        size = BlockCircularLoaderSize,
                        petalSize = BlockLoaderSize,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = titleColor.copy(alpha = 0.6f),
                        modifier = Modifier
                            .size(BlockRowChevron)
                            .graphicsLayer { rotationZ = chevronRotation },
                    )
                }
            }
        }
    }
}
