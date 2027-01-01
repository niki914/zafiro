// githooks:ignore-file file-token-limit
package com.niki914.zafiro.app.screen

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.niki914.logging.Logger
import com.niki914.uikit.base.BaseTheme
import com.niki914.uikit.control.ZafiroLoadingIndicator
import com.niki914.uikit.infra.shape.G2CapsuleShape
import com.niki914.uikit.infra.shape.G2CardShape
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.app.overlay.OverlayLifecycleOwner
import com.niki914.zafiro.app.ui.model.ThemeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// WHY: every overlay window keeps constant dimensions; expand/collapse/resize hand off across separate windows after first draw to avoid SurfaceFlinger resize flashes.
internal data class OverlayBinding(
    val screenId: String = "",
    val frames: StateFlow<Bitmap?>,
    val stage: StateFlow<VirtualDisplayStage>,
    val vdWidth: Int = 1080,
    val vdHeight: Int = 2400,
    val onClose: () -> Unit = {},
    val onNavKey: (Int) -> Unit = {},
    val onEnterAppPicker: () -> Unit = {},
    val onReturnFromAppPicker: () -> Boolean = { false },
    val onQualityChanged: (Boolean) -> Unit = {},
    val onTouch: (MotionEvent) -> Unit = {},
    val onLaunchApp: (String) -> Unit = {},
)

@SuppressLint("StaticFieldLeak")
internal object VirtualDisplayCard {
    private const val TAG = "niki914_zafiro_VirtualDisplayCard"

    private var windowManager: WindowManager? = null
    private var miniTouchLayout: VirtualDisplayTouchLayout? = null
    private var expandedView: View? = null
    private var transitionView: View? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var onRequestExpandMini: (() -> Unit)? = null
    private val activeBinding = MutableStateFlow<OverlayBinding?>(null)
    private val _isExpanded = MutableStateFlow(false)
    val isExpanded: StateFlow<Boolean> = _isExpanded.asStateFlow()

    private var savedExpandedRect: OverlayRectPx? = null
    private var savedMiniPos: Pair<Int, Int>? = null
    private var savedWasExpanded: Boolean = false

    @Volatile
    var isShowing: Boolean = false
        private set

    fun expandIfShowing() {
        if (!isShowing || expandedView != null || transitionView != null) return
        onRequestExpandMini?.invoke()
    }

    suspend fun bind(binding: OverlayBinding?): Boolean = withContext(Dispatchers.Main.immediate) {
        if (binding == null) {
            hideOnMain()
            true
        } else {
            activeBinding.value = binding
            isShowing || show(binding)
        }
    }

    suspend fun show(
        binding: OverlayBinding,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        if (isShowing) hideOnMain()
        activeBinding.value = binding
        val context = applicationContext()
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            ?: return@withContext false
        val density = context.resources.displayMetrics.density
        val metrics = resolveScreenMetrics(context, manager, density)
        val widthPx = (100 * density).roundToInt()
        val heightPx = (220 * density).roundToInt()
        val marginPx = (16 * density).roundToInt()
        val miniSafeTop = metrics.insetTopPx + marginPx
        val miniSafeBottom = (metrics.heightPx - metrics.insetBottomPx - marginPx).coerceAtLeast(miniSafeTop + heightPx)

        val defaultX = (metrics.widthPx - widthPx - marginPx).coerceAtLeast(0)
        val defaultY = (miniSafeTop + (180 * density).roundToInt())
            .coerceIn(miniSafeTop, (miniSafeBottom - heightPx).coerceAtLeast(miniSafeTop))
        val restoredMini = savedMiniPos
        val initialX = (restoredMini?.first ?: defaultX).coerceIn(0, (metrics.widthPx - widthPx).coerceAtLeast(0))
        val initialY = (restoredMini?.second ?: defaultY)
            .coerceIn(miniSafeTop, (miniSafeBottom - heightPx).coerceAtLeast(miniSafeTop))

        val miniLp = createOverlayLayoutParams(
            x = initialX,
            y = initialY,
            width = widthPx,
            height = heightPx,
            extraFlags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        )

        val owner = OverlayLifecycleOwner().apply {
            onCreate()
            onStart()
            onResume()
        }

        var isMiniFocused by mutableStateOf(false)
        var lastTouchEpoch by mutableStateOf(0L)
        val requestExpand: () -> Unit = {
            isMiniFocused = false
            startExpandMorph(
                context = context,
                manager = manager,
                owner = owner,
                bindingFlow = activeBinding,
            )
        }

        lateinit var root: VirtualDisplayTouchLayout

        val composeView = createComposeHost(context, owner) {
            val currentBinding by activeBinding.collectAsState()
            val current = currentBinding
            if (current != null) {
                MiniPreviewCard(
                    frames = current.frames,
                    stage = current.stage,
                    isFocused = isMiniFocused,
                    touchEpoch = lastTouchEpoch,
                    onToggleFocus = {
                        isMiniFocused = !isMiniFocused
                        lastTouchEpoch = SystemClock.uptimeMillis()
                    },
                    onFocusTimeout = { isMiniFocused = false },
                    onRequestExpand = requestExpand,
                    onClose = {
                        savedWasExpanded = false
                        savedMiniPos = root.ballX to root.ballY
                        hideOnMain()
                        current.onClose()
                    },
                )
            }
        }

        root = VirtualDisplayTouchLayout(
            context = context,
            manager = manager,
            params = miniLp,
            safeTopPx = miniSafeTop,
            safeBottomPx = miniSafeBottom,
            onOutsideTouch = {
                if (isMiniFocused) {
                    isMiniFocused = false
                }
            },
            onPositionChanged = { x, y ->
                savedMiniPos = x to y
            },
        ).apply {
            if (savedWasExpanded) {
                visibility = View.INVISIBLE
            }
            addView(composeView)
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
        }

        val added = runCatchingCancellable {
            manager.addView(root, miniLp)
            true
        }.getOrElse { error ->
            Logger.e(TAG, "overlay add mini window failed", error)
            owner.onDestroy()
            false
        }
        if (!added) return@withContext false

        windowManager = manager
        miniTouchLayout = root
        lifecycleOwner = owner
        onRequestExpandMini = requestExpand
        isShowing = true

        if (savedWasExpanded) {
            val spec = buildExpandedSpec(metrics, density, binding)
            val targetRect = restoreSavedCardRect(savedExpandedRect, spec)
            savedExpandedRect = targetRect
            binding.onQualityChanged(true)
            attachSettledExpandedWindow(
                context = context,
                manager = manager,
                owner = owner,
                bindingFlow = activeBinding,
                metrics = metrics,
                spec = spec,
                initialCardRect = targetRect,
                onFirstDrawn = {
                    miniTouchLayout?.visibility = View.INVISIBLE
                },
            )
        }
        true
    }

