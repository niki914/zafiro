// githooks:ignore-file file-token-limit
package com.niki914.zafiro.app.ui.home

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.niki914.uikit.dialog.LocalHasActiveDialog
import com.niki914.uikit.dialog.ZafiroConfirmationDialog
import com.niki914.uikit.screen.ReportTitleBarCollapsed
import com.niki914.uikit.scroll.rememberZafiroOverscrollController
import com.niki914.uikit.infra.nav.pageViewModel
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.notification.TurnNotificationManager
import com.niki914.zafiro.app.ui.chat.helper.rememberScrollFollowState
import com.niki914.zafiro.app.ui.helper.ZafiroToast
import com.niki914.zafiro.app.ui.home.dialog.ConsentDialog
import com.niki914.zafiro.app.ui.home.dialog.ToolPermissionDialog
import com.niki914.zafiro.app.ui.home.dialog.UpdateAvailableDialog
import com.niki914.zafiro.app.ui.home.header.HomeConfigPopover
import com.niki914.zafiro.app.ui.home.header.HomeModelSwitchSheet
import com.niki914.zafiro.app.ui.home.header.HomeTitleConfigChip
import com.niki914.zafiro.app.ui.home.header.HomeTopBarContribution
import com.niki914.zafiro.app.ui.model.ModelChooserStyle
import com.niki914.zafiro.app.ui.model.home.FileAttachReason
import com.niki914.zafiro.app.ui.model.home.HomeChatEffect
import com.niki914.zafiro.app.ui.model.home.HomeChatIntent
import com.niki914.zafiro.app.ui.model.home.HomeChatViewModel
import com.niki914.zafiro.app.ui.model.home.MessageActionsDisplay
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.repo.UpdateCheckHolder
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.findService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// WHY: process-level guard so cold-start autofocus runs only on the first Home entry.
private var composerAutoFocusDone = false
private const val AUTO_FOCUS_MAX_ATTEMPTS = 20
private const val AUTO_FOCUS_RETRY_INTERVAL_MILLIS = 150L

