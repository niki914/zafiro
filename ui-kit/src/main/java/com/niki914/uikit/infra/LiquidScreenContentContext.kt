package com.niki914.uikit.infra

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.niki914.uikit.infra.nav.LocalNavigationEntry
import com.niki914.uikit.infra.nav.NavigationEntry
import com.niki914.uikit.infra.nav.Page

@Stable
class LiquidScreenContentContext internal constructor(
    val topPadding: Dp,
    val bottomPadding: Dp,
    val actionButtonBottomPadding: Dp,
    val isTitleCollapsible: Boolean = true,
)

val TitleBarCollapseThreshold = 55.dp

// WHY: nestedScroll misses programmatic jumps, nested scrollable subtrees, and subpixel residuals on pinned pages; call this only when those apply.
@Composable
fun ReportTitleBarCollapsed(isCollapsed: () -> Boolean) {
    val titleBarScroll = LocalNavigationEntry.current.titleBarScroll
    LaunchedEffect(titleBarScroll) {
        snapshotFlow(isCollapsed).collect { titleBarScroll.setFromPage(it) }
    }
}

val LocalLiquidScreenContentContext: ProvidableCompositionLocal<LiquidScreenContentContext> =
    compositionLocalOf {
        error(
            "LocalLiquidScreenContentContext is not provided. " +
                    "Wrap content in LiquidScreen, or use ProvideLiquidScreenContentForPreview for previews."
        )
    }

@Composable
fun liquidScreenTopPadding(extra: Dp = 0.dp): Dp {
    return LocalLiquidScreenContentContext.current.topPadding + extra
}

@Composable
fun liquidScreenBottomPadding(extra: Dp = 0.dp): Dp {
    return LocalLiquidScreenContentContext.current.bottomPadding + extra
}

@Composable
fun liquidScreenActionButtonBottomPadding(extra: Dp = 0.dp): Dp {
    return LocalLiquidScreenContentContext.current.actionButtonBottomPadding + extra
}

private object PreviewPage : Page {
    override val routeKey: String = "preview"
}

@Composable
fun ProvideLiquidScreenContentForPreview(
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    actionButtonBottomPadding: Dp = 24.dp,
    isTitleCollapsible: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalLiquidScreenContentContext provides LiquidScreenContentContext(
            topPadding = topPadding,
            bottomPadding = bottomPadding,
            actionButtonBottomPadding = actionButtonBottomPadding,
            isTitleCollapsible = isTitleCollapsible,
        ),
        LocalNavigationEntry provides NavigationEntry(id = "preview", page = PreviewPage),
        content = content,
    )
}