    private fun buildExpandedSpec(
        metrics: ScreenOverlayMetrics,
        density: Float,
        binding: OverlayBinding,
    ): OverlayLayoutSpec {
        val gutterPx = (EXPANDED_HANDLE_GUTTER_DP.value * density).roundToInt()
        val chromeHeightPx = (EXPANDED_TOP_BAR_HEIGHT_DP.value * density).roundToInt()
        return computeExpandedLayoutSpec(
            screenWidthPx = metrics.widthPx,
            screenHeightPx = metrics.heightPx,
            safeInsetLeftPx = metrics.insetLeftPx,
            safeInsetTopPx = metrics.insetTopPx,
            safeInsetRightPx = metrics.insetRightPx,
            safeInsetBottomPx = metrics.insetBottomPx,
            outerMarginHorizontalPx = (EXPANDED_OUTER_MARGIN_H_DP.value * density).roundToInt(),
            outerMarginVerticalPx = (EXPANDED_OUTER_MARGIN_V_DP.value * density).roundToInt(),
            gutterPx = gutterPx,
            chromeHeightPx = chromeHeightPx,
            minCardWidthPx = (EXPANDED_MIN_WIDTH_DP.value * density).roundToInt(),
            capsuleWidthPx = (EXPANDED_CAPSULE_WIDTH_DP.value * density).roundToInt(),
            capsuleGapPx = (EXPANDED_CAPSULE_GAP_DP.value * density).roundToInt(),
            vdWidth = binding.vdWidth,
            vdHeight = binding.vdHeight,
        )
    }

    private fun currentMiniRect(miniLayout: VirtualDisplayTouchLayout): OverlayRectPx {
        // WHY: newly attached mini window may not be measured yet; fall back to LayoutParams size so morph origin is non-zero.
        val miniW = miniLayout.width.takeIf { it > 0 } ?: miniLayout.layoutParams?.width ?: 0
        val miniH = miniLayout.height.takeIf { it > 0 } ?: miniLayout.layoutParams?.height ?: 0
        return OverlayRectPx(miniLayout.ballX, miniLayout.ballY, miniW, miniH)
    }

    private fun startExpandMorph(
        context: Context,
        manager: WindowManager,
        owner: OverlayLifecycleOwner,
        bindingFlow: StateFlow<OverlayBinding?>,
    ) {
        if (expandedView != null || transitionView != null) return
        val miniLayout = miniTouchLayout ?: return
        val initialBinding = bindingFlow.value ?: return

        savedWasExpanded = true
        initialBinding.onQualityChanged(true)

        val density = context.resources.displayMetrics.density
        val metrics = resolveScreenMetrics(context, manager, density)
        val miniRect = currentMiniRect(miniLayout)
        val spec = buildExpandedSpec(metrics, density, initialBinding)
        val targetRect = restoreSavedCardRect(savedExpandedRect, spec)
        savedExpandedRect = targetRect

        val morphLp = createOverlayLayoutParams(
            x = 0,
            y = 0,
            width = metrics.widthPx,
            height = metrics.heightPx,
        )

        lateinit var morphView: ComposeView
        morphView = createComposeHost(context, owner) {
            val currentBinding by bindingFlow.collectAsState()
            val b = currentBinding
            if (b != null) {
                MorphCardOverlay(
                    isExpanding = true,
                    miniRect = miniRect,
                    cardRect = targetRect,
                    gutter = EXPANDED_HANDLE_GUTTER_DP,
                    frames = b.frames,
                    stage = b.stage,
                    layoutSpec = spec,
                    onFirstFrameReady = {
                        miniTouchLayout?.visibility = View.INVISIBLE
                    },
                    onQualityDrop = {},
                    onFinished = {
                        attachSettledExpandedWindow(
                            context = context,
                            manager = manager,
                            owner = owner,
                            bindingFlow = bindingFlow,
                            metrics = metrics,
                            spec = spec,
                            initialCardRect = targetRect,
                            onFirstDrawn = {
                                removeTransitionView(morphView)
                            },
                        )
                    },
                )
            }
        }

        transitionView = morphView
        runCatchingCancellable {
            manager.addView(morphView, morphLp)
            _isExpanded.value = true
            Logger.i(TAG, "VirtualDisplay expand morph window added")
        }.onFailure { error ->
            Logger.e(TAG, "Failed to add expand morph window", error)
            removeTransitionView(morphView)
            _isExpanded.value = false
        }
    }

    private fun startCollapseMorph(
        context: Context,
        manager: WindowManager,
        owner: OverlayLifecycleOwner,
        bindingFlow: StateFlow<OverlayBinding?>,
        metrics: ScreenOverlayMetrics,
        spec: OverlayLayoutSpec,
        currentCardRect: OverlayRectPx,
    ) {
        if (transitionView != null) return
        val miniLayout = miniTouchLayout ?: return
        val density = context.resources.displayMetrics.density
        val miniRect = currentMiniRect(miniLayout)
        val targetMiniRect = resolveCollapseTargetMiniRect(
            currentCard = currentCardRect,
            currentMini = miniRect,
            metrics = metrics,
            spec = spec,
            density = density,
        )

        savedWasExpanded = false
        savedExpandedRect = currentCardRect
        savedMiniPos = targetMiniRect.left to targetMiniRect.top

        val morphLp = createOverlayLayoutParams(
            x = 0,
            y = 0,
            width = metrics.widthPx,
            height = metrics.heightPx,
        )

        val previousExpanded = expandedView
        lateinit var morphView: ComposeView
        morphView = createComposeHost(context, owner) {
            val currentBinding by bindingFlow.collectAsState()
            val b = currentBinding
            if (b != null) {
                MorphCardOverlay(
                    isExpanding = false,
                    miniRect = targetMiniRect,
                    cardRect = currentCardRect,
                    gutter = EXPANDED_HANDLE_GUTTER_DP,
                    frames = b.frames,
                    stage = b.stage,
                    layoutSpec = spec,
                    onFirstFrameReady = {
                        if (previousExpanded != null) {
                            removeExpandedView(previousExpanded)
                        }
                    },
                    onQualityDrop = {
                        b.onQualityChanged(false)
                    },
                    onFinished = {
                        miniLayout.syncPosition(targetMiniRect.left, targetMiniRect.top)
                        miniLayout.makeVisibleAndNotifyDrawn {
                            removeTransitionView(morphView)
                            _isExpanded.value = false
                        }
                    },
                )
            }
        }

        transitionView = morphView
        runCatchingCancellable {
            manager.addView(morphView, morphLp)
            Logger.i(TAG, "VirtualDisplay collapse morph window added")
        }.onFailure { error ->
            Logger.e(TAG, "Failed to add collapse morph window", error)
            removeTransitionView(morphView)
        }
    }

