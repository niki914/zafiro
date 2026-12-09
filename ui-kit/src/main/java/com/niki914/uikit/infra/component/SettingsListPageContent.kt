package com.niki914.uikit.infra.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niki914.uikit.infra.LocalLiquidScreenContentContext
import com.niki914.uikit.infra.ReportTitleBarCollapsed
import com.niki914.uikit.infra.TitleBarCollapseThreshold
import com.niki914.uikit.infra.liquidScreenBottomPadding
import com.niki914.uikit.infra.liquidScreenTopPadding
import com.niki914.uikit.infra.nav.LocalPageTitle

import com.niki914.uikit.scroll.ZafiroScrollableContainer
import com.niki914.uikit.infra.scrollbar.LiquidScrollbarDefaults
import com.niki914.uikit.infra.scrollbar.rememberLiquidOverscrollController
import com.niki914.uikit.infra.scrollbar.rememberScrollStateAdapter

@Composable
fun SettingsListPageContent(
    description: String? = null,
    modifier: Modifier = Modifier,
    contentBottomPadding: Dp? = null,
    onBackgroundTap: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState =
        rememberSaveable(saver = ScrollState.Saver, init = { ScrollState(initial = 0) })
    val collapseRangePx = with(LocalDensity.current) { TitleBarCollapseThreshold.toPx() }
    val isTitleCollapsible = LocalLiquidScreenContentContext.current.isTitleCollapsible

    val resolvedBottomPadding = contentBottomPadding ?: liquidScreenBottomPadding()
    val overscrollController = rememberLiquidOverscrollController()
    val scrollbarState = rememberScrollStateAdapter(scrollState, overscrollController)

    ReportTitleBarCollapsed {
        if (isTitleCollapsible) {
            val upwardOverscrollPx = (-overscrollController.overscrollOffset.value).coerceAtLeast(0f)
            val effectiveScrollPx = scrollState.value + upwardOverscrollPx / LiquidScrollbarDefaults.RubberBandDamping
            effectiveScrollPx > collapseRangePx
        } else {
            scrollState.value > 0 || overscrollController.overscrollOffset.value < 0f
        }
    }

    val contentModifier = if (onBackgroundTap != null) {
        Modifier.pointerInput(onBackgroundTap) {
            detectTapGestures(onTap = { onBackgroundTap() })
        }
    } else {
        Modifier
    }

    ZafiroScrollableContainer(
        state = scrollbarState,
        overscrollController = overscrollController,
        topClearance = liquidScreenTopPadding(24.dp),
        bottomClearance = resolvedBottomPadding,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(contentModifier)
                .verticalScroll(scrollState)
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = liquidScreenTopPadding(24.dp),
                    bottom = resolvedBottomPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
        val pageTitle = LocalPageTitle.current
        if (isTitleCollapsible && pageTitle.isNotBlank()) {
            Text(
                text = pageTitle,
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val upwardOverscrollPx = (-overscrollController.overscrollOffset.value).coerceAtLeast(0f)
                        val effectiveScrollPx = scrollState.value + upwardOverscrollPx / LiquidScrollbarDefaults.RubberBandDamping
                        alpha = 1f - (effectiveScrollPx / collapseRangePx).coerceIn(0f, 1f)
                    },
            )
        }
        if (!description.isNullOrBlank()) {
            PageDescriptionText(text = description)
        }
        content()
    }
}
}
