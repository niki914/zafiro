// githooks:ignore-file file-token-limit
package com.niki914.zafiro.app.ui.content

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.rounded.Notifications
import com.niki914.uikit.control.ZafiroLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niki914.uikit.dialog.ZafiroConfirmationDialog
import com.niki914.uikit.dialog.ZafiroDialog
import com.niki914.uikit.dialog.ZafiroDialogButton
import com.niki914.uikit.infra.component.OptionRow
import com.niki914.uikit.infra.component.OptionSheet
import com.niki914.uikit.infra.component.SettingsGroupCard
import com.niki914.uikit.infra.component.SettingsItemSurface
import com.niki914.uikit.infra.shape.G2CardShape
import com.niki914.uikit.screen.ReportTitleBarCollapsed
import com.niki914.uikit.screen.zafiroScreenBottomPadding
import com.niki914.uikit.screen.zafiroScreenTopPadding
import com.niki914.uikit.scroll.ZafiroOverscrollContainer
import com.niki914.uikit.scroll.rememberZafiroOverscrollController
import com.niki914.uikit.textfield.ZafiroTextField
import com.niki914.zafiro.api.text.PreviewMarkers
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.conversation.ConversationFormatter
import com.niki914.zafiro.app.conversation.ConversationOriginKind
import com.niki914.zafiro.app.conversation.ConversationSearchResult
import com.niki914.zafiro.app.conversation.ConversationSummary
import com.niki914.zafiro.app.ui.model.conversation.ConversationHistoryUiState
import com.niki914.zafiro.app.ui.model.conversation.ConversationRunState
import com.niki914.zafiro.app.ui.util.SearchHighlightHelper
import com.niki914.zafiro.repo.PinnedConversation
import kotlinx.coroutines.delay
import java.util.Calendar