@Composable
fun HomePageContent(
    isCurrentPage: Boolean = true,
    selectedConversationId: String?,
    onConversationSelectionConsumed: (String) -> Unit,
    onActiveConversationChanged: (String?) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenVirtualDisplay: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
) {
    val viewModel = pageViewModel<HomeChatViewModel>()
    val latestViewModel by rememberUpdatedState(viewModel)
    val latestOnOpenHistory by rememberUpdatedState(onOpenHistory)
    val latestOnOpenVirtualDisplay by rememberUpdatedState(onOpenVirtualDisplay)
    val latestOnOpenSettings by rememberUpdatedState(onOpenSettings)
    val latestOnConversationSelectionConsumed by rememberUpdatedState(
        onConversationSelectionConsumed
    )
    val latestOnActiveConversationChanged by rememberUpdatedState(onActiveConversationChanged)
    val uiState by viewModel.uiStateFlow.collectAsState()
    val latestUiState by rememberUpdatedState(uiState)

    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is HomeChatEffect.FileAttachFailed -> ZafiroToast.show(
                    when (effect.reason) {
                        FileAttachReason.Unresolvable -> R.string.ui_home_attach_unresolvable
                        FileAttachReason.NoPermission -> R.string.ui_home_attach_no_permission
                        FileAttachReason.Unreadable -> R.string.ui_home_attach_unreadable
                    }
                )

                HomeChatEffect.EmptyInputAttempted -> ZafiroToast.show(R.string.ui_toast_empty_input)
                HomeChatEffect.AgentBusy -> ZafiroToast.show(R.string.ui_toast_generating)
                HomeChatEffect.NoCompactableHistory -> ZafiroToast.show(R.string.ui_toast_no_compactable_history)
                HomeChatEffect.VirtualDisplayRequiresConversation ->
                    ZafiroToast.show(R.string.ui_virtual_display_requires_conversation)
                is HomeChatEffect.OpenVirtualDisplayPage -> latestOnOpenVirtualDisplay(effect.conversationId)
            }
        }
    }
    val alwaysShowActions by XRepo.alwaysShowMessageActionsSetting.collectAsState()
    val alwaysShowDetailedToolOutput by XRepo.alwaysShowDetailedToolOutputSetting.collectAsState()
    val actionsDisplay = if (alwaysShowActions) {
        MessageActionsDisplay.Always
    } else {
        MessageActionsDisplay.OnTap
    }
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val overscrollController = rememberZafiroOverscrollController()
    val scrollOffsetThresholdPx = with(density) { 1.dp.roundToPx() }

    // WHY: ReportTitleBarCollapsed must be driven explicitly because programmatic list scrolling and nested scrollable tool cards bypass the shell's scroll accumulator.
    ReportTitleBarCollapsed {
        if (uiState.turns.isEmpty() || uiState.isLoadingConversation) {
            overscrollController.overscrollOffset.value < 0f
        } else {
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > scrollOffsetThresholdPx ||
                overscrollController.overscrollOffset.value < 0f
        }
    }

    val imeBottom = with(density) { WindowInsets.ime.getBottom(this).toDp() }
    val navigationBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    var isComposerFocused by remember { mutableStateOf(false) }
    val effectiveImeBottom = if (isComposerFocused) imeBottom else 0.dp
    val isKeyboardActive = imeBottom > 0.dp || (isComposerFocused && uiState.input.isNotEmpty())
    LaunchedEffect(isKeyboardActive) {
        if (isKeyboardActive) {
            viewModel.sendIntent(HomeChatIntent.Warmup)
        }
    }
    val composerGap = navigationBottom + 20.dp
    val composerBottomPadding = (effectiveImeBottom + 12.dp).coerceAtLeast(composerGap)
    // WHY: seed with ZafiroChatComposer's 68dp minHeight before the first layout pass reports actual size.
    val composerHeight = remember { mutableStateOf(68.dp) }
    val bottomThresholdPx = with(density) { 24.dp.roundToPx() }
    val lastTurn = uiState.turns.lastOrNull()
    var pendingViewportAnchor by remember { mutableStateOf<ViewportAnchor?>(null) }
    var lastFollowedConversationId by rememberSaveable { mutableStateOf<String?>(null) }

    val bottomContentVersion = remember(
        uiState.currentConversationId,
        uiState.isLoadingConversation,
        uiState.isGenerating,
        uiState.turns.size,
        lastTurn?.id,
    ) {
        listOf(
            uiState.currentConversationId,
            uiState.isLoadingConversation,
            uiState.isGenerating,
            uiState.turns.size,
            lastTurn?.id,
        )
    }
    val isAtBottom by remember(listState, bottomThresholdPx) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            if (layoutInfo.totalItemsCount == 0 || (layoutInfo.totalItemsCount == 1 && uiState.turns.isEmpty())) {
                return@derivedStateOf true
            }
            val lastVisibleItem =
                layoutInfo.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            val viewportBottom = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
            val lastItemBottom = lastVisibleItem.offset + lastVisibleItem.size
            lastVisibleItem.index == layoutInfo.totalItemsCount - 1 &&
                kotlin.math.abs(lastItemBottom - viewportBottom) <= bottomThresholdPx
        }
    }
    val shouldFollowBottomState = rememberScrollFollowState(
        interactionSource = listState.interactionSource,
        isScrollInProgress = { listState.isScrollInProgress },
        isAtEnd = { isAtBottom },
    )
    var shouldFollowBottom by shouldFollowBottomState
    val dismissInputFocus = remember(focusManager, keyboardController) {
        {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
        }
    }

    LaunchedEffect(bottomContentVersion) {
        if (uiState.turns.isEmpty()) {
            listState.scrollToItem(0, 0)
            return@LaunchedEffect
        }
        if (uiState.isLoadingConversation) {
            return@LaunchedEffect
        }
        val anchor = pendingViewportAnchor
        if (anchor != null) {
            val maxIndex = (uiState.turns.size - 1).coerceAtLeast(0)
            if (anchor.index in 0..maxIndex) {
                val safeOffset = anchor.offset.coerceAtLeast(0)
                listState.scrollToItem(anchor.index, safeOffset)
                pendingViewportAnchor = null
                shouldFollowBottom = anchor.followOnGeneration
                lastFollowedConversationId = uiState.currentConversationId
            }
        } else if (uiState.currentConversationId != lastFollowedConversationId) {
            lastFollowedConversationId = uiState.currentConversationId
            val unreadTurnId = uiState.unreadTurnId
            val unreadIndex = if (unreadTurnId != null) {
                uiState.turns.indexOfFirst { it.id == unreadTurnId }.takeIf { it >= 0 }
            } else null

            if (unreadIndex != null) {
                listState.scrollToItem(unreadIndex, 0)
                shouldFollowBottom = false
                viewModel.sendIntent(HomeChatIntent.ClearUnread(uiState.currentConversationId ?: ""))
            } else {
                listState.scrollToItem(uiState.turns.size)
                shouldFollowBottom = true
            }
        }
    }

    LaunchedEffect(shouldFollowBottom) {
        if (!shouldFollowBottom) return@LaunchedEffect
        snapshotFlow {
            if (listState.isScrollInProgress) return@snapshotFlow 0
            val layout = listState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull() ?: return@snapshotFlow 0
            val isAtTail = last.index >= layout.totalItemsCount - 2
            if (!isAtTail) return@snapshotFlow 0

            val viewportBottom = layout.viewportEndOffset - layout.afterContentPadding
            val lastEnd = last.offset + last.size
            val overflow = lastEnd - viewportBottom
            if (overflow > 1) overflow else 0
        }.collectLatest { overflow ->
            if (overflow <= 0 || !shouldFollowBottom) return@collectLatest
            if (uiState.isLoadingConversation || uiState.turns.isEmpty()) return@collectLatest
            listState.scrollBy(overflow.toFloat())
        }
    }
    LaunchedEffect(selectedConversationId) {
        val id = selectedConversationId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        shouldFollowBottom = true
        pendingViewportAnchor = null
        latestViewModel.sendIntent(HomeChatIntent.LoadConversation(id))
        latestOnConversationSelectionConsumed(id)
        TurnNotificationManager.cancelNotification(id)
    }
    LaunchedEffect(uiState.currentConversationId) {
        latestOnActiveConversationChanged(uiState.currentConversationId)
    }
    DisposableEffect(isCurrentPage, uiState.currentConversationId) {
        findService<ApplicationService>()?.setHomeChatActive(isCurrentPage)
        TurnNotificationManager.visibleConversationId =
            if (isCurrentPage) uiState.currentConversationId else null
        onDispose {
            findService<ApplicationService>()?.setHomeChatActive(false)
            if (TurnNotificationManager.visibleConversationId == uiState.currentConversationId) {
                TurnNotificationManager.visibleConversationId = null
            }
        }
    }
    LaunchedEffect(isCurrentPage, uiState.currentConversationId, uiState.isGenerating) {
        if (isCurrentPage && !uiState.isGenerating) {
            val id = uiState.currentConversationId
            if (!id.isNullOrBlank()) {
                latestViewModel.sendIntent(HomeChatIntent.ClearUnread(id))
            }
        }
    }

    LaunchedEffect(isCurrentPage) {
        if (isCurrentPage) {
            latestViewModel.sendIntent(HomeChatIntent.RefreshConfigs)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (latestUiState.isConfigMenuVisible) {
                latestViewModel.sendIntent(HomeChatIntent.DismissConfigMenu)
            }
        }
    }

    val rectSaver = remember {
        Saver<Rect?, List<Float>>(
            save = { rect -> rect?.let { listOf(it.left, it.top, it.right, it.bottom) } },
            restore = { list -> Rect(list[0], list[1], list[2], list[3]) },
        )
    }
    var titleAnchorBounds by rememberSaveable(stateSaver = rectSaver) {
        mutableStateOf<Rect?>(null)
    }

    val titleContent: @Composable () -> Unit = remember {
        {
            HomeTitleConfigChip(
                uiStateProvider = { latestUiState },
                onChipClick = {
                    latestViewModel.sendIntent(HomeChatIntent.OpenConfigMenu)
                },
                onAnchorBoundsChanged = { bounds ->
                    titleAnchorBounds = bounds
                },
            )
        }
    }

    val modelChooserStyle by XRepo.modelChooserStyleSetting.collectAsState()

    HomeTopBarContribution(
        isConfigMenuVisible = uiState.isConfigMenuVisible,
        isTitleOccluded = uiState.isConfigMenuVisible &&
            modelChooserStyle == ModelChooserStyle.Compact.storageKey,
        onDismissConfigMenu = {
            latestViewModel.sendIntent(HomeChatIntent.DismissConfigMenu)
        },
        onOpenHistory = latestOnOpenHistory,
        onNewConversation = {
            shouldFollowBottom = true
            pendingViewportAnchor = null
            latestViewModel.sendIntent(HomeChatIntent.NewConversation)
        },
        onOpenVirtualDisplay = {
            latestViewModel.sendIntent(HomeChatIntent.OpenVirtualDisplay)
        },
        onOpenSettings = latestOnOpenSettings,
        titleContent = titleContent,
    )

    val composerFocusRequester = remember { FocusRequester() }

    if (modelChooserStyle == ModelChooserStyle.Compact.storageKey) {
        HomeConfigPopover(
            uiState = uiState,
            anchorBounds = titleAnchorBounds,
            onDismissRequest = {
                viewModel.sendIntent(HomeChatIntent.DismissConfigMenu)
            },
            onSelectConfig = { configId ->
                viewModel.sendIntent(HomeChatIntent.SelectConfig(configId))
                viewModel.sendIntent(HomeChatIntent.DismissConfigMenu)
            },
        )
    } else {
        HomeModelSwitchSheet(
            visible = uiState.isConfigMenuVisible,
            savedConfigs = uiState.savedConfigs,
            activeConfig = uiState.displayConfig,
            onDismissRequest = {
                viewModel.sendIntent(HomeChatIntent.DismissConfigMenu)
            },
            onSelectConfig = { configId ->
                viewModel.sendIntent(HomeChatIntent.SelectConfig(configId))
            },
            onSelectModel = { configId, modelId ->
                viewModel.sendIntent(HomeChatIntent.SelectModel(configId, modelId))
            },
            onUpdateThinkingLevel = { configId, wireValue ->
                viewModel.sendIntent(HomeChatIntent.UpdateThinkingLevel(configId, wireValue))
            },
        )
    }

    val hasActiveDialog = LocalHasActiveDialog.current
    // WHY: flip composerAutoFocusDone on the first effect run even if skipped or exhausted, so isGenerating toggling later never re-triggers autofocus.
    if (!composerAutoFocusDone && !uiState.isLoadingConversation && !hasActiveDialog) {
        LaunchedEffect(uiState.input.isBlank(), uiState.isGenerating) {
            if (uiState.input.isBlank() && !uiState.isGenerating) {
                repeat(AUTO_FOCUS_MAX_ATTEMPTS) {
                    delay(AUTO_FOCUS_RETRY_INTERVAL_MILLIS)
                    val focused = runCatchingCancellable { composerFocusRequester.requestFocus() }.isSuccess
                    if (focused) {
                        keyboardController?.show()
                        composerAutoFocusDone = true
                        return@LaunchedEffect
                    }
                }
            }
            composerAutoFocusDone = true
        }
    }

    HomePageContentBody(
        uiState = uiState,
        actionsDisplay = actionsDisplay,
        listState = listState,
        overscrollController = overscrollController,
        composerBottomPadding = composerBottomPadding,
        composerGap = composerGap,
        composerHeight = composerHeight,
        composerFocusRequester = composerFocusRequester,
        followBottom = shouldFollowBottomState,
        isAtBottom = isAtBottom,
        onContentTap = dismissInputFocus,
        onInputChange = { value ->
            viewModel.sendIntent(HomeChatIntent.InputChanged(value))
        },
        onSendClick = {
            if (!uiState.isLoadingConversation) {
                val query = uiState.input.trim()
                val hasAttachments =
                    uiState.pendingImages.isNotEmpty() || uiState.pendingFiles.isNotEmpty()
                if (query.isNotEmpty() || hasAttachments) {
                    dismissInputFocus()
                    if (!uiState.isGenerating) {
                        pendingViewportAnchor = ViewportAnchor(
                            index = uiState.turns.size,
                            offset = 0,
                            followOnGeneration = true,
                        )
                        shouldFollowBottom = true
                    }
                }
                viewModel.sendIntent(HomeChatIntent.Send)
            }
        },
        onStopClick = {
            viewModel.sendIntent(HomeChatIntent.StopGenerating)
        },
        pendingImages = uiState.pendingImages,
        pendingFiles = uiState.pendingFiles,
        onImageAttached = { uri ->
            viewModel.sendIntent(HomeChatIntent.ImageAttached(uri))
        },
        onRemoveImage = { id ->
            viewModel.sendIntent(HomeChatIntent.ImageRemoved(id))
        },
        onCameraCaptured = { uri, path ->
            viewModel.sendIntent(HomeChatIntent.CameraCaptured(uri, path))
        },
        onFileAttached = { uri ->
            viewModel.sendIntent(HomeChatIntent.FileAttached(uri))
        },
        onRemoveFile = { id ->
            viewModel.sendIntent(HomeChatIntent.FileRemoved(id))
        },
        onComposerFocusChanged = { focused ->
            isComposerFocused = focused
        },
        onReGenerate = { id ->
            val targetIndex = uiState.turns.indexOfFirst { it.id == id }.takeIf { it >= 0 }
                ?: listState.firstVisibleItemIndex
            pendingViewportAnchor = ViewportAnchor(targetIndex, 0, followOnGeneration = true)
            shouldFollowBottom = true
            viewModel.sendIntent(HomeChatIntent.ReGenerateAt(id))
        },
        onFork = { id ->
            val targetIndex = uiState.turns.indexOfFirst { it.id == id }.takeIf { it >= 0 }
                ?: listState.firstVisibleItemIndex
            pendingViewportAnchor = ViewportAnchor(targetIndex, 0, followOnGeneration = false)
            shouldFollowBottom = false
            viewModel.sendIntent(HomeChatIntent.ForkAt(id))
        },
        onRewind = { id ->
            shouldFollowBottom = true
            pendingViewportAnchor = null
            lastFollowedConversationId = null
            viewModel.sendIntent(HomeChatIntent.RewindAt(id))
        },
        expandedActionTurnId = uiState.expandedActionTurnId,
        expandedActionSource = uiState.expandedActionSource,
        activeThinkingKey = uiState.activeThinkingKey,
        onToggleActionRow = { turnId, source ->
            viewModel.sendIntent(
                HomeChatIntent.ToggleActionRow(turnId, source)
            )
        },
        turnBranches = uiState.turnBranches,
        onSwitchTurnBranch = { turnId, delta ->
            val targetIndex = uiState.turns.indexOfFirst { it.id == turnId }.takeIf { it >= 0 }
                ?: listState.firstVisibleItemIndex
            pendingViewportAnchor = ViewportAnchor(targetIndex, 0, followOnGeneration = false)
            shouldFollowBottom = false
            viewModel.sendIntent(HomeChatIntent.SwitchTurnBranch(turnId, delta))
        },
        alwaysShowDetailed = alwaysShowDetailedToolOutput,
        onToggleActionKey = { key, isExpanded ->
            viewModel.sendIntent(HomeChatIntent.ToggleActionKey(key, isExpanded))
        },
        virtualDisplayState = uiState.virtualDisplay,
        onOpenVirtualDisplay = {
            viewModel.sendIntent(HomeChatIntent.OpenVirtualDisplay)
        },
        onTerminateVirtualDisplay = {
            viewModel.sendIntent(HomeChatIntent.RequestTerminateVirtualDisplay)
        },
        onUndoSteering = {
            viewModel.sendIntent(HomeChatIntent.UndoSteering)
        },
        onDismissSteering = {
            viewModel.sendIntent(HomeChatIntent.DismissSteering)
        },
    )

    ZafiroConfirmationDialog(
        visible = uiState.showTerminateVirtualDisplayDialog,
        onDismissRequest = {
            viewModel.sendIntent(HomeChatIntent.DismissTerminateVirtualDisplay)
        },
        title = stringResource(R.string.ui_virtual_display_terminate_title),
        text = stringResource(R.string.ui_virtual_display_terminate_message),
        negativeButtonText = stringResource(R.string.dialog_cancel),
        positiveButtonText = stringResource(R.string.ui_virtual_display_card_terminate),
        onNegativeClick = {
            viewModel.sendIntent(HomeChatIntent.DismissTerminateVirtualDisplay)
        },
        onPositiveClick = {
            viewModel.sendIntent(HomeChatIntent.ConfirmTerminateVirtualDisplay)
        },
    )

    val updateCheckResult by UpdateCheckHolder.result.collectAsState()
    val dismissUpdateScope = rememberCoroutineScope()
    UpdateAvailableDialog(
        update = updateCheckResult,
        onDismiss = { dismissUpdateScope.launch { UpdateCheckHolder.dismiss() } },
    )

    when (val request = uiState.pendingApproval) {
        is ApprovalRequest.ToolExecution -> {
            ToolPermissionDialog(
                request = request,
                onAllow = { viewModel.sendIntent(HomeChatIntent.ResolveApproval(ApprovalDecision.Allow)) },
                onDeny = { viewModel.sendIntent(HomeChatIntent.ResolveApproval(ApprovalDecision.Deny)) },
            )
        }

        is ApprovalRequest.ScreenControlConsent -> {
            ConsentDialog(
                onAgree = { viewModel.sendIntent(HomeChatIntent.ResolveApproval(ApprovalDecision.Allow)) },
                onDeny = { viewModel.sendIntent(HomeChatIntent.ResolveApproval(ApprovalDecision.Deny)) },
                titleRes = R.string.screen_control_consent_title,
                bodyRes = R.string.screen_control_consent_body,
                agreeRes = R.string.screen_control_consent_agree,
                denyRes = R.string.screen_control_consent_deny,
            )
        }

        is ApprovalRequest.AppPatchConsent -> {
            ConsentDialog(
                onAgree = { viewModel.sendIntent(HomeChatIntent.ResolveApproval(ApprovalDecision.Allow)) },
                onDeny = { viewModel.sendIntent(HomeChatIntent.ResolveApproval(ApprovalDecision.Deny)) },
                titleRes = R.string.app_patch_consent_title,
                bodyRes = R.string.app_patch_consent_body,
                agreeRes = R.string.app_patch_consent_agree,
                denyRes = R.string.app_patch_consent_deny,
            )
        }

        null -> {}
    }
}

private data class ViewportAnchor(
    val index: Int,
    val offset: Int,
    val followOnGeneration: Boolean = false,
)
