// githooks:ignore-file file-token-limit
package com.niki914.uikit.infra

import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.niki914.uikit.base.LocalAppDarkTheme
import com.niki914.uikit.infra.interaction.InteractiveHighlight
import com.niki914.uikit.infra.interaction.LiquidInteractiveStyle
import com.niki914.uikit.infra.interaction.applyLiquidInteractiveTransform
import com.niki914.uikit.infra.shape.G2FieldShape

enum class PopoverAlignment {
    BottomEnd,
    BottomCenter,
    BottomStart,
}

fun Modifier.popoverAnchor(onBoundsChanged: (Rect) -> Unit): Modifier =
    onGloballyPositioned { coordinates ->
        onBoundsChanged(coordinates.boundsInRoot())
    }

@Composable
fun LiquidPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect?,
    modifier: Modifier = Modifier,
    alignment: PopoverAlignment = PopoverAlignment.BottomEnd,
    containerColor: Color? = null,
    scrollable: Boolean = false,
    onProgressChanged: ((Float) -> Unit)? = null,
    backdrop: Backdrop? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val hostState = LocalLiquidDialogHostState.current
    val popoverId = remember { nextLiquidDialogHostEntryId() }

    if (hostState != null) {
        SideEffect {
            hostState.upsert(popoverId, expanded) {
                LiquidPopoverSurface(
                    expanded = expanded,
                    onDismissRequest = onDismissRequest,
                    anchorBounds = anchorBounds,
                    alignment = alignment,
                    modifier = modifier,
                    containerColor = containerColor,
                    scrollable = scrollable,
                    onProgressChanged = onProgressChanged,
                    backdrop = backdrop,
                    content = content,
                )
            }
        }

        DisposableEffect(hostState, popoverId) {
            onDispose {
                hostState.remove(popoverId)
            }
        }
    } else {
        LiquidPopoverSurface(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            anchorBounds = anchorBounds,
            alignment = alignment,
            modifier = modifier,
            containerColor = containerColor,
            scrollable = scrollable,
            onProgressChanged = onProgressChanged,
            backdrop = backdrop,
            content = content,
        )
    }
}

private val PopoverInteractiveStyle =
    LiquidInteractiveStyle(
        pressScalePx = 6.dp,
        maxDragScalePx = 6.dp,
        translationDamping = 0.08f,
        highlightEnabled = false,
    )

