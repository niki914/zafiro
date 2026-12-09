package com.niki914.uikit.infra.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.niki914.uikit.base.LocalAppDarkTheme
import com.niki914.uikit.button.ZafiroButton
import com.niki914.uikit.button.ZafiroTonalButton
import com.niki914.uikit.infra.ReportTitleBarCollapsed
import com.niki914.uikit.infra.liquidScreenActionButtonBottomPadding
import com.niki914.uikit.infra.liquidScreenBottomPadding
import com.niki914.uikit.infra.liquidScreenTopPadding
import com.niki914.uikit.scroll.ZafiroScrollableContainer
import com.niki914.uikit.infra.scrollbar.rememberLiquidOverscrollController
import com.niki914.uikit.infra.scrollbar.rememberScrollStateAdapter

private val SettingsFormAvoidanceMargin = 12.dp

// WHY: cap avoidance loop at ~2s so a missing IME cannot spin indefinitely.
private const val MaxAvoidanceFrames = 120

private const val SettledFramesToStop = 3

@Composable
fun SettingsDetailFormScaffold(
    actionText: String,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    inlineErrorText: String? = null,
    actionEnabled: Boolean = true,
    secondaryActionText: String? = null,
    secondaryActionEnabled: Boolean = true,
    onSecondaryActionClick: (() -> Unit)? = null,
    onBackgroundTap: (() -> Unit)? = null,
    contentBottomPadding: Dp? = null,
    actionButtonBottomPadding: Dp? = null,
    actionButtonDarkContainerColor: Color = Color.Unspecified,
    actionButtonLightContainerColor: Color = Color.Unspecified,
    actionButtonDarkContentColor: Color = Color.Unspecified,
    actionButtonLightContentColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState =
        rememberSaveable(saver = ScrollState.Saver, init = { ScrollState(initial = 0) })
    val overscrollController = rememberLiquidOverscrollController()
    // WHY: BasicTextField internal scrolling bubbles consumed deltas to nestedScroll; override with scaffold scroll + overscroll.
    ReportTitleBarCollapsed {
        scrollState.value > 0 ||
            overscrollController.overscrollOffset.value < 0f
    }

    // WHY: Compose bringIntoView fires on focus before IME animates in, so step scroll frame-by-frame against IME insets.
    val keyboardAvoidance = remember { SettingsFormKeyboardAvoidance() }
    val hostView = LocalView.current
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val latestImeBottomPx by rememberUpdatedState(imeBottomPx)
    val avoidanceMarginPx = with(density) { SettingsFormAvoidanceMargin.toPx() }
    val activeAvoidanceKey = keyboardAvoidance.activeKey
    LaunchedEffect(activeAvoidanceKey) {
        if (activeAvoidanceKey == null) return@LaunchedEffect
        var frames = 0
        var settledFrames = 0
        var lastImePx = -1
        // WHY: wait for layout to refresh bounds before scrolling again so multi-frame lag does not over-apply deltas.
        var actedBoundsBottom = Float.NaN
        while (frames < MaxAvoidanceFrames && settledFrames < SettledFramesToStop) {
            withFrameNanos { }
            frames++
            val imePx = latestImeBottomPx
            val bounds = keyboardAvoidance.activeBounds
            val keyboardMoving = imePx != lastImePx
            lastImePx = imePx
            val deltaPx = if (imePx > 0 && bounds != null) {
                bounds.bottom + avoidanceMarginPx - (hostView.height - imePx)
            } else {
                0f
            }
            if (deltaPx > 0f && bounds != null && bounds.bottom != actedBoundsBottom) {
                val beforeScroll = scrollState.value
                val target = (beforeScroll + deltaPx).toInt()
                    .coerceIn(0, scrollState.maxValue)
                scrollState.scrollTo(target)
                // WHY: record actedBoundsBottom only when scrollState moved so clamped scrolls retry as IME shrinks the viewport.
                actedBoundsBottom =
                    if (scrollState.value != beforeScroll) bounds.bottom else Float.NaN
            }
            if (imePx > 0 && !keyboardMoving && deltaPx <= 0f) {
                settledFrames++
            } else {
                settledFrames = 0
            }
        }
    }

    val resolvedContentBottomPadding = contentBottomPadding ?: liquidScreenBottomPadding()
    val resolvedActionButtonBottomPadding =
        actionButtonBottomPadding ?: liquidScreenActionButtonBottomPadding()
    val contentModifier = if (onBackgroundTap != null) {
        Modifier.pointerInput(onBackgroundTap) {
            detectTapGestures(onTap = { onBackgroundTap() })
        }
    } else {
        Modifier
    }

    val scrollbarState = rememberScrollStateAdapter(scrollState, overscrollController)
    val bottomReservedForScrollbar = resolvedActionButtonBottomPadding +
            SettingsDetailPageDefaults.ActionButtonReservedHeight +
            SettingsDetailPageDefaults.RootVerticalSpacing

    Box(
        modifier = modifier
            .fillMaxSize(),
    ) {
        ZafiroScrollableContainer(
            state = scrollbarState,
            overscrollController = overscrollController,
            topClearance = liquidScreenTopPadding(SettingsDetailPageDefaults.VerticalPadding),
            bottomClearance = bottomReservedForScrollbar,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = contentModifier
                    .fillMaxSize()
                    // WHY: apply imePadding before verticalScroll so the viewport shrinks for scrolling without pushing the bottom action button.
                    .imePadding()
                    .verticalScroll(scrollState)
                    .padding(
                        horizontal = SettingsDetailPageDefaults.HorizontalPadding,
                    )
                    .padding(
                        top = liquidScreenTopPadding(
                            SettingsDetailPageDefaults.VerticalPadding
                        ),
                        // WHY: bottom padding must reserve at least the pinned action button height so the last card is not covered.
                        bottom = resolvedContentBottomPadding +
                                SettingsDetailPageDefaults.RootVerticalSpacing +
                                SettingsDetailPageDefaults.ActionButtonReservedHeight,
                    ),
                verticalArrangement = Arrangement.spacedBy(
                    SettingsDetailPageDefaults.ContentVerticalSpacing,
                ),
            ) {
                if (!description.isNullOrBlank()) {
                    PageDescriptionText(text = description)
                }
                CompositionLocalProvider(
                    LocalSettingsFormKeyboardAvoidance provides keyboardAvoidance,
                ) {
                    content()
                }
                if (!inlineErrorText.isNullOrBlank()) {
                    Text(
                        text = inlineErrorText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(
                            horizontal = SettingsDetailPageDefaults.InlineErrorHorizontalPadding,
                        ),
                    )
                }
            }
        }

        val isDarkTheme = LocalAppDarkTheme.current
        val resolvedActionButtonContainerColor = when {
            actionButtonDarkContainerColor.isSpecified && actionButtonLightContainerColor.isSpecified -> {
                if (isDarkTheme) actionButtonDarkContainerColor else actionButtonLightContainerColor
            }
            actionButtonDarkContainerColor.isSpecified -> actionButtonDarkContainerColor
            actionButtonLightContainerColor.isSpecified -> actionButtonLightContainerColor
            else -> MaterialTheme.colorScheme.primary
        }
        val resolvedActionButtonContentColor = when {
            actionButtonDarkContentColor.isSpecified && actionButtonLightContentColor.isSpecified -> {
                if (isDarkTheme) actionButtonDarkContentColor else actionButtonLightContentColor
            }
            actionButtonDarkContentColor.isSpecified -> actionButtonDarkContentColor
            actionButtonLightContentColor.isSpecified -> actionButtonLightContentColor
            else -> MaterialTheme.colorScheme.onPrimary
        }

        if (secondaryActionText != null && onSecondaryActionClick != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = SettingsDetailPageDefaults.HorizontalPadding,
                        end = SettingsDetailPageDefaults.HorizontalPadding,
                        bottom = resolvedActionButtonBottomPadding,
                    ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ZafiroButton(
                    text = actionText,
                    enabled = actionEnabled,
                    onClick = onActionClick,
                    buttonHeight = SettingsDetailPageDefaults.ActionButtonReservedHeight,
                    containerColor = resolvedActionButtonContainerColor,
                    contentColor = resolvedActionButtonContentColor,
                    modifier = Modifier.weight(1f),
                )
                ZafiroTonalButton(
                    text = secondaryActionText,
                    enabled = secondaryActionEnabled,
                    onClick = onSecondaryActionClick,
                    buttonHeight = SettingsDetailPageDefaults.ActionButtonReservedHeight,
                    lightContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    darkContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            ZafiroButton(
                text = actionText,
                enabled = actionEnabled,
                onClick = onActionClick,
                buttonHeight = SettingsDetailPageDefaults.ActionButtonReservedHeight,
                containerColor = resolvedActionButtonContainerColor,
                contentColor = resolvedActionButtonContentColor,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = SettingsDetailPageDefaults.HorizontalPadding,
                        end = SettingsDetailPageDefaults.HorizontalPadding,
                        bottom = resolvedActionButtonBottomPadding,
                    ),
            )
        }
    }
}
