// githooks:ignore-file file-token-limit
package com.niki914.zafiro.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.niki914.logging.Logger
import com.niki914.uikit.base.BaseTheme
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.Approver
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.isRunning
import com.niki914.zafiro.api.telemetry.Metrics
import com.niki914.zafiro.api.text.PreviewMarkers
import com.niki914.zafiro.app.MainActivity
import com.niki914.zafiro.app.ui.model.ThemeController
import com.niki914.zafiro.app.ui.model.ToolPresentation
import com.niki914.zafiro.remoteview.floatingball.DockSide
import com.niki914.zafiro.remoteview.floatingball.FloatingBallCollapsedBall
import com.niki914.zafiro.remoteview.floatingball.FloatingBallDetailMorphCard
import com.niki914.zafiro.remoteview.floatingball.FloatingBallEffect
import com.niki914.zafiro.remoteview.floatingball.FloatingBallIntent
import com.niki914.zafiro.remoteview.floatingball.FloatingBallMorphCard
import com.niki914.zafiro.remoteview.floatingball.FloatingBallState
import com.niki914.zafiro.remoteview.floatingball.FloatingBallTokens
import com.niki914.zafiro.remoteview.floatingball.FloatingBallViewModel
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

// WHY: three constant-size WindowManager windows (ball, card, detail) avoid SurfaceFlinger resize tearing and tween artifacts.
@SuppressLint("StaticFieldLeak")
object FloatingBallOverlayManager {

    private const val TAG = "niki914_zafiro_FloatingBallOverlay"
    private const val INITIAL_Y_RATIO = 0.68f

    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var ballRootView: FloatingBallTouchLayout? = null
    private var cardRootView: FloatingCardTouchLayout? = null
    private var detailRootView: View? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var viewModel: FloatingBallViewModel? = null

    val ballState: FloatingBallState
        get() = viewModel?.uiStateFlow?.value?.ballState ?: FloatingBallState.Collapsed
    val dockSide: DockSide
        get() = viewModel?.uiStateFlow?.value?.dockSide ?: DockSide.Right
    val isSubmerged: Boolean
        get() = viewModel?.uiStateFlow?.value?.isSubmerged ?: true
    val yRatio: Float
        get() = viewModel?.uiStateFlow?.value?.yRatio ?: INITIAL_Y_RATIO

    val activeApprovalRequest: ApprovalRequest?
        get() = viewModel?.uiStateFlow?.value?.approvalRequest
    private var activeApprovalCont: CancellableContinuation<ApprovalDecision>? = null
    private var floatingBallApprover: FloatingBallApprover? = null

    val isShowing: Boolean
        get() = ballRootView != null

    private fun resolveApproval(decision: ApprovalDecision) {
        val cont = activeApprovalCont
        activeApprovalCont = null
        cont?.resume(decision)
    }

    private class FloatingBallApprover : Approver {
        override suspend fun decide(request: ApprovalRequest): ApprovalDecision {
            return suspendCancellableCoroutine { cont ->
                mainHandler.post {
                    activeApprovalCont = cont
                    viewModel?.sendIntent(FloatingBallIntent.UpdateApprovalRequest(request))
                }
                cont.invokeOnCancellation {
                    mainHandler.post {
                        if (viewModel?.uiStateFlow?.value?.approvalRequest == request) {
                            viewModel?.sendIntent(FloatingBallIntent.UpdateApprovalRequest(null))
                        }
                        if (activeApprovalCont === cont) {
                            activeApprovalCont = null
                        }
                    }
                }
            }
        }
    }