    private fun attachSettledExpandedWindow(
        context: Context,
        manager: WindowManager,
        owner: OverlayLifecycleOwner,
        bindingFlow: StateFlow<OverlayBinding?>,
        metrics: ScreenOverlayMetrics,
        spec: OverlayLayoutSpec,
        initialCardRect: OverlayRectPx,
        onFirstDrawn: () -> Unit = {},
    ) {
        val gutterPx = spec.gutterPx
        var cardRect by mutableStateOf(initialCardRect)
        var liveResizeRect by mutableStateOf(initialCardRect)
        var resizeAnchorRect = initialCardRect
        var activeResizeCorner = ResizeCorner.TopRight
        var isResizeActive = false
        var activeResizePreview: View? = null

        val initialWindowRect = expandedWindowRect(
            card = initialCardRect,
            spec = spec,
            placement = resolveCapsulePlacement(initialCardRect, spec),
        )
        val expandedLp = createOverlayLayoutParams(
            x = initialWindowRect.left,
            y = initialWindowRect.top,
            width = initialWindowRect.width,
            height = initialWindowRect.height,
        )

        lateinit var settledView: ComposeView
        settledView = createComposeHost(context, owner) {
            val currentBinding by bindingFlow.collectAsState()
            val b = currentBinding
            if (b != null) {
                SettledExpandedOverlay(
                    cardRect = cardRect,
                    layoutSpec = spec,
                    frames = b.frames,
                    stage = b.stage,
                    vdWidth = b.vdWidth,
                    vdHeight = b.vdHeight,
                    onMoveCard = { movedRect ->
                        cardRect = movedRect
                        savedExpandedRect = movedRect
                        val placement = resolveCapsulePlacement(movedRect, spec)
                        expandedLp.x = movedRect.left - capsuleLeftInsetPx(spec, placement)
                        expandedLp.y = movedRect.top - gutterPx
                        if (settledView.isAttachedToWindow) {
                            manager.updateViewLayout(settledView, expandedLp)
                        }
                    },
                    onResizeStart = { corner ->
                        if (transitionView != null) return@SettledExpandedOverlay
                        isResizeActive = true
                        activeResizeCorner = corner
                        resizeAnchorRect = cardRect
                        liveResizeRect = cardRect

                        // WHY: omit FLAG_NOT_TOUCHABLE so Android 12+ does not clamp preview surface opacity to 0.8; InputDispatcher keeps routing the active gesture to settledView.
                        val previewLp = createOverlayLayoutParams(
                            x = 0,
                            y = 0,
                            width = metrics.widthPx,
                            height = metrics.heightPx,
                        )
                        val previewView = createComposeHost(context, owner) {
                            val liveBinding by bindingFlow.collectAsState()
                            val lb = liveBinding
                            if (lb != null) {
                                ResizePreviewOverlay(
                                    cardRect = liveResizeRect,
                                    gutter = EXPANDED_HANDLE_GUTTER_DP,
                                    frames = lb.frames,
                                    stage = lb.stage,
                                    layoutSpec = spec,
                                )
                            }
                        }
                        transitionView = previewView
                        activeResizePreview = previewView
                        runCatchingCancellable {
                            manager.addView(previewView, previewLp)
                            waitForFirstDraw(previewView) {
                                if (isResizeActive && transitionView === previewView && expandedView === settledView) {
                                    // WHY: alpha=0 keeps settledView attached and receiving the active pointer stream while previewView renders smoothly.
                                    settledView.alpha = 0f
                                }
                            }
                        }.onFailure { error ->
                            Logger.e(TAG, "Failed to add resize preview window", error)
                            isResizeActive = false
                            activeResizePreview = null
                            removeTransitionView(previewView)
                        }
                    },
                    onResizeMove = { totalDx, totalDy ->
                        if (!isResizeActive) return@SettledExpandedOverlay
                        liveResizeRect = resizeCardFromCorner(resizeAnchorRect, activeResizeCorner, totalDx, totalDy, spec)
                    },
                    onResizeEnd = {
                        if (!isResizeActive) return@SettledExpandedOverlay
                        isResizeActive = false
                        val previewView = activeResizePreview
                        activeResizePreview = null
                        val finalRect = liveResizeRect
                        savedExpandedRect = finalRect

                        if (finalRect == resizeAnchorRect) {
                            settledView.alpha = 1f
                            settledView.invalidate()
                            waitForFirstDraw(settledView) {
                                if (previewView != null) {
                                    removeTransitionView(previewView)
                                }
                            }
                        } else {
                            removeExpandedView(settledView)
                            attachSettledExpandedWindow(
                                context = context,
                                manager = manager,
                                owner = owner,
                                bindingFlow = bindingFlow,
                                metrics = metrics,
                                spec = spec,
                                initialCardRect = finalRect,
                                onFirstDrawn = {
                                    if (previewView != null) {
                                        removeTransitionView(previewView)
                                    }
                                },
                            )
                        }
                    },
                    onCollapse = {
                        startCollapseMorph(
                            context = context,
                            manager = manager,
                            owner = owner,
                            bindingFlow = bindingFlow,
                            metrics = metrics,
                            spec = spec,
                            currentCardRect = cardRect,
                        )
                    },
                    onClose = {
                        savedWasExpanded = true
                        savedExpandedRect = cardRect
                        hideOnMain()
                        b.onClose()
                    },
                    onNavKey = { keyCode -> b.onNavKey(keyCode) },
                    onEnterAppPicker = { b.onEnterAppPicker() },
                    onReturnFromAppPicker = { b.onReturnFromAppPicker() },
                    onTouch = { event -> b.onTouch(event) },
                    onLaunchApp = { packageName -> b.onLaunchApp(packageName) },
                )
            }
        }

        expandedView = settledView
        runCatchingCancellable {
            manager.addView(settledView, expandedLp)
            _isExpanded.value = true
            waitForFirstDraw(settledView) {
                onFirstDrawn()
            }
            Logger.i(TAG, "VirtualDisplay settled expanded window added")
        }.onFailure { error ->
            Logger.e(TAG, "Failed to add settled expanded window", error)
            removeExpandedView(settledView)
            onFirstDrawn()
        }
    }

