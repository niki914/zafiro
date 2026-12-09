package com.niki914.uikit.infra.component.settings.item

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector

sealed interface SettingLeadingSlot {
    data object None : SettingLeadingSlot

    data class PlainIcon(
        val imageVector: ImageVector,
        val contentDescription: String? = null,
        val tint: Color? = null,
    ) : SettingLeadingSlot

    data class PlainPainter(
        val painter: Painter,
        val contentDescription: String? = null,
        val tint: Color? = null,
    ) : SettingLeadingSlot

    data class CircularIcon(
        val painter: Painter? = null,
        val imageVector: ImageVector? = null,
        val contentDescription: String? = null,
        val containerColor: Color? = null,
        val tint: Color? = null,
    ) : SettingLeadingSlot

    data class Selector(
        val selected: Boolean,
        val onSelect: (() -> Unit)? = null,
    ) : SettingLeadingSlot

    data class Custom(val content: @Composable () -> Unit) : SettingLeadingSlot
}

sealed interface SettingTrailingSlot {
    data object None : SettingTrailingSlot

    data class Chevron(
        val rotationZ: Float = 0f,
        val tint: Color? = null,
    ) : SettingTrailingSlot

    data class Preview(
        val text: String,
        val showChevron: Boolean = true,
        val chevronRotationZ: Float = 0f,
        val textColor: Color? = null,
        val lockWidth: Boolean? = null,
    ) : SettingTrailingSlot

    data class Toggle(
        val checked: Boolean,
        val enabled: Boolean = true,
        val onCheckedChange: ((Boolean) -> Unit)? = null,
    ) : SettingTrailingSlot

    data class ActionText(
        val text: String,
        val showChevron: Boolean = false,
        val onClick: (() -> Unit)? = null,
    ) : SettingTrailingSlot

    data class Custom(val content: @Composable RowScope.() -> Unit) : SettingTrailingSlot
}

sealed interface SettingExpandableSlot {
    data object None : SettingExpandableSlot

    data class Slider(
        val value: Float,
        val valueRange: ClosedFloatingPointRange<Float>,
        val steps: Int = 0,
        val startLabel: String? = null,
        val endLabel: String? = null,
        val enabled: Boolean = true,
        val onValueChange: (Float) -> Unit,
        val onValueCommit: ((Float) -> Unit)? = null,
        val onValueChangeFinished: (() -> Unit)? = null,
    ) : SettingExpandableSlot

    data class Custom(val content: @Composable ColumnScope.() -> Unit) : SettingExpandableSlot
}
