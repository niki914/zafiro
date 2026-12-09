package com.niki914.uikit.infra.component.settings.item

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object SettingsTokens {
    val CardCornerRadius: Dp = 28.dp
    val CardPaddingHorizontal: Dp = 16.dp
    val CardPaddingVertical: Dp = 8.dp

    // WHY: 20.dp aligns text-only rows with the left edge of circular icon rows.
    val ContentPaddingStart: Dp = 20.dp
    val ContentPaddingEnd: Dp = 16.dp
    val ContentPaddingTop: Dp = 16.dp
    val ContentPaddingBottom: Dp = 16.dp

    val ContentPadding: PaddingValues = PaddingValues(
        start = ContentPaddingStart,
        top = ContentPaddingTop,
        end = ContentPaddingEnd,
        bottom = ContentPaddingBottom,
    )

    val ItemMinHeight: Dp = 0.dp
    val SlotGutter: Dp = 12.dp
    val TextSpacing: Dp = 2.dp
    val SummaryStartIndent: Dp = 2.dp

    const val MaxPreviewWidthRatio: Float = 0.20f
    const val MaxTitleLines: Int = 2
    const val MaxSummaryLines: Int = 2
    const val MaxTotalLines: Int = 4

    val ChevronSize: Dp = 24.dp
    val PlainIconSize: Dp = 24.dp
    val CircularIconContainerSize: Dp = 56.dp
    val CircularIconInnerSize: Dp = 24.dp
    val SelectorSize: Dp = 20.dp
    val ToggleWidth: Dp = 51.dp
    val ToggleHeight: Dp = 31.dp

    val TitleFontSize = 18.sp
    val SummaryFontSize = 13.sp
    val SummaryLineHeight = 18.sp
    val PreviewFontSize = 14.sp

    const val ArrowAnimationDurationMs: Int = 320
    const val ExpandAnimationDurationMs: Int = 320
    const val PressAnimationDurationMs: Int = 500
}