    fun show(context: Context) {
        mainHandler.post {
            if (ballRootView != null) return@post

            val appContext = context.applicationContext
            val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            windowManager = wm

            val density = appContext.resources.displayMetrics.density
            val screenWidth = appContext.resources.displayMetrics.widthPixels
            val screenHeight = appContext.resources.displayMetrics.heightPixels

            val ballWidthPx = (FloatingBallTokens.buttonDiameter * density).toInt()
            val ballHeightPx = (FloatingBallTokens.buttonDiameter * density).toInt()
            val cardWidthPx = (FloatingBallTokens.expandedWidth * density).toInt()
            val cardHeightPx = (FloatingBallTokens.expandedHeight * density).toInt()

            val currentOffsetDp = XRepo.floatingBallSubmergedOffsetDpSetting.value
            val currentOpacityPercent = XRepo.floatingBallOpacityPercentSetting.value
            val submergedPx = (currentOffsetDp * density).toInt()
            val initialX = if (dockSide.isLeft) {
                -submergedPx
            } else {
                screenWidth - (ballWidthPx - submergedPx)
            }
            val initialY = (screenHeight * INITIAL_Y_RATIO).toInt()
            val initialAnchorXPx = if (dockSide.isRight) {
                (FloatingBallTokens.rightAnchorX * density).toInt()
            } else {
                (FloatingBallTokens.leftAnchorX * density).toInt()
            }

            val ballLp = WindowManager.LayoutParams(
                ballWidthPx,
                ballHeightPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initialX
                y = initialY
                windowAnimations = 0
            }

            val cardLp = WindowManager.LayoutParams(
                cardWidthPx,
                cardHeightPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initialX - initialAnchorXPx
                y = initialY - ((FloatingBallTokens.anchorY) * density).toInt()
                windowAnimations = 0
            }

            val owner = OverlayLifecycleOwner().apply {
                onCreate()
                onStart()
                onResume()
            }
            lifecycleOwner = owner

            val vmInstance = FloatingBallViewModel()
            viewModel = vmInstance

            val approver = FloatingBallApprover()
            floatingBallApprover = approver
            val agentControl = runCatching { requireService<AgentControl>() }.getOrNull()
            agentControl?.addApprover(approver)

            lateinit var ballLayout: FloatingBallTouchLayout
            lateinit var cardLayout: FloatingCardTouchLayout

            owner.lifecycleScope.launch {
                vmInstance.uiEffect.collect { effect ->
                    when (effect) {
                        FloatingBallEffect.ExpandCard -> {
                            ballLayout.requestExpand()
                        }

                        is FloatingBallEffect.CollapseCard -> {
                            cardLayout.requestCollapse(effect.snapDock)
                        }

                        FloatingBallEffect.ShowDetail -> {
                            showDetailWindow(appContext, wm, owner)
                        }

                        FloatingBallEffect.DismissDetail -> {
                            if (detailRootView != null) {
                                cardRootView?.makeVisibleAndNotifyDrawn {
                                    removeDetailWindow()
                                } ?: removeDetailWindow()
                            }
                        }

                        is FloatingBallEffect.SettleApproval -> {
                            resolveApproval(effect.decision)
                        }

                        FloatingBallEffect.RequestStopAgent -> {
                            runCatching { requireService<AgentControl>() }.getOrNull()?.stop()
                        }

                        FloatingBallEffect.LaunchApp -> {
                            val intent = Intent(appContext, MainActivity::class.java).apply {
                                flags =
                                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                            appContext.startActivity(intent)
                        }
                    }
                }
            }

            owner.lifecycleScope.launch {
                agentControl?.status?.collect { state ->
                    vmInstance.sendIntent(
                        FloatingBallIntent.UpdateAgentStatus(
                            preview = when (state) {
                                is AgentState.Generating -> state.text?.let(PreviewMarkers::strip)
                                is AgentState.Thinking -> state.text?.let(PreviewMarkers::strip)
                                is AgentState.Idle -> state.lastText?.let(PreviewMarkers::strip)
                                is AgentState.ToolRunning ->
                                    ToolPresentation.runningText(
                                        appContext,
                                        state.toolName,
                                        state.label
                                    )

                                is AgentState.WaitingApproval,
                                AgentState.Stopping -> null
                            },
                            isRunning = state.isRunning,
                            lastOutcome = (state as? AgentState.Idle)?.lastOutcome,
                        )
                    )
                }
            }

            ballLayout = FloatingBallTouchLayout(
                context = appContext,
                wm = wm,
                lp = ballLp,
                initialBallX = initialX,
                initialBallY = initialY,
                dockSideProvider = { dockSide },
                isSubmergedProvider = { isSubmerged },
                onRequestExpand = {
                    val currentDock = vmInstance.uiStateFlow.value.dockSide
                    cardLayout.openAt(ballLayout.ballX, ballLayout.ballY, currentDock)
                    vmInstance.sendIntent(FloatingBallIntent.CommitExpand)
                },
                onDockSideChanged = { newDock ->
                    vmInstance.sendIntent(FloatingBallIntent.UpdateDockSide(newDock))
                },
                onSnapFinished = { newDock, submerged ->
                    vmInstance.sendIntent(FloatingBallIntent.UpdateDockSide(newDock))
                    vmInstance.sendIntent(FloatingBallIntent.UpdateSubmerged(submerged))
                },
                onPositionUpdated = { newYRatio ->
                    vmInstance.sendIntent(FloatingBallIntent.UpdatePosition(newYRatio))
                },
            ).apply {
                val initialAlpha = (currentOpacityPercent / 100f).coerceIn(0.1f, 1f)
                updateVisualParams(currentOffsetDp, currentOpacityPercent)
                alpha = initialAlpha
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
            }

            owner.lifecycleScope.launch {
                combine(
                    XRepo.floatingBallSubmergedOffsetDpSetting,
                    XRepo.floatingBallOpacityPercentSetting,
                ) { offset, opacity ->
                    offset to opacity
                }.collect { (offset, opacity) ->
                    ballLayout.updateVisualParams(offset, opacity)
                }
            }

            val ballComposeView = ComposeView(appContext).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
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
                        FloatingBallCollapsedBall(
                            onClick = {
                                Metrics.featureUse("floating_ball")
                                vmInstance.sendIntent(FloatingBallIntent.RequestExpand)
                            },
                        )
                    }
                }
            }
            ballLayout.addView(ballComposeView)
            ballRootView = ballLayout