@Composable
internal fun LiquidPopoverSurface(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect?,
    alignment: PopoverAlignment,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    scrollable: Boolean = false,
    onProgressChanged: ((Float) -> Unit)? = null,
    backdrop: Backdrop? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(animationScope = animationScope)
    }
    val resolvedBackdrop = backdrop ?: LocalScreenBackdrop.current ?: remember { emptyBackdrop() }
    val isDarkTheme = LocalAppDarkTheme.current
    val density = LocalDensity.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()

    val animProgress = remember { Animatable(if (expanded) 1f else 0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            animProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
            ) {
                onProgressChanged?.invoke(value)
            }
        } else {
            animProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            ) {
                onProgressChanged?.invoke(value)
            }
        }
    }

    val progress = animProgress.value
    if (progress <= 0f && !expanded) return

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(expanded) {
        if (expanded) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    BackHandler(enabled = expanded) {
        onDismissRequest()
    }

    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    var cardBounds by remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(expanded) {
        if (!expanded) {
            cardBounds = null
        }
    }

    DisposableEffect(expanded) {
        if (!expanded) return@DisposableEffect onDispose {}

        val unregister = GlobalTouchDispatcher.register { event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                val bounds = cardBounds ?: anchorBounds
                if (bounds != null) {
                    val isInside = bounds.contains(Offset(event.x, event.y))
                    if (!isInside) {
                        currentOnDismissRequest()
                    }
                }
            }
        }

        onDispose {
            unregister()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SubcomposeLayout(modifier = Modifier.fillMaxSize()) { constraints ->
            val isLtr = layoutDirection == LayoutDirection.Ltr
            val anchor = anchorBounds ?: run {
                val defaultButtonSizePx = with(density) { 48.dp.toPx() }
                val defaultTitleWidthPx = with(density) { 120.dp.toPx() }
                val screenWidthPx = constraints.maxWidth.toFloat()
                when (alignment) {
                    PopoverAlignment.BottomCenter -> {
                        val left = (screenWidthPx - defaultTitleWidthPx) / 2f
                        Rect(
                            left,
                            statusBarTopPx + 4f,
                            left + defaultTitleWidthPx,
                            statusBarTopPx + 4f + defaultButtonSizePx
                        )
                    }

                    PopoverAlignment.BottomEnd -> {
                        if (isLtr) {
                            val right = screenWidthPx - with(density) { 12.dp.toPx() }
                            Rect(
                                right - defaultButtonSizePx,
                                statusBarTopPx + 4f,
                                right,
                                statusBarTopPx + 4f + defaultButtonSizePx
                            )
                        } else {
                            val left = with(density) { 12.dp.toPx() }
                            Rect(
                                left,
                                statusBarTopPx + 4f,
                                left + defaultButtonSizePx,
                                statusBarTopPx + 4f + defaultButtonSizePx
                            )
                        }
                    }

                    PopoverAlignment.BottomStart -> {
                        if (isLtr) {
                            val left = with(density) { 12.dp.toPx() }
                            Rect(
                                left,
                                statusBarTopPx + 4f,
                                left + defaultButtonSizePx,
                                statusBarTopPx + 4f + defaultButtonSizePx
                            )
                        } else {
                            val right = screenWidthPx - with(density) { 12.dp.toPx() }
                            Rect(
                                right - defaultButtonSizePx,
                                statusBarTopPx + 4f,
                                right,
                                statusBarTopPx + 4f + defaultButtonSizePx
                            )
                        }
                    }
                }
            }

            // WHY: reserve opposite top-bar action button width so popover never overlaps it.
            val titleButtonClearancePx = with(density) { (4.dp + 12.dp * 2 + 48.sp.toDp()).toPx() }
            val minPopoverWidthPx = with(density) { 180.dp.toPx() }

            val maxAllowedWidthPx = when (alignment) {
                PopoverAlignment.BottomEnd -> {
                    if (isLtr) {
                        (anchor.right - titleButtonClearancePx).coerceAtLeast(minPopoverWidthPx)
                    } else {
                        (constraints.maxWidth - titleButtonClearancePx - anchor.left).coerceAtLeast(
                            minPopoverWidthPx
                        )
                    }
                }

                PopoverAlignment.BottomStart -> {
                    if (isLtr) {
                        (constraints.maxWidth - titleButtonClearancePx - anchor.left).coerceAtLeast(
                            minPopoverWidthPx
                        )
                    } else {
                        (anchor.right - titleButtonClearancePx).coerceAtLeast(minPopoverWidthPx)
                    }
                }

                PopoverAlignment.BottomCenter -> {
                    val availableHalf = minOf(
                        anchor.center.x - titleButtonClearancePx,
                        constraints.maxWidth - titleButtonClearancePx - anchor.center.x,
                    ).coerceAtLeast(0f)
                    (availableHalf * 2f).coerceAtLeast(minPopoverWidthPx)
                }
            }

            val dynamicMaxWidthDp = with(density) { minOf(300.dp.toPx(), maxAllowedWidthPx).toDp() }

            val contentMeasurables = subcompose("menu_content_measurement") {
                Column(
                    modifier = Modifier
                        .widthIn(min = 180.dp, max = dynamicMaxWidthDp)
                        .then(modifier)
                        .then(
                            if (scrollable) {
                                Modifier.verticalScroll(rememberScrollState())
                            } else {
                                Modifier
                            }
                        )
                        .padding(vertical = 4.dp),
                    content = content,
                )
            }

            val screenAvailableHeightPx =
                (constraints.maxHeight - anchor.top.toInt() - with(density) { 16.dp.roundToPx() })
                    .coerceAtLeast(with(density) { 100.dp.roundToPx() })
            // WHY: cap scrollable popover at 256.dp (~5.5 items) so a half-clipped item hints scrollability.
            val maxAvailableHeightPx = if (scrollable) {
                minOf(screenAvailableHeightPx, with(density) { 256.dp.roundToPx() })
            } else {
                screenAvailableHeightPx
            }

            val contentPlaceable = contentMeasurables.first().measure(
                constraints.copy(
                    minWidth = 0,
                    minHeight = 0,
                    maxHeight = maxAvailableHeightPx,
                ),
            )

            val targetWidthPx = contentPlaceable.width.toFloat()
            val targetHeightPx = contentPlaceable.height.toFloat()

            val anchorWidthPx =
                if (anchor.width > 0f) anchor.width else with(density) { 48.dp.toPx() }
            val anchorHeightPx =
                if (anchor.height > 0f) anchor.height else with(density) { 48.dp.toPx() }

            val rawLeft = when (alignment) {
                PopoverAlignment.BottomEnd -> if (isLtr) anchor.right - targetWidthPx else anchor.left
                PopoverAlignment.BottomCenter -> anchor.center.x - targetWidthPx / 2f
                PopoverAlignment.BottomStart -> if (isLtr) anchor.left else anchor.right - targetWidthPx
            }
            val targetLeft = rawLeft.coerceIn(0f, (constraints.maxWidth - targetWidthPx).coerceAtLeast(0f))
            val targetTop = anchor.top

            val originX = when (alignment) {
                PopoverAlignment.BottomEnd -> if (isLtr) 1f else 0f
                PopoverAlignment.BottomCenter -> 0.5f
                PopoverAlignment.BottomStart -> if (isLtr) 0f else 1f
            }
            val originY = 0f
            val transformOrigin = TransformOrigin(originX, originY)

            val initialScaleX = if (targetWidthPx > 0f) (anchorWidthPx / targetWidthPx).coerceIn(0.01f, 1f) else 1f
            val initialScaleY = if (targetHeightPx > 0f) (anchorHeightPx / targetHeightPx).coerceIn(0.01f, 1f) else 1f

            val targetWidthDp = with(density) { targetWidthPx.toDp() }
            val targetHeightDp = with(density) { targetHeightPx.toDp() }

            val driftDistancePx = with(density) { 6.dp.toPx() }
            val rawDriftX = when (alignment) {
                PopoverAlignment.BottomCenter -> 0f
                PopoverAlignment.BottomEnd -> if (isLtr) -driftDistancePx else driftDistancePx
                PopoverAlignment.BottomStart -> if (isLtr) driftDistancePx else -driftDistancePx
            }
            val rawDriftY = driftDistancePx
            val targetDriftX = rawDriftX.coerceIn(
                -targetLeft,
                (constraints.maxWidth - targetWidthPx - targetLeft).coerceAtLeast(0f),
            )
            val targetDriftY = rawDriftY.coerceIn(
                0f,
                (constraints.maxHeight - targetHeightPx - targetTop).coerceAtLeast(0f),
            )

            // WHY: keep card size constant and scale via GPU matrix to avoid allocating intermediate offscreen FBOs.
            val cardMeasurables = subcompose("menu_surface_card") {
                val panelShape = G2FieldShape(20.dp)

                val resolvedSurfaceColor = containerColor
                    ?: LiquidGlassPresets.Popover.surfaceColor(isDarkTheme, MaterialTheme.colorScheme)

                Box(
                    modifier = Modifier
                        .size(
                            width = targetWidthDp,
                            height = targetHeightDp,
                        )
                        .graphicsLayer {
                            val p = animProgress.value
                            scaleX = lerp(initialScaleX, 1f, p)
                            scaleY = lerp(initialScaleY, 1f, p)
                            alpha = if (p > 0.05f) p.coerceIn(0f, 1f) else 0f
                            this.transformOrigin = transformOrigin

                            // WHY: hold drift until p > 0.3 so the expanding card covers the anchor fade-out before drifting.
                            val driftProgress = if (p > 0.3f) ((p - 0.3f) / 0.7f).coerceIn(0f, 1f) else 0f
                            val driftFactor = driftProgress * driftProgress
                            translationX = lerp(0f, targetDriftX, driftFactor)
                            translationY = lerp(0f, targetDriftY, driftFactor)
                        }
                        .drawBackdrop(
                            backdrop = resolvedBackdrop,
                            shape = { panelShape },
                            highlight = { LiquidGlassPresets.Popover.highlight(isDarkTheme) },
                            shadow = { LiquidGlassPresets.Popover.shadow(isDarkTheme) },
                            layerBlock = {
                                if (!scrollable) {
                                    applyLiquidInteractiveTransform(
                                        style = PopoverInteractiveStyle,
                                        pressProgress = interactiveHighlight.pressProgress,
                                        offset = interactiveHighlight.offset,
                                        size = size,
                                    )
                                }
                            },
                            effects = {
                                LiquidGlassPresets.Popover.applyEffects(this, isDarkTheme)
                            },
                            onDrawSurface = {
                                drawRect(resolvedSurfaceColor)
                            },
                        )
                        .clip(panelShape)
                        .then(if (scrollable) Modifier else interactiveHighlight.gestureModifier)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .onGloballyPositioned { coordinates ->
                            cardBounds = coordinates.boundsInWindow()
                        },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = animProgress.value
                                alpha = if (p > 0.25f) ((p - 0.25f) / 0.75f).coerceIn(0f, 1f) else 0f
                            },
                    ) {
                        Column(
                            modifier = Modifier
                                .width(targetWidthDp)
                                .then(
                                    if (scrollable) {
                                        Modifier.verticalScroll(rememberScrollState())
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(vertical = 4.dp),
                            content = content,
                        )
                    }
                }
            }

            val cardPlaceable = cardMeasurables.first().measure(
                constraints.copy(minWidth = 0, minHeight = 0),
            )

            layout(constraints.maxWidth, constraints.maxHeight) {
                cardPlaceable.place(targetLeft.toInt(), targetTop.toInt())
            }
        }
    }
}