@Composable
internal fun ConversationHistoryPageContent(
    uiState: ConversationHistoryUiState,
    onConversationClick: (String) -> Unit,
    onConversationDelete: (String) -> Unit,
    onConversationToggleSelection: (String) -> Unit,
    onConversationRename: ((String, String) -> Unit)? = null,
    onConversationFork: ((String) -> Unit)? = null,
    onConversationPin: ((String, Boolean) -> Unit)? = null,
    onConfirmBatchDelete: (() -> Unit)? = null,
    onDismissBatchDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var sheetConversation by remember { mutableStateOf<ConversationSummary?>(null) }
    var renamingConversation by remember { mutableStateOf<ConversationSummary?>(null) }
    var deleteConfirmation by remember { mutableStateOf<ConversationSummary?>(null) }
    val pinnedIdSet = remember(uiState.pinnedConversations) {
        uiState.pinnedConversations.map { it.id }.toSet()
    }

    when {
        uiState.isLoading -> ConversationHistoryMessageContent(
            title = stringResource(R.string.ui_conversation_history_loading),
            modifier = modifier,
        )

        uiState.errorMessage != null -> ConversationHistoryMessageContent(
            title = stringResource(R.string.ui_conversation_history_error_title),
            body = uiState.errorMessage,
            modifier = modifier,
        )

        uiState.conversations.isEmpty() -> ConversationHistoryMessageContent(
            title = stringResource(R.string.ui_conversation_history_empty_title),
            body = stringResource(R.string.ui_conversation_history_empty_body),
            modifier = modifier,
        )

        else -> ConversationHistoryListContent(
            conversations = uiState.conversations,
            pinnedConversations = uiState.pinnedConversations,
            runStates = uiState.runStates,
            activeConversationId = uiState.activeConversationId,
            deleteErrorMessage = uiState.deleteErrorMessage,
            selecting = uiState.selecting,
            selectedIds = uiState.selectedIds,
            searchQuery = uiState.searchQuery,
            isSearching = uiState.isSearching,
            searchResults = uiState.searchResults,
            onConversationClick = onConversationClick,
            onConversationToggleSelection = onConversationToggleSelection,
            onConversationLongClick = { conversation ->
                sheetConversation = conversation
            },
            modifier = modifier,
        )
    }

    OptionSheet(
        visible = sheetConversation != null && renamingConversation == null && deleteConfirmation == null,
        onDismissRequest = { sheetConversation = null },
        title = sheetConversation?.let {
            ConversationFormatter.sanitizeDisplayTitle(it.title).ifBlank {
                stringResource(R.string.ui_conversation_history_untitled)
            }
        },
    ) { dismissThen ->
        OptionRow(
            title = stringResource(R.string.ui_conversation_action_load),
            leadingContent = {
                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null)
            },
            onClick = {
                val target = sheetConversation
                dismissThen {
                    sheetConversation = null
                    target?.let { onConversationClick(it.id) }
                }
            },
        )
        if (onConversationFork != null) {
            OptionRow(
                title = stringResource(R.string.ui_conversation_action_fork),
                leadingContent = {
                    Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = null)
                },
                onClick = {
                    val target = sheetConversation
                    dismissThen {
                        sheetConversation = null
                        target?.let { onConversationFork(it.id) }
                    }
                },
            )
        }
        if (onConversationPin != null) {
            val target = sheetConversation
            val isPinned = target?.let { it.rootId in pinnedIdSet || it.id in pinnedIdSet } == true
            OptionRow(
                title = stringResource(
                    if (isPinned) {
                        R.string.ui_conversation_action_unpin
                    } else {
                        R.string.ui_conversation_action_pin
                    },
                ),
                leadingContent = {
                    Icon(Icons.Default.PushPin, contentDescription = null)
                },
                onClick = {
                    dismissThen {
                        sheetConversation = null
                        target?.let { onConversationPin(it.rootId, !isPinned) }
                    }
                },
            )
        }
        OptionRow(
            title = stringResource(R.string.ui_conversation_action_rename),
            leadingContent = {
                Icon(Icons.Default.Edit, contentDescription = null)
            },
            onClick = {
                val target = sheetConversation
                dismissThen {
                    sheetConversation = target
                    renamingConversation = target
                }
            },
        )
        OptionRow(
            title = stringResource(R.string.ui_conversation_action_delete),
            leadingContent = {
                Icon(Icons.Default.Delete, contentDescription = null)
            },
            onClick = {
                val target = sheetConversation
                dismissThen {
                    sheetConversation = target
                    deleteConfirmation = target
                }
            },
        )
    }

    ConversationRenameDialog(
        conversation = renamingConversation,
        onDismissRequest = {
            renamingConversation = null
        },
        onConfirmClick = { conversation, newTitle ->
            renamingConversation = null
            sheetConversation = null
            onConversationRename?.invoke(conversation.id, newTitle)
        },
    )

    ConversationDeleteConfirmationDialog(
        conversation = deleteConfirmation,
        onDismissRequest = {
            deleteConfirmation = null
        },
        onConfirmClick = { conversation ->
            deleteConfirmation = null
            sheetConversation = null
            onConversationDelete(conversation.id)
        },
    )

    ConversationBatchDeleteConfirmationDialog(
        visible = uiState.showBatchDeleteConfirmation,
        count = uiState.selectedIds.size,
        onDismissRequest = { onDismissBatchDelete?.invoke() },
        onConfirmClick = { onConfirmBatchDelete?.invoke() },
    )
}