            cardLayout = FloatingCardTouchLayout(
                context = appContext,
                wm = wm,
                lp = cardLp,
                initialBallX = initialX,
                initialBallY = initialY,
                onCardDragged = { newBallX, newBallY, newDock ->
                    ballLayout.syncPosition(newBallX, newBallY)
                    vmInstance.sendIntent(FloatingBallIntent.UpdateDockSide(newDock))
                },
                onRequestCollapse = { snapDock ->
                    vmInstance.sendIntent(FloatingBallIntent.RequestCollapse(snapDock = snapDock))
                },
                onCardCollapseStarting = { anchorX, anchorY ->
                    ballLayout.syncPosition(anchorX, anchorY)
                    ballLayout.alpha = 1f
                    ballLayout.visibility = View.VISIBLE
                },
                onCardCollapseCompleted = { finalBallX, finalBallY, snapDock ->
                    ballLayout.syncPosition(finalBallX, finalBallY)
                    ballLayout.visibility = View.VISIBLE
                    ballLayout.alpha = 1f
                    cardLayout.visibility = View.GONE
                    if (snapDock != null) {
                        vmInstance.sendIntent(FloatingBallIntent.UpdateDockSide(snapDock))
                        vmInstance.sendIntent(FloatingBallIntent.UpdateSubmerged(true))
                        ballLayout.snapToEdge(snapDock)
                    } else {
                        vmInstance.sendIntent(FloatingBallIntent.UpdateSubmerged(false))
                    }
                },
            ).apply {
                visibility = View.GONE
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
            }

            val cardComposeView = ComposeView(appContext).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    val themePrefs = ThemeController.prefs
                    val isSystemDark = isSystemInDarkTheme()
                    val isDark = themePrefs.resolveDarkTheme(isSystemDark)
                    val seed = themePrefs.seedColor?.let { Color(it) }

                    val uiState by vmInstance.uiStateFlow.collectAsState()

