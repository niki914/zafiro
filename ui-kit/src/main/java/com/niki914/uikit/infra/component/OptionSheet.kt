package com.niki914.uikit.infra.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niki914.uikit.infra.LocalSheetProgress
import com.niki914.uikit.infra.shape.G2FieldShape
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    dismissible: Boolean = true,
    bodyModifier: Modifier = Modifier,
    header: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.(dismissThen: (() -> Unit) -> Unit) -> Unit,
) {
    if (!visible) return
    // WHY: SheetState captures confirmValueChange on creation, so keep the lambda stable and read rememberUpdatedState.
    val dismissibleState = rememberUpdatedState(dismissible)
    val confirmValueChange = remember<(SheetValue) -> Boolean> {
        { target -> target != SheetValue.Hidden || dismissibleState.value }
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = confirmValueChange,
    )
    val scope = rememberCoroutineScope()

    val sheetProgressState = LocalSheetProgress.current
    val windowHeightPx = LocalWindowInfo.current.containerSize.height.toFloat()
    DisposableEffect(sheetProgressState) {
        onDispose { sheetProgressState?.update(0f) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetGesturesEnabled = dismissible,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = dismissible,
            shouldDismissOnClickOutside = dismissible,
        ),
        // WHY: pass Color.Transparent when LiquidScreen draws the scrim so M3 keeps click-to-dismiss and semantics without drawing its own anchor-snapping scrim.
        scrimColor = if (sheetProgressState != null) Color.Transparent else BottomSheetDefaults.ScrimColor,
        shape = G2FieldShape(
            topStart = 32.dp,
            topEnd = 32.dp,
            bottomEnd = 0.dp,
            bottomStart = 0.dp
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates ->
                if (sheetProgressState == null) return@onGloballyPositioned
                val sheetHeightPx = coordinates.size.height.toFloat()
                if (windowHeightPx > 0f && sheetHeightPx > 0f) {
                    sheetProgressState.update(
                        (windowHeightPx - coordinates.positionInRoot().y) / sheetHeightPx
                    )
                }
            }
            .padding(bottom = 24.dp)) {
            Column(modifier = bodyModifier.fillMaxWidth()) {
                if (title != null) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                header()
                content { action ->
                    scope.launch {
                        if (!dismissibleState.value) return@launch
                        sheetState.hide()
                        if (sheetState.isVisible) return@launch
                        onDismissRequest()
                        action()
                    }
                }
            }
        }
    }
}

@Composable
fun OptionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    checked: Boolean = false,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    // WHY: clip with highlightShape so press ripple matches the checked container shape (SettingsItemSurface has no shape param).
    val highlightShape = G2FieldShape(20.dp)
    SettingsItemSurface(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        minHeight = 64.dp,
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(highlightShape)
            .then(
                if (checked) {
                    Modifier.background(MaterialTheme.colorScheme.primaryContainer)
                } else {
                    Modifier
                },
            ),
    ) {
        if (leadingContent != null) {
            Box(Modifier.padding(end = 16.dp)) { leadingContent() }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (checked) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
        if (checked) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
    }
}