    private fun resolveCollapseTargetMiniRect(
        currentCard: OverlayRectPx,
        currentMini: OverlayRectPx,
        metrics: ScreenOverlayMetrics,
        spec: OverlayLayoutSpec,
        density: Float,
    ): OverlayRectPx {
        if (spec.isAtMaxWidth(currentCard)) return currentMini
        val margin = (16 * density).roundToInt()
        val cardCenterX = currentCard.left + currentCard.width / 2f
        val targetLeft = if (cardCenterX < metrics.widthPx / 2f) {
            margin
        } else {
            (metrics.widthPx - currentMini.width - margin).coerceAtLeast(margin)
        }
        val minMiniY = metrics.insetTopPx + margin
        val maxMiniY = (metrics.heightPx - metrics.insetBottomPx - currentMini.height - margin)
            .coerceAtLeast(minMiniY)
        val targetTop = (currentCard.top + (currentCard.height - currentMini.height) / 2)
            .coerceIn(minMiniY, maxMiniY)
        return OverlayRectPx(targetLeft, targetTop, currentMini.width, currentMini.height)
    }

    private fun createComposeHost(
        context: Context,
        owner: OverlayLifecycleOwner,
        content: @Composable () -> Unit,
    ): ComposeView {
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                val themePrefs = ThemeController.prefs
                val isSystemDark = isSystemInDarkTheme()
                val isDark = themePrefs.resolveDarkTheme(isSystemDark)
                val seed = themePrefs.seedColor?.let { Color(it) }

                BaseTheme(
                    darkTheme = isDark,
                    dynamicColor = themePrefs.seedColor == null,
                    seedColor = seed,
                    themeStyle = themePrefs.themeStyle,
                    uiStyleLookup = ThemeController.uiStyleLookup(),
                ) {
                    content()
                }
            }
        }
    }

    private fun removeExpandedView(view: View) {
        if (expandedView === view) {
            expandedView = null
        }
        runCatchingCancellable {
            windowManager?.removeViewImmediate(view)
        }.onFailure { error ->
            Logger.w(TAG, "remove expanded window failed", error)
        }
    }

    private fun removeTransitionView(view: View) {
        if (transitionView === view) {
            transitionView = null
        }
        runCatchingCancellable {
            windowManager?.removeViewImmediate(view)
        }.onFailure { error ->
            Logger.w(TAG, "remove transition window failed", error)
        }
    }

    suspend fun hide() = withContext(Dispatchers.Main.immediate) { hideOnMain() }

    fun hideOnMain() {
        activeBinding.value?.onQualityChanged(false)
        _isExpanded.value = false
        val transition = transitionView
        transitionView = null
        if (transition != null) {
            runCatchingCancellable { windowManager?.removeViewImmediate(transition) }
        }
        val expanded = expandedView
        expandedView = null
        if (expanded != null) {
            runCatchingCancellable { windowManager?.removeViewImmediate(expanded) }
        }
        val layout = miniTouchLayout
        val manager = windowManager
        val owner = lifecycleOwner
        miniTouchLayout = null
        windowManager = null
        lifecycleOwner = null
        onRequestExpandMini = null
        isShowing = false
        owner?.onPause()
        owner?.onStop()
        owner?.onDestroy()
        if (layout != null && manager != null) {
            runCatchingCancellable {
                manager.removeViewImmediate(layout)
            }.onFailure { error ->
                Logger.w(TAG, "overlay already gone", error)
            }
        }
    }
}

private fun createOverlayLayoutParams(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    extraFlags: Int = 0,
): WindowManager.LayoutParams {
    val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        extraFlags
    return WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x
        this.y = y
        windowAnimations = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
}

private fun waitForFirstDraw(view: View, onDrawn: () -> Unit) {
    var handled = false
    val listener = object : ViewTreeObserver.OnDrawListener {
        override fun onDraw() {
            if (!handled) {
                handled = true
                view.post {
                    if (view.viewTreeObserver.isAlive) {
                        runCatchingCancellable { view.viewTreeObserver.removeOnDrawListener(this) }
                    }
                    onDrawn()
                }
            }
        }
    }
    view.viewTreeObserver.addOnDrawListener(listener)
    view.postDelayed({
        if (!handled) {
            handled = true
            if (view.viewTreeObserver.isAlive) {
                runCatchingCancellable { view.viewTreeObserver.removeOnDrawListener(listener) }
            }
            onDrawn()
        }
    }, 60L)
}

