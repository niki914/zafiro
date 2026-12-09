package com.niki914.uikit.infra.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import com.niki914.uikit.infra.component.settings.item.SettingCardItem
import com.niki914.uikit.infra.component.settings.item.SettingsTokens
import com.niki914.uikit.infra.component.settings.item.SettingTrailingSlot
import com.niki914.uikit.infra.shape.G2CardShape

@Composable
fun SettingToggleItem(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    shape: Shape = G2CardShape(SettingsTokens.CardCornerRadius),
    isStandaloneCard: Boolean = false,
) {
    SettingCardItem(
        title = title,
        summary = description,
        trailingSlot = SettingTrailingSlot.Toggle(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        ),
        enabled = enabled,
        shape = shape,
        isStandaloneCard = isStandaloneCard,
        modifier = modifier,
    )
}
