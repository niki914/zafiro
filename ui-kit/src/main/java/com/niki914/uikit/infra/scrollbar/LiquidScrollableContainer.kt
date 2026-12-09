package com.niki914.uikit.infra.scrollbar

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun LiquidOverscrollContainer(
    overscrollController: LiquidOverscrollController,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged {
                overscrollController.viewportHeightPx = it.height.toFloat()
            },
    ) {
        CompositionLocalProvider(
            LocalOverscrollFactory provides null,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(overscrollController.nestedScrollConnection)
                    .graphicsLayer {
                        translationY = overscrollController.overscrollOffset.value
                    },
                content = content,
            )
        }
    }
}

@Composable
fun LiquidScrollableContainer(
    state: LiquidScrollbarState,
    overscrollController: LiquidOverscrollController,
    modifier: Modifier = Modifier,
    topClearance: Dp = 0.dp,
    bottomClearance: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        LiquidOverscrollContainer(
            overscrollController = overscrollController,
            modifier = Modifier.fillMaxSize(),
            content = content,
        )

        LiquidAdaptiveScrollbar(
            state = state,
            topClearance = topClearance,
            bottomClearance = bottomClearance,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}