@Composable
private fun AppPickerStandbyGlyph(
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(G2CardShape(14.dp))
            .background(colors.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Apps,
            contentDescription = "App picker standby",
            tint = colors.onSecondaryContainer,
            modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
private fun FrameImage(
    bitmap: ImageBitmap,
    modifier: Modifier = Modifier,
    blurDp: Dp = 0.dp,
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val blurModifier = if (blurDp > 0.dp) Modifier.blur(blurDp) else Modifier
        if (bitmap.width > bitmap.height) {
            Image(
                bitmap = bitmap,
                contentDescription = "Screen preview",
                modifier = Modifier
                    .requiredSize(width = maxHeight, height = maxWidth)
                    .graphicsLayer { rotationZ = LANDSCAPE_PREVIEW_ROTATION_DEGREES }
                    .then(blurModifier),
                contentScale = ContentScale.FillBounds,
            )
        } else {
            Image(
                bitmap = bitmap,
                contentDescription = "Screen preview",
                modifier = Modifier.fillMaxSize().then(blurModifier),
                contentScale = ContentScale.FillBounds,
            )
        }
    }
}

@Composable
private fun MiniPreviewCard(
    frames: StateFlow<Bitmap?>,
    stage: StateFlow<VirtualDisplayStage>,
    isFocused: Boolean,
    touchEpoch: Long,
    onToggleFocus: () -> Unit,
    onFocusTimeout: () -> Unit,
    onRequestExpand: () -> Unit,
    onClose: () -> Unit,
) {
    val frame by frames.collectAsState()
    val currentStage by stage.collectAsState()
    val colors = MaterialTheme.colorScheme
    val cardShape = G2CardShape(8.dp)

    LaunchedEffect(isFocused, touchEpoch) {
        if (isFocused) {
            delay(3500L)
            onFocusTimeout()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(cardShape)
            .background(colors.surfaceContainerHigh)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggleFocus,
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (currentStage) {
            is VirtualDisplayStage.AppPicker -> {
                AppPickerStandbyGlyph()
            }

            is VirtualDisplayStage.Launching -> {
                ZafiroLoadingIndicator(
                    color = colors.primary,
                    size = 24.dp,
                    petalSize = 28.dp,
                    strokeWidth = 2.2.dp,
                )
            }

            is VirtualDisplayStage.Running -> {
                val liveFrame = frame?.takeIf { !it.isRecycled }
                if (liveFrame != null) {
                    val bitmap = remember(liveFrame) { liveFrame.asImageBitmap() }
                    FrameImage(bitmap = bitmap)
                } else {
                    ZafiroLoadingIndicator(
                        color = colors.primary,
                        size = 24.dp,
                        petalSize = 28.dp,
                        strokeWidth = 2.2.dp,
                    )
                }
            }
        }

        if (isFocused) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 20.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircleActionButton(
                        icon = Icons.Default.Fullscreen,
                        contentDescription = "Fullscreen",
                        size = 38.dp,
                        iconSize = 20.dp,
                        onClick = onRequestExpand,
                    )
                    CircleActionButton(
                        icon = Icons.Default.Close,
                        contentDescription = "Close",
                        size = 38.dp,
                        iconSize = 20.dp,
                        onClick = onClose,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.5f), cardShape),
        )
    }
}

@Composable
private fun MorphCardOverlay(
    isExpanding: Boolean,
    miniRect: OverlayRectPx,
    cardRect: OverlayRectPx,
    gutter: Dp,
    frames: StateFlow<Bitmap?>,
    stage: StateFlow<VirtualDisplayStage>,
    layoutSpec: OverlayLayoutSpec?,
    onFirstFrameReady: () -> Unit,
    onQualityDrop: () -> Unit,
    onFinished: () -> Unit,
) {
    val frame by frames.collectAsState()
    val currentStage by stage.collectAsState()
    val heldStill = remember { copyStill(frames.value) }
    val animProgress = remember { Animatable(if (isExpanding) 0f else 1f) }
    val firstFrameReported = remember { booleanArrayOf(false) }

    LaunchedEffect(Unit) {
        if (isExpanding) {
            animProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
            )
            onFinished()
        } else {
            val dropQuality = launch {
                snapshotFlow { animProgress.value }.first { it <= COLLAPSE_LIVE_UNTIL }
                onQualityDrop()
            }
            animProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
            )
            dropQuality.join()
            onFinished()
        }
    }

    val p = animProgress.value
    LaunchedEffect(p) {
        if (!firstFrameReported[0]) {
            firstFrameReported[0] = true
            onFirstFrameReady()
        }
    }

    val liveFrame = frame?.takeIf { !it.isRecycled }
    val still = heldStill?.takeIf { !it.isRecycled }
    val isClosing = !isExpanding
    val wantLive = morphShowsLive(p, isClosing)
    val showingLive = wantLive && liveFrame != null
    val morphBlurDp = morphBlurRadius(p, isClosing).dp
    val frameBlurRadiusDp = if (showingLive || !wantLive) morphBlurDp else MORPH_BLUR_HOLD.dp
    val morphSource = when {
        showingLive -> liveFrame
        still != null -> still
        else -> liveFrame
    }

    val renderedRect = lerpRect(miniRect, cardRect, p)
    ExpandedCardSurface(
        renderedRect = renderedRect,
        windowOriginX = 0,
        windowOriginY = 0,
        progress = p,
        gutter = gutter,
        frameBitmap = morphSource,
        frameBlurDp = frameBlurRadiusDp,
        pickerBlurDp = morphBlurDp,
        currentStage = currentStage,
        vdWidth = 0,
        vdHeight = 0,
        interactive = false,
        isResizing = false,
        layoutSpec = layoutSpec,
        onMoveCard = {},
        onResizeStart = {},
        onResizeMove = { _, _ -> },
        onResizeEnd = {},
        onCollapse = {},
        onClose = {},
        onNavKey = {},
        onEnterAppPicker = {},
        onReturnFromAppPicker = { false },
        onTouch = {},
        onLaunchApp = {},
    )
}

@Composable
private fun ResizePreviewOverlay(
    cardRect: OverlayRectPx,
    gutter: Dp,
    frames: StateFlow<Bitmap?>,
    stage: StateFlow<VirtualDisplayStage>,
    layoutSpec: OverlayLayoutSpec?,
) {
    val frame by frames.collectAsState()
    val currentStage by stage.collectAsState()
    val liveFrame = frame?.takeIf { !it.isRecycled }

    ExpandedCardSurface(
        renderedRect = cardRect,
        windowOriginX = 0,
        windowOriginY = 0,
        progress = 1f,
        gutter = gutter,
        frameBitmap = liveFrame,
        frameBlurDp = 0.dp,
        pickerBlurDp = 0.dp,
        currentStage = currentStage,
        vdWidth = 0,
        vdHeight = 0,
        interactive = false,
        isResizing = true,
        layoutSpec = layoutSpec,
        onMoveCard = {},
        onResizeStart = {},
        onResizeMove = { _, _ -> },
        onResizeEnd = {},
        onCollapse = {},
        onClose = {},
        onNavKey = {},
        onEnterAppPicker = {},
        onReturnFromAppPicker = { false },
        onTouch = {},
        onLaunchApp = {},
    )
}