@Composable
fun LiquidMenuItem(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checked: Boolean? = null,
    leadingIcon: ImageVector? = null,
    trailingText: String? = null,
) {
    val itemShape = G2FieldShape(16.dp)
    val colorScheme = MaterialTheme.colorScheme
    val isDarkTheme = LocalAppDarkTheme.current
    val isChecked = checked == true
    val haptics = LocalHapticFeedback.current

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val targetBgColor = when {
        isPressed -> (if (isDarkTheme) Color.White else Color.Black).copy(alpha = 0.08f)
        isChecked -> (if (isDarkTheme) Color.White else Color.Black).copy(alpha = 0.12f)
        else -> Color.Transparent
    }
    val animatedBgColor by animateColorAsState(
        targetValue = targetBgColor,
        animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing),
        label = "menuItemBgColor",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clip(itemShape)
            .background(animatedBgColor)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onClick()
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (enabled) {
                    colorScheme.onSurfaceVariant
                } else {
                    colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                },
            )
        }

        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) {
                colorScheme.onSurface
            } else {
                colorScheme.onSurface.copy(alpha = 0.38f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )

        if (trailingText != null) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelMedium,
                color = colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        if (isChecked) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colorScheme.primary,
            )
        }
    }
}

@Composable
fun LiquidMenuDivider(
    modifier: Modifier = Modifier,
) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
}
