package com.niki914.uikit.infra.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import com.niki914.uikit.infra.component.settings.item.SettingCardItem
import com.niki914.uikit.infra.component.settings.item.SettingExpandableSlot
import com.niki914.uikit.infra.component.settings.item.SettingTrailingSlot
import com.niki914.uikit.infra.component.settings.item.SettingsTokens
import com.niki914.uikit.infra.shape.G2CardShape

@Composable
fun SettingExpandableSliderItem(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    summary: String? = null,
    valueLabel: String? = null,
    startLabel: String? = null,
    endLabel: String? = null,
    steps: Int = 0,
    enabled: Boolean = true,
    shape: Shape = G2CardShape(SettingsTokens.CardCornerRadius),
    isStandaloneCard: Boolean = false,
    initiallyExpanded: Boolean = false,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    onValueCommit: ((Float) -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    var internalExpanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val isExpanded = expanded ?: internalExpanded

    fun updateExpanded(newVal: Boolean) {
        if (newVal) {
            focusManager.clearFocus()
        }
        if (expanded == null) {
            internalExpanded = newVal
        }
        onExpandedChange?.invoke(newVal)
    }

    SettingCardItem(
        title = title,
        summary = summary,
        modifier = modifier,
        trailingSlot = SettingTrailingSlot.Preview(
            text = valueLabel ?: "${(value * 100).toInt()}%",
            showChevron = true,
            lockWidth = true,
        ),
        expandableSlot = SettingExpandableSlot.Slider(
            value = value,
            valueRange = valueRange,
            steps = steps,
            startLabel = startLabel,
            endLabel = endLabel,
            enabled = enabled,
            onValueChange = onValueChange,
            onValueCommit = onValueCommit,
            onValueChangeFinished = onValueChangeFinished,
        ),
        isExpanded = isExpanded,
        onExpandedChange = ::updateExpanded,
        enabled = enabled,
        shape = shape,
        isStandaloneCard = isStandaloneCard,
    )
}