@Composable
private fun SettledExpandedOverlay(
    cardRect: OverlayRectPx,
    layoutSpec: OverlayLayoutSpec,
    frames: StateFlow<Bitmap?>,
    stage: StateFlow<VirtualDisplayStage>,
    vdWidth: Int,
    vdHeight: Int,
    onMoveCard: (OverlayRectPx) -> Unit,
    onResizeStart: (ResizeCorner) -> Unit,
    onResizeMove: (Float, Float) -> Unit,
    onResizeEnd: () -> Unit,
    onCollapse: () -> Unit,
    onClose: () -> Unit,
    onNavKey: (Int) -> Unit,
    onEnterAppPicker: () -> Unit,
    onReturnFromAppPicker: () -> Boolean,
    onTouch: (MotionEvent) -> Unit,
    onLaunchApp: (String) -> Unit,
) {
    val frame by frames.collectAsState()
    val currentStage by stage.collectAsState()
    val liveFrame = frame?.takeIf { !it.isRecycled }

    val placement = resolveCapsulePlacement(cardRect, layoutSpec)
    ExpandedCardSurface(
        renderedRect = cardRect,
        windowOriginX = cardRect.left - capsuleLeftInsetPx(layoutSpec, placement),
        windowOriginY = cardRect.top - layoutSpec.gutterPx,
        progress = 1f,
        gutter = EXPANDED_HANDLE_GUTTER_DP,
        frameBitmap = liveFrame,
        frameBlurDp = 0.dp,
        pickerBlurDp = 0.dp,
        currentStage = currentStage,
        vdWidth = vdWidth,
        vdHeight = vdHeight,
        interactive = true,
        isResizing = false,
        layoutSpec = layoutSpec,
        onMoveCard = onMoveCard,
        onResizeStart = onResizeStart,
        onResizeMove = onResizeMove,
        onResizeEnd = onResizeEnd,
        onCollapse = onCollapse,
        onClose = onClose,
        onNavKey = onNavKey,
        onEnterAppPicker = onEnterAppPicker,
        onReturnFromAppPicker = onReturnFromAppPicker,
        onTouch = onTouch,
        onLaunchApp = onLaunchApp,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ExpandedCardSurface(
    renderedRect: OverlayRectPx,
    windowOriginX: Int,
    windowOriginY: Int,
    progress: Float,
    gutter: Dp,
    frameBitmap: Bitmap?,
    frameBlurDp: Dp,
    pickerBlurDp: Dp,
    currentStage: VirtualDisplayStage,
    vdWidth: Int,
    vdHeight: Int,
    interactive: Boolean,
    isResizing: Boolean,
    layoutSpec: OverlayLayoutSpec?,
    onMoveCard: (OverlayRectPx) -> Unit,
    onResizeStart: (ResizeCorner) -> Unit,
    onResizeMove: (Float, Float) -> Unit,
    onResizeEnd: () -> Unit,
    onCollapse: () -> Unit,
    onClose: () -> Unit,
    onNavKey: (Int) -> Unit,
    onEnterAppPicker: () -> Unit,
    onReturnFromAppPicker: () -> Boolean,
    onTouch: (MotionEvent) -> Unit,
    onLaunchApp: (String) -> Unit,
) {
    val density = LocalDensity.current
    val transformMatrix = remember { Matrix() }
    var viewWidthPx by remember { mutableIntStateOf(0) }
    var viewHeightPx by remember { mutableIntStateOf(0) }
    var dragAnchorRect by remember { mutableStateOf(renderedRect) }
    var dragDownRawX by remember { mutableFloatStateOf(0f) }
    var dragDownRawY by remember { mutableFloatStateOf(0f) }
    var isDraggingPosition by remember { mutableStateOf(false) }

    val p = progress.coerceIn(0f, 1f)
    val cornerHalfPx = with(density) { gutter.roundToPx() }
    val cornerTouchSize = gutter * 2
    val cardOffsetX = renderedRect.left - windowOriginX
    val cardOffsetY = renderedRect.top - windowOriginY
    val currentWidth = with(density) { renderedRect.width.toDp() }
    val currentHeight = with(density) { renderedRect.height.toDp() }
    val currentCornerRadius = lerp(8.dp, 16.dp, p)
    val topBarHeight = lerp(0.dp, EXPANDED_TOP_BAR_HEIGHT_DP, p)
    val barContentAlpha = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)

    val colors = MaterialTheme.colorScheme
    val cardShape = G2CardShape(currentCornerRadius)
    val cardBorderWidth = if (isResizing) 2.dp else 1.dp
    val cardBorderColor = if (isResizing) colors.primary else colors.outlineVariant.copy(alpha = 0.5f)

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .offset { IntOffset(cardOffsetX, cardOffsetY) }
                .size(currentWidth, currentHeight)
                .clip(cardShape)
                .background(colors.surfaceContainerHigh),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topBarHeight)
                        .clipToBounds()
                        .background(colors.surfaceContainerHighest)
                        .then(
                            if (interactive && layoutSpec != null) {
                                Modifier.pointerInteropFilter { event ->
                                    when (event.actionMasked) {
                                        MotionEvent.ACTION_DOWN -> {
                                            isDraggingPosition = true
                                            dragAnchorRect = renderedRect
                                            dragDownRawX = event.rawX
                                            dragDownRawY = event.rawY
                                            true
                                        }

                                        MotionEvent.ACTION_MOVE -> {
                                            if (!isDraggingPosition) return@pointerInteropFilter false
                                            val moved = clampDraggedCardPosition(
                                                anchorRect = dragAnchorRect,
                                                totalDx = event.rawX - dragDownRawX,
                                                totalDy = event.rawY - dragDownRawY,
                                                spec = layoutSpec,
                                            )
                                            onMoveCard(moved)
                                            true
                                        }

                                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                            isDraggingPosition = false
                                            true
                                        }

                                        else -> isDraggingPosition
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (barContentAlpha > 0f) {
                        Box(
                            modifier = Modifier
                                .size(width = 34.dp, height = 4.dp)
                                .alpha(barContentAlpha)
                                .clip(CircleShape)
                                .background(colors.onSurfaceVariant),
                        )
                    }
                }

                val morphBitmap = remember(frameBitmap) { frameBitmap?.asImageBitmap() }
                val isRunningWithFrame = currentStage is VirtualDisplayStage.Running && morphBitmap != null
                val touchInjectModifier = if (interactive && isRunningWithFrame) {
                    Modifier.pointerInteropFilter { motionEvent ->
                        if (viewWidthPx > 0 && viewHeightPx > 0) {
                            val clonedEvent = MotionEvent.obtain(motionEvent)
                            val viewW = viewWidthPx.toFloat()
                            val viewH = viewHeightPx.toFloat()
                            val virtualW = vdWidth.toFloat()
                            val virtualH = vdHeight.toFloat()
                            val origin = mapPointToVirtualDisplay(0f, 0f, viewW, viewH, virtualW, virtualH)
                            val xAxis = mapPointToVirtualDisplay(viewW, 0f, viewW, viewH, virtualW, virtualH)
                            val yAxis = mapPointToVirtualDisplay(0f, viewH, viewW, viewH, virtualW, virtualH)
                            transformMatrix.setPolyToPoly(
                                floatArrayOf(0f, 0f, viewW, 0f, 0f, viewH),
                                0,
                                floatArrayOf(origin.first, origin.second, xAxis.first, xAxis.second, yAxis.first, yAxis.second),
                                0,
                                3,
                            )
                            clonedEvent.transform(transformMatrix)
                            onTouch(clonedEvent)
                            clonedEvent.recycle()
                            true
                        } else {
                            false
                        }
                    }
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onSizeChanged { size ->
                            viewWidthPx = size.width
                            viewHeightPx = size.height
                        }
                        .then(touchInjectModifier),
                    contentAlignment = Alignment.Center,
                ) {
                    when (currentStage) {
                        is VirtualDisplayStage.AppPicker -> {
                            var pickerApps by remember { mutableStateOf(AppPickerSessionCache.apps ?: emptyList()) }
                            var isPickerLoading by remember { mutableStateOf(AppPickerSessionCache.apps == null) }
                            val pickerGridState = rememberLazyGridState(
                                initialFirstVisibleItemIndex = AppPickerSessionCache.firstVisibleItemIndex,
                                initialFirstVisibleItemScrollOffset = AppPickerSessionCache.firstVisibleItemScrollOffset,
                            )
                            val recentPackages by RecentVirtualDisplayAppsStore.recentPackages.collectAsState()
                            LaunchedEffect(Unit) {
                                RecentVirtualDisplayAppsStore.ensureLoaded()
                                val loaded = loadVirtualDisplayAppItems()
                                AppPickerSessionCache.apps = loaded
                                pickerApps = loaded
                                isPickerLoading = false
                            }
                            LaunchedEffect(pickerGridState, interactive) {
                                if (!interactive) return@LaunchedEffect
                                snapshotFlow {
                                    pickerGridState.firstVisibleItemIndex to pickerGridState.firstVisibleItemScrollOffset
                                }.collect { (index, offset) ->
                                    AppPickerSessionCache.firstVisibleItemIndex = index
                                    AppPickerSessionCache.firstVisibleItemScrollOffset = offset
                                }
                            }
                            val recentApps = remember(recentPackages, pickerApps) {
                                resolveRecentAppItems(recentPackages, pickerApps)
                            }
                            val pickerAlpha = ((p - 0.50f) / 0.40f).coerceIn(0f, 1f)
                            val standbyAlpha = ((0.60f - p) / 0.40f).coerceIn(0f, 1f)
                            val blurModifier = if (pickerBlurDp > 0.dp) Modifier.blur(pickerBlurDp) else Modifier

                            if (pickerAlpha > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .alpha(pickerAlpha)
                                        .then(blurModifier),
                                ) {
                                    VirtualDisplayAppPicker(
                                        recentApps = recentApps,
                                        allApps = pickerApps,
                                        isLoading = isPickerLoading,
                                        compact = true,
                                        enabled = interactive,
                                        onSelectApp = onLaunchApp,
                                        gridState = pickerGridState,
                                    )
                                }
                            }
                            if (standbyAlpha > 0f) {
                                AppPickerStandbyGlyph(
                                    modifier = Modifier.alpha(standbyAlpha),
                                )
                            }
                        }

                        is VirtualDisplayStage.Launching -> {
                            ZafiroLoadingIndicator(
                                color = colors.primary,
                                size = 28.dp,
                                petalSize = 28.dp,
                                strokeWidth = 2.5.dp,
                            )
                        }

                        is VirtualDisplayStage.Running -> {
                            if (morphBitmap != null) {
                                FrameImage(bitmap = morphBitmap, blurDp = frameBlurDp)
                            } else {
                                ZafiroLoadingIndicator(
                                    color = colors.primary,
                                    size = 28.dp,
                                    petalSize = 28.dp,
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        }
                    }
                }

            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(cardBorderWidth, cardBorderColor, cardShape),
            )
        }

        if (layoutSpec != null && barContentAlpha > 0f) {
            val placement = resolveCapsulePlacement(renderedRect, layoutSpec)
            if (placement.side != CapsuleSide.None) {
                val capsuleHeightPx = with(density) { EXPANDED_CAPSULE_HEIGHT_DP.roundToPx() }
                val capsuleOffsetX = if (placement.side == CapsuleSide.Right) {
                    renderedRect.right + layoutSpec.capsuleGapPx - windowOriginX
                } else {
                    renderedRect.left - layoutSpec.capsuleGapPx - layoutSpec.capsuleWidthPx - windowOriginX
                }
                val capsuleOffsetY = cardOffsetY + (renderedRect.height - capsuleHeightPx) / 2
                val capsuleShape = G2CapsuleShape()
                Column(
                    modifier = Modifier
                        .offset { IntOffset(capsuleOffsetX, capsuleOffsetY) }
                        .width(with(density) { layoutSpec.capsuleWidthPx.toDp() })
                        .alpha(barContentAlpha)
                        .clip(capsuleShape)
                        .background(colors.surfaceContainerHigh)
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.5f), capsuleShape)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    NavKeyButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        onClick = {
                            if (interactive) {
                                if (currentStage is VirtualDisplayStage.AppPicker) {
                                    if (!onReturnFromAppPicker()) {
                                        onNavKey(KeyEvent.KEYCODE_BACK)
                                    }
                                } else {
                                    onNavKey(KeyEvent.KEYCODE_BACK)
                                }
                            }
                        },
                    )
                    NavKeyButton(
                        icon = IconNavHome,
                        contentDescription = "Home",
                        onClick = { if (interactive) onEnterAppPicker() },
                    )
                    Box(
                        modifier = Modifier.height(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 18.dp, height = 1.dp)
                                .background(colors.outlineVariant),
                        )
                    }
                    NavKeyButton(
                        icon = IconNavMinimize,
                        contentDescription = "Collapse",
                        onClick = { if (interactive) onCollapse() },
                    )
                    NavKeyButton(
                        icon = Icons.Default.Close,
                        contentDescription = "Close",
                        onClick = { if (interactive) onClose() },
                    )
                }
            }
        }

        if (interactive) {
            ResizeCorner.entries.forEach { corner ->
                val cornerX = when (corner) {
                    ResizeCorner.TopLeft, ResizeCorner.BottomLeft -> cardOffsetX - cornerHalfPx
                    ResizeCorner.TopRight, ResizeCorner.BottomRight -> cardOffsetX + renderedRect.width - cornerHalfPx
                }
                val cornerY = when (corner) {
                    ResizeCorner.TopLeft, ResizeCorner.TopRight -> cardOffsetY - cornerHalfPx
                    ResizeCorner.BottomLeft, ResizeCorner.BottomRight -> cardOffsetY + renderedRect.height - cornerHalfPx
                }
                CornerResizeTouchZone(
                    corner = corner,
                    size = cornerTouchSize,
                    onResizeStart = onResizeStart,
                    onResizeMove = onResizeMove,
                    onResizeEnd = onResizeEnd,
                    modifier = Modifier.offset { IntOffset(cornerX, cornerY) },
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CornerResizeTouchZone(
    corner: ResizeCorner,
    size: Dp,
    onResizeStart: (ResizeCorner) -> Unit,
    onResizeMove: (Float, Float) -> Unit,
    onResizeEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var isDragging by remember { mutableStateOf(false) }
    var downRawX by remember { mutableFloatStateOf(0f) }
    var downRawY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .size(size)
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        isDragging = true
                        downRawX = event.rawX
                        downRawY = event.rawY
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onResizeStart(corner)
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (!isDragging) return@pointerInteropFilter false
                        onResizeMove(event.rawX - downRawX, event.rawY - downRawY)
                        true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!isDragging) return@pointerInteropFilter false
                        isDragging = false
                        onResizeEnd()
                        true
                    }

                    else -> isDragging
                }
            },
    )
}