@Composable
private fun ConversationHistoryListContent(
    conversations: List<ConversationSummary>,
    pinnedConversations: List<PinnedConversation>,
    runStates: Map<String, ConversationRunState>,
    activeConversationId: String?,
    deleteErrorMessage: String?,
    selecting: Boolean,
    selectedIds: Set<String>,
    searchQuery: String = "",
    isSearching: Boolean = false,
    searchResults: List<ConversationSearchResult> = emptyList(),
    onConversationClick: (String) -> Unit,
    onConversationToggleSelection: (String) -> Unit,
    onConversationLongClick: (ConversationSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    val deleteErrorPrefix = deleteErrorMessage?.let {
        stringResource(R.string.ui_conversation_history_delete_error, it)
    }
    val isSearchingActive = searchQuery.isNotBlank()
    val searchResultSummaries = remember(searchResults) { searchResults.map { it.summary } }
    val effectiveConversations = if (isSearchingActive) searchResultSummaries else conversations
    val searchResultById = remember(searchResults) {
        searchResults.associateBy { it.summary.id }
    }
    val sections = remember(effectiveConversations, pinnedConversations) {
        groupByTimeline(effectiveConversations, pinnedConversations)
    }
    val pinnedIds = remember(pinnedConversations) {
        pinnedConversations.map { it.id }.toSet()
    }
    var collapsedBuckets by rememberSaveable { mutableStateOf(emptySet<TimelineBucket>()) }
    var initialPulsedId by rememberSaveable { mutableStateOf(activeConversationId) }
    LaunchedEffect(Unit) {
        delay(600L)
        initialPulsedId = null
    }

    val listState = rememberLazyListState()
    val overscrollController = rememberZafiroOverscrollController()

    // WHY: read exact LazyListState and negative overscroll offset because shell gesture deltas have subpixel drift at a 0.dp threshold and upward overscroll on short lists still enters the top bar.
    ReportTitleBarCollapsed {
        listState.firstVisibleItemIndex > 0 ||
            listState.firstVisibleItemScrollOffset > 0 ||
            overscrollController.overscrollOffset.value < 0f
    }

    var currentTimeMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            currentTimeMillis = System.currentTimeMillis()
        }
    }

    ZafiroOverscrollContainer(
        overscrollController = overscrollController,
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = zafiroScreenTopPadding(24.dp),
                end = 16.dp,
                bottom = zafiroScreenBottomPadding(),
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isSearchingActive && sections.isEmpty() && !isSearching) {
                item(key = "search_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.ui_conversation_search_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                sections.forEach { section ->
                    val expanded = section.bucket !in collapsedBuckets
                    // WHY: keep each section header and its rows in a single LazyColumn item so collapse animates container height without sibling items overlapping.
                    item(key = "section_${section.bucket}", contentType = "timeline_section") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TimelineSectionHeader(
                                title = stringResource(section.bucket.labelRes()),
                                leadingIcon = if (section.bucket == TimelineBucket.Pinned) {
                                    Icons.Default.PushPin
                                } else {
                                    null
                                },
                                isExpanded = expanded,
                                onToggle = {
                                    collapsedBuckets = if (section.bucket in collapsedBuckets) {
                                        collapsedBuckets - section.bucket
                                    } else {
                                        collapsedBuckets + section.bucket
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            AnimatedVisibility(
                                visible = expanded,
                                enter = expandVertically(),
                                exit = shrinkVertically(),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    section.conversations.forEach { conversation ->
                                        key(conversation.id) {
                                            val matchedSnippet = searchResultById[conversation.id]?.matchedSnippet
                                            ConversationHistoryItem(
                                                conversation = conversation,
                                                isPinned = conversation.rootId in pinnedIds || conversation.id in pinnedIds,
                                                inPinnedSection = section.bucket == TimelineBucket.Pinned,
                                                initialPulsed = !isSearchingActive && conversation.id == initialPulsedId,
                                                currentTimeMillis = currentTimeMillis,
                                                selected = conversation.id in selectedIds,
                                                runState = runStates[conversation.id]
                                                    ?: ConversationRunState.Idle,
                                                searchQuery = searchQuery,
                                                matchedSnippet = matchedSnippet,
                                                onClick = {
                                                    if (selecting) {
                                                        onConversationToggleSelection(conversation.id)
                                                    } else {
                                                        onConversationClick(conversation.id)
                                                    }
                                                },
                                                onLongClick = {
                                                    if (selecting) {
                                                        onConversationToggleSelection(conversation.id)
                                                    } else {
                                                        onConversationLongClick(conversation)
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (deleteErrorPrefix != null) {
            item {
                ConversationHistoryInlineErrorText(error = deleteErrorPrefix)
            }
        }
    }
}
}

@Composable
private fun ConversationHistoryItem(
    conversation: ConversationSummary,
    isPinned: Boolean,
    inPinnedSection: Boolean,
    initialPulsed: Boolean,
    currentTimeMillis: Long,
    selected: Boolean,
    runState: ConversationRunState,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    searchQuery: String = "",
    matchedSnippet: String? = null,
    modifier: Modifier = Modifier,
) {
    val untitledConversation = stringResource(R.string.ui_conversation_history_untitled)
    val parsedTitle = remember(conversation.title) {
        ConversationFormatter.parseDisplayTitle(conversation.title)
    }
    val displayTitle = parsedTitle.cleanTitle.ifBlank { untitledConversation }
    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val titleHighlightStyle = remember(primaryColor) {
        SpanStyle(
            fontWeight = FontWeight.Bold,
            color = primaryColor,
        )
    }
    val bodyHighlightStyle = remember(primaryColor, primaryContainer) {
        SpanStyle(
            fontWeight = FontWeight.Bold,
            color = primaryColor,
            background = primaryContainer.copy(alpha = 0.5f),
        )
    }

    val displayTitleAnnotated = remember(displayTitle, searchQuery, titleHighlightStyle) {
        if (searchQuery.isNotBlank()) {
            SearchHighlightHelper.highlight(displayTitle, searchQuery, titleHighlightStyle)
        } else {
            AnnotatedString(displayTitle)
        }
    }

    val rawPreview = matchedSnippet ?: conversation.lastMessagePreview
    val previewText = if (searchQuery.isBlank()) {
        PreviewMarkers.strip(rawPreview)
    } else {
        rawPreview
    }
    val displayPreviewAnnotated = remember(previewText, searchQuery, bodyHighlightStyle) {
        if (searchQuery.isNotBlank() && previewText.isNotBlank()) {
            SearchHighlightHelper.highlight(previewText, searchQuery, bodyHighlightStyle)
        } else {
            AnnotatedString(previewText)
        }
    }
    // WHY: Regenerate is shown by branch pagination rather than a row icon, and pinned-section rows omit origin icons.
    val originKind = parsedTitle.originKind
        ?.takeIf { it != ConversationOriginKind.Regenerate }
    val originIcon =
        if (inPinnedSection) null else originKind?.let { originKindToIcon(it) }
    val showPinBadge = isPinned && !inPinnedSection
    val relativeTime = formatRelativeTime(conversation.updatedAt, currentTimeMillis)

    var previousRunState by remember { mutableStateOf(runState) }
    var transitionPulseKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(runState) {
        val justTransitioned = previousRunState != runState &&
                (runState == ConversationRunState.UnreadCompleted || runState == ConversationRunState.WaitingApproval)
        if (justTransitioned) {
            transitionPulseKey = "transition_${conversation.id}_${System.currentTimeMillis()}"
        }
        previousRunState = runState
    }

    val pulseKey = remember(initialPulsed, transitionPulseKey, searchQuery) {
        if (searchQuery.isNotBlank()) null
        else transitionPulseKey ?: if (initialPulsed) "initial_${conversation.id}" else null
    }

    val cardShape = remember { G2CardShape(20.dp) }
    val selectionProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 250),
        label = "conversationItemSelection",
    )
    val selectionScale by animateFloatAsState(
        targetValue = if (selected) 0.98f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "conversationItemSelectionScale",
        visibilityThreshold = 0.0001f,
    )
    val pinnedBackground = if (inPinnedSection) {
        Modifier.background(MaterialTheme.colorScheme.secondaryContainer, cardShape)
    } else {
        Modifier
    }
    val selectionBorder = if (selectionProgress > 0f) {
        Modifier.border(
            width = 2.dp * selectionProgress,
            color = MaterialTheme.colorScheme.primary,
            shape = cardShape,
        )
    } else {
        Modifier
    }

    // WHY: draw pinned background and selection border on the outer Box so SettingsItemSurface press ripple/fill does not cover the border.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = selectionScale
                scaleY = selectionScale
            }
            .clip(cardShape)
            .then(pinnedBackground)
            .then(selectionBorder),
    ) {
        SettingsItemSurface(
            onClick = onClick,
            onLongClick = onLongClick,
            shape = cardShape,
            highlightPulseKey = pulseKey,
            highlightPulseDurationMillis = 500,
            minHeight = 0.dp,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = displayTitleAnnotated,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    val timeColor = MaterialTheme.colorScheme.tertiary
                    val showRunIndicator = runState != ConversationRunState.Idle
                    if (showRunIndicator || originIcon != null || showPinBadge || relativeTime.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 8.dp),
                        ) {
                            if (runState == ConversationRunState.Running) {
                                ZafiroLoadingIndicator(
                                    modifier = Modifier.padding(end = 4.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    size = 11.dp,
                                    petalSize = 11.dp,
                                    strokeWidth = 1.2.dp,
                                )
                            } else if (runState == ConversationRunState.WaitingApproval || runState == ConversationRunState.UnreadCompleted) {
                                Icon(
                                    imageVector = Icons.Rounded.Notifications,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .size(13.dp),
                                )
                            }
                            if (originIcon != null) {
                                Icon(
                                    imageVector = originIcon,
                                    contentDescription = null,
                                    tint = timeColor,
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .size(13.dp),
                                )
                            }
                            if (showPinBadge) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = null,
                                    tint = timeColor,
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .size(13.dp),
                                )
                            }
                            if (relativeTime.isNotBlank()) {
                                Text(
                                    text = relativeTime,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = timeColor,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (previewText.isNotBlank()) {
                    Text(
                        text = displayPreviewAnnotated,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private fun originKindToIcon(kind: ConversationOriginKind): ImageVector = when (kind) {
    ConversationOriginKind.Regenerate,
    ConversationOriginKind.Fork,
    -> Icons.AutoMirrored.Filled.CallSplit

    ConversationOriginKind.Rewind -> Icons.AutoMirrored.Filled.Undo
}

@Composable
private fun formatRelativeTime(
    updatedAt: Long,
    nowMillis: Long,
): String {
    if (updatedAt <= 0L) return ""
    val diff = (nowMillis - updatedAt).coerceAtLeast(0L)
    val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val time = Calendar.getInstance().apply { timeInMillis = updatedAt }

    return when {
        diff < 60_000L -> stringResource(R.string.ui_time_just_now)
        diff < 3_600_000L -> stringResource(
            R.string.ui_time_minutes_ago,
            (diff / 60_000L).coerceAtLeast(1)
        )

        sameDay(time, now) -> stringResource(
            R.string.ui_time_hours_ago,
            (diff / 3_600_000L).coerceAtLeast(1)
        )

        isYesterday(time, now) -> stringResource(R.string.ui_time_yesterday)
        time.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> {
            DateUtils.formatDateTime(
                LocalContext.current,
                updatedAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR,
            )
        }

        else -> {
            DateUtils.formatDateTime(
                LocalContext.current,
                updatedAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR,
            )
        }
    }
}

private fun isYesterday(time: Calendar, now: Calendar): Boolean {
    val yesterday = (now.clone() as Calendar).apply {
        add(Calendar.DAY_OF_YEAR, -1)
    }
    return sameDay(time, yesterday)
}

@Composable
private fun TimelineSectionHeader(
    title: String,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 90f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "timelineChevron",
    )
    val titleColor = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .clip(G2CardShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle,
            )
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = titleColor,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(16.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = titleColor,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = titleColor.copy(alpha = 0.6f),
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer { rotationZ = chevronRotation },
        )
    }
}

enum class TimelineBucket { Pinned, Today, ThisWeek, ThisMonth, Older }

private fun TimelineBucket.labelRes(): Int = when (this) {
    TimelineBucket.Pinned -> R.string.ui_conversation_history_pinned_section
    TimelineBucket.Today -> R.string.ui_conversation_history_today
    TimelineBucket.ThisWeek -> R.string.ui_conversation_history_this_week
    TimelineBucket.ThisMonth -> R.string.ui_conversation_history_this_month
    TimelineBucket.Older -> R.string.ui_conversation_history_older
}

private data class TimelineSection(
    val bucket: TimelineBucket,
    val conversations: List<ConversationSummary>,
)

private fun groupByTimeline(
    conversations: List<ConversationSummary>,
    pinnedConversations: List<PinnedConversation>,
): List<TimelineSection> {
    if (conversations.isEmpty()) return emptyList()
    val now = Calendar.getInstance()
    val pinnedAtById = pinnedConversations.associate { it.id to it.pinnedAt }
    val pinned = conversations
        .mapNotNull { conversation ->
            val pinnedAt = pinnedAtById[conversation.rootId] ?: pinnedAtById[conversation.id]
            pinnedAt?.let {
                conversation to maxOf(it, conversation.updatedAt)
            }
        }
        .sortedByDescending { it.second }
        .map { it.first }
    val timeSections = conversations
        .groupBy { bucketOf(it.updatedAt, now) }
        .let { byBucket ->
            TimelineBucket.entries.mapNotNull { bucket ->
                byBucket[bucket]?.let { TimelineSection(bucket, it) }
            }
        }
    return buildList {
        if (pinned.isNotEmpty()) {
            add(TimelineSection(TimelineBucket.Pinned, pinned))
        }
        addAll(timeSections)
    }
}

private fun bucketOf(updatedAt: Long, now: Calendar): TimelineBucket {
    if (updatedAt <= 0L) return TimelineBucket.Older
    val time = Calendar.getInstance().apply { timeInMillis = updatedAt }
    return when {
        sameDay(time, now) -> TimelineBucket.Today
        withinThisWeek(time, now) -> TimelineBucket.ThisWeek
        sameMonth(time, now) -> TimelineBucket.ThisMonth
        else -> TimelineBucket.Older
    }
}

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

private fun sameMonth(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.MONTH) == b.get(Calendar.MONTH)

private fun withinThisWeek(time: Calendar, now: Calendar): Boolean {
    val weekStart = (now.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7))
    }
    return time.timeInMillis >= weekStart.timeInMillis
}

@Composable
private fun ConversationHistoryMessageContent(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = zafiroScreenTopPadding(24.dp), bottom = zafiroScreenBottomPadding()),
        contentAlignment = Alignment.TopCenter,
    ) {
        SettingsGroupCard {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                if (!body.isNullOrBlank()) {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConversationRenameDialog(
    conversation: ConversationSummary?,
    onDismissRequest: () -> Unit,
    onConfirmClick: (ConversationSummary, String) -> Unit,
) {
    var retainedConversation by remember { mutableStateOf<ConversationSummary?>(null) }
    var titleInput by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(conversation) {
        if (conversation != null) {
            retainedConversation = conversation
            titleInput = ConversationFormatter.sanitizeDisplayTitle(conversation.title)
            delay(100)
            focusRequester.requestFocus()
        }
    }

    val activeConversation = conversation ?: retainedConversation

    ZafiroDialog(
        visible = conversation != null,
        onDismissRequest = onDismissRequest,
        title = {
            Text(
                text = stringResource(R.string.ui_conversation_rename_dialog_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        content = {
            Box(modifier = Modifier.padding(horizontal = 2.dp)) {
                Text(
                    text = stringResource(R.string.ui_conversation_rename_dialog_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ZafiroTextField(
                value = titleInput,
                onValueChange = { titleInput = it },
                placeholder = stringResource(R.string.ui_conversation_rename_dialog_hint),
                singleLine = true,
                maxLines = 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        },
        actions = {
            ZafiroDialogButton(
                text = stringResource(R.string.ui_conversation_rename_dialog_cancel),
                onClick = onDismissRequest,
                isPrimary = false,
            )
            ZafiroDialogButton(
                text = stringResource(R.string.ui_conversation_rename_dialog_confirm),
                enabled = titleInput.isNotBlank(),
                onClick = {
                    activeConversation?.let { onConfirmClick(it, titleInput.trim()) }
                },
                isPrimary = true,
            )
        },
    )
}

@Composable
private fun ConversationDeleteConfirmationDialog(
    conversation: ConversationSummary?,
    onDismissRequest: () -> Unit,
    onConfirmClick: (ConversationSummary) -> Unit,
) {
    var retainedConversation by remember { mutableStateOf<ConversationSummary?>(null) }
    LaunchedEffect(conversation) {
        if (conversation != null) {
            retainedConversation = conversation
        }
    }
    val activeConversation = conversation ?: retainedConversation
    val untitledConversation = stringResource(R.string.ui_conversation_history_untitled)
    val title = activeConversation?.title?.let { ConversationFormatter.sanitizeDisplayTitle(it) }
        ?.ifBlank { untitledConversation }
        .orEmpty()
    ZafiroConfirmationDialog(
        visible = conversation != null,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.ui_conversation_history_delete_dialog_title),
        text = stringResource(R.string.ui_conversation_history_delete_dialog_text, title),
        negativeButtonText = stringResource(R.string.ui_conversation_history_delete_dialog_cancel),
        positiveButtonText = stringResource(R.string.ui_conversation_history_delete_dialog_confirm),
        onNegativeClick = onDismissRequest,
        onPositiveClick = {
            activeConversation?.let(onConfirmClick)
        },
    )
}

@Composable
private fun ConversationBatchDeleteConfirmationDialog(
    visible: Boolean,
    count: Int,
    onDismissRequest: () -> Unit,
    onConfirmClick: () -> Unit,
) {
    var retainedCount by remember { mutableStateOf(count) }
    LaunchedEffect(count) {
        if (count > 0) {
            retainedCount = count
        }
    }
    ZafiroConfirmationDialog(
        visible = visible,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.ui_conversation_history_delete_dialog_title),
        text = stringResource(
            R.string.ui_conversation_history_batch_delete_dialog_text,
            retainedCount,
        ),
        negativeButtonText = stringResource(R.string.ui_conversation_history_delete_dialog_cancel),
        positiveButtonText = stringResource(R.string.ui_conversation_history_delete_dialog_confirm),
        onNegativeClick = onDismissRequest,
        onPositiveClick = onConfirmClick,
    )
}

@Composable
private fun ConversationHistoryInlineErrorText(
    error: String,
) {
    Text(
        text = error,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Start,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    )
}