                    BaseTheme(
                        darkTheme = isDark,
                        dynamicColor = themePrefs.seedColor == null,
                        seedColor = seed,
                        themeStyle = themePrefs.themeStyle,
                        uiStyleLookup = ThemeController.uiStyleLookup(),
                    ) {
                        FloatingBallMorphCard(
                            state = uiState.ballState,
                            dockSide = uiState.dockSide,
                            preview = uiState.preview,
                            approvalRequest = uiState.approvalRequest,
                            isApprovalPending = uiState.isApprovalPending,
                            isStopEnabled = uiState.isStopEnabled,
                            onBallClick = {},
                            onMinimize = {
                                vmInstance.sendIntent(FloatingBallIntent.RequestCollapse())
                            },
                            onJumpToApp = {
                                vmInstance.sendIntent(FloatingBallIntent.JumpToApp)
                            },
                            onStop = {
                                vmInstance.sendIntent(FloatingBallIntent.StopAgent)
                            },
                            onAllow = {
                                vmInstance.sendIntent(FloatingBallIntent.AllowApproval)
                            },
                            onDeny = {
                                vmInstance.sendIntent(FloatingBallIntent.DenyApproval)
                            },
                            onOpenDetail = {
                                vmInstance.sendIntent(FloatingBallIntent.OpenDetail)
                            },
                            onCollapseFinished = {
                                cardLayout.notifyCollapseFinished()
                            },
                            onBallAlphaChanged = { alpha ->
                                ballLayout.alpha = alpha
                                if (alpha <= 0f) {
                                    ballLayout.visibility = View.INVISIBLE
                                    ballLayout.alpha = 1f
                                } else {
                                    ballLayout.visibility = View.VISIBLE
                                }
                            },
                        )
                    }
                }
            }
            cardLayout.addView(cardComposeView)
            cardRootView = cardLayout

            try {
                wm.addView(ballLayout, ballLp)
                wm.addView(cardLayout, cardLp)
                Logger.i(TAG, "FloatingBall 2 windows added to WindowManager (ball, card)")
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to add FloatingBall windows", e)
                dismiss()
            }
        }
    }

    fun dismiss() {
        mainHandler.post {
            floatingBallApprover?.let { approver ->
                runCatching { requireService<AgentControl>() }.getOrNull()?.removeApprover(approver)
            }
            floatingBallApprover = null
            resolveApproval(ApprovalDecision.Abstain)

            removeDetailWindow()

            val wm = windowManager

            ballRootView?.let {
                try {
                    wm?.removeViewImmediate(it)
                } catch (e: Exception) {
                    Logger.w(TAG, "Failed to remove ball window", e)
                }
            }

            cardRootView?.let {
                try {
                    wm?.removeViewImmediate(it)
                } catch (e: Exception) {
                    Logger.w(TAG, "Failed to remove card window", e)
                }
            }

            lifecycleOwner?.let {
                it.onPause()
                it.onStop()
                it.onDestroy()
            }

            ballRootView = null
            cardRootView = null
            detailRootView = null
            viewModel = null
            windowManager = null
            lifecycleOwner = null
            Logger.i(TAG, "FloatingBall 3 windows dismissed")
        }
    }


    private fun showDetailWindow(
        appContext: Context,
        wm: WindowManager,
        owner: OverlayLifecycleOwner
    ) {
        if (detailRootView != null) return
        val vm = viewModel ?: return
        val request = vm.uiStateFlow.value.approvalRequest ?: return
        val cardLayout = cardRootView ?: return

        val density = appContext.resources.displayMetrics.density
        val cardXDp = (cardLayout.cardX / density).dp
        val cardYDp = (cardLayout.cardY / density).dp

        // WHY: keep cardLayout visible underneath until detail window renders its first frame to prevent flicker.
        val detailLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
        }

        val composeView = ComposeView(appContext).apply {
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
                    val uiState by vm.uiStateFlow.collectAsState()
                    FloatingBallDetailMorphCard(
                        startCardX = cardXDp,
                        startCardY = cardYDp,
                        request = request,
                        preview = uiState.preview,
                        isStopEnabled = uiState.isStopEnabled,
                        onAllow = {
                            cardLayout.makeVisibleAndNotifyDrawn {
                                removeDetailWindow()
                                viewModel?.sendIntent(FloatingBallIntent.AllowApproval)
                            }
                        },
                        onDeny = {
                            cardLayout.makeVisibleAndNotifyDrawn {
                                removeDetailWindow()
                                viewModel?.sendIntent(FloatingBallIntent.DenyApproval)
                            }
                        },
                        onFirstFrameReady = {
                            cardRootView?.visibility = View.INVISIBLE
                        },
                        onCollapseFinished = {
                            cardLayout.makeVisibleAndNotifyDrawn {
                                removeDetailWindow()
                                viewModel?.sendIntent(FloatingBallIntent.CloseDetail)
                            }
                        },
                    )
                }
            }
        }

        detailRootView = composeView
        try {
            wm.addView(composeView, detailLp)
            Logger.i(TAG, "FloatingBall detail window added on-demand")
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to add detail window", e)
            removeDetailWindow()
        }
    }

    private fun removeDetailWindow() {
        val view = detailRootView ?: return
        detailRootView = null
        try {
            windowManager?.removeViewImmediate(view)
            Logger.i(TAG, "FloatingBall detail window removed")
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to remove detail window", e)
        }
    }
}