private data class ScreenOverlayMetrics(
    val widthPx: Int,
    val heightPx: Int,
    val insetLeftPx: Int,
    val insetTopPx: Int,
    val insetRightPx: Int,
    val insetBottomPx: Int,
)

private fun resolveScreenMetrics(
    context: Context,
    manager: WindowManager,
    density: Float,
): ScreenOverlayMetrics {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val windowMetrics = manager.maximumWindowMetrics
        val bounds = windowMetrics.bounds
        val insets = windowMetrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        return ScreenOverlayMetrics(
            widthPx = bounds.width(),
            heightPx = bounds.height(),
            insetLeftPx = insets.left,
            insetTopPx = insets.top,
            insetRightPx = insets.right,
            insetBottomPx = insets.bottom,
        )
    }
    val dm = context.resources.displayMetrics
    val fallbackInset = (32 * density).roundToInt()
    return ScreenOverlayMetrics(
        widthPx = dm.widthPixels,
        heightPx = dm.heightPixels,
        insetLeftPx = 0,
        insetTopPx = fallbackInset,
        insetRightPx = 0,
        insetBottomPx = fallbackInset,
    )
}

private val EXPANDED_TOP_BAR_HEIGHT_DP = 20.dp
private val EXPANDED_CAPSULE_WIDTH_DP = 38.dp
private val EXPANDED_CAPSULE_GAP_DP = 8.dp
private val EXPANDED_CAPSULE_HEIGHT_DP = 168.dp
private val EXPANDED_OUTER_MARGIN_H_DP = 16.dp
private val EXPANDED_OUTER_MARGIN_V_DP = 24.dp
private val EXPANDED_HANDLE_GUTTER_DP = 10.dp
private val EXPANDED_MIN_WIDTH_DP = 172.dp

private const val MORPH_BLUR_HOLD = 20f
private const val LANDSCAPE_PREVIEW_ROTATION_DEGREES = 90f
private const val EXPAND_LIVE_FROM = 0.86f
private const val COLLAPSE_LIVE_UNTIL = 0.88f

// WHY: holds blur across mid-morph so the live/still frame handoff stays seamless on expand and collapse.
private fun morphBlurRadius(progress: Float, closing: Boolean): Float {
    val p = progress.coerceIn(0f, 1f)
    val radius = if (closing) {
        when {
            p > 0.90f -> MORPH_BLUR_HOLD * ((1f - p) / 0.10f)
            p > 0.22f -> MORPH_BLUR_HOLD
            else -> MORPH_BLUR_HOLD * (p / 0.22f)
        }
    } else {
        when {
            p < 0.16f -> MORPH_BLUR_HOLD * (p / 0.16f)
            p < 0.92f -> MORPH_BLUR_HOLD
            else -> MORPH_BLUR_HOLD * ((1f - p) / 0.08f)
        }
    }
    return radius.coerceIn(0f, MORPH_BLUR_HOLD)
}

private fun morphShowsLive(progress: Float, closing: Boolean): Boolean {
    return if (closing) progress > COLLAPSE_LIVE_UNTIL else progress >= EXPAND_LIVE_FROM
}

internal fun mapPointToVirtualDisplay(
    x: Float,
    y: Float,
    viewWidthPx: Float,
    viewHeightPx: Float,
    virtualWidthPx: Float,
    virtualHeightPx: Float,
): Pair<Float, Float> {
    if (virtualWidthPx < virtualHeightPx) {
        return (x * virtualWidthPx / viewWidthPx) to (y * virtualHeightPx / viewHeightPx)
    }
    val dx = x - viewWidthPx / 2f
    val dy = y - viewHeightPx / 2f
    val layerX = dy + viewHeightPx / 2f
    val layerY = -dx + viewWidthPx / 2f
    return (layerX * virtualWidthPx / viewHeightPx) to (layerY * virtualHeightPx / viewWidthPx)
}

private fun copyStill(source: Bitmap?): Bitmap? {
    if (source == null || source.isRecycled) return null
    return runCatchingCancellable {
        source.copy(source.config ?: Bitmap.Config.ARGB_8888, false)
    }.getOrNull()
}

@Composable
private fun CircleActionButton(
    icon: ImageVector,
    contentDescription: String?,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.50f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, radius = size / 2),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
            tint = Color.White.copy(alpha = 0.95f),
        )
    }
}

@Composable
private fun NavKeyButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, radius = 18.dp),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private val IconNavHome: ImageVector by lazy {
    ImageVector.Builder(
        name = "NavHome",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 4f)
            lineTo(20f, 10.5f)
            lineTo(20f, 20f)
            lineTo(4f, 20f)
            lineTo(4f, 10.5f)
            close()
        }
    }.build()
}

private val IconNavMinimize: ImageVector by lazy {
    ImageVector.Builder(
        name = "NavMinimize",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.4f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(6f, 12f)
            lineTo(18f, 12f)
        }
    }.build()
}
