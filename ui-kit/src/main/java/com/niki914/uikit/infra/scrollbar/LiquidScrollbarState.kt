package com.niki914.uikit.infra.scrollbar

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember

@Stable
interface LiquidScrollbarState {
    val viewportHeightPx: Float
    val contentHeightPx: Float
    val scrollOffsetPx: Float
    val maxScrollPx: Float
    val isScrollInProgress: Boolean
    val overscrollOffsetPx: Float
    fun scrollBy(deltaPx: Float)
}

@Composable
fun rememberScrollStateAdapter(
    scrollState: ScrollState,
    overscrollController: LiquidOverscrollController,
): LiquidScrollbarState {
    return remember(scrollState, overscrollController) {
        object : LiquidScrollbarState {
            override val viewportHeightPx: Float
                get() = overscrollController.viewportHeightPx

            override val contentHeightPx: Float
                get() = overscrollController.viewportHeightPx + scrollState.maxValue.toFloat()

            override val scrollOffsetPx: Float
                get() = scrollState.value.toFloat()

            override val maxScrollPx: Float
                get() = scrollState.maxValue.toFloat()

            override val isScrollInProgress: Boolean
                get() = scrollState.isScrollInProgress ||
                        overscrollController.isRebounding

            override val overscrollOffsetPx: Float
                get() = overscrollController.overscrollOffset.value

            override fun scrollBy(deltaPx: Float) {
                scrollState.dispatchRawDelta(deltaPx)
            }
        }
    }
}

@Composable
fun rememberLazyListStateAdapter(
    lazyListState: LazyListState,
    overscrollController: LiquidOverscrollController,
): LiquidScrollbarState {
    return remember(lazyListState, overscrollController) {
        object : LiquidScrollbarState {
            private var smoothedItemSize = 0f

            override val viewportHeightPx: Float
                get() = overscrollController.viewportHeightPx

            override val contentHeightPx: Float
                get() {
                    val layoutInfo = lazyListState.layoutInfo
                    val visibleItems = layoutInfo.visibleItemsInfo
                    val totalItems = layoutInfo.totalItemsCount
                    if (visibleItems.isEmpty() || totalItems == 0) {
                        return overscrollController.viewportHeightPx
                    }
                    val currentAvg = visibleItems.sumOf { it.size }.toFloat() / visibleItems.size
                    // WHY: EMA smooths average item height so short items leaving the viewport do not cause scrollbar jumps.
                    val effectiveSize = if (smoothedItemSize <= 0f) {
                        smoothedItemSize = currentAvg
                        currentAvg
                    } else {
                        val updated = smoothedItemSize * 0.90f + currentAvg * 0.10f
                        smoothedItemSize = updated
                        updated
                    }
                    return (effectiveSize * totalItems).coerceAtLeast(overscrollController.viewportHeightPx)
                }

            override val scrollOffsetPx: Float
                get() {
                    val layoutInfo = lazyListState.layoutInfo
                    val visibleItems = layoutInfo.visibleItemsInfo
                    if (visibleItems.isEmpty()) return 0f
                    val first = visibleItems.first()
                    val effectiveSize = if (smoothedItemSize > 0f) {
                        smoothedItemSize
                    } else {
                        visibleItems.sumOf { it.size }.toFloat() / visibleItems.size
                    }
                    return (first.index * effectiveSize - first.offset).coerceAtLeast(0f)
                }

            override val maxScrollPx: Float
                get() = (contentHeightPx - viewportHeightPx).coerceAtLeast(0f)

            override val isScrollInProgress: Boolean
                get() = lazyListState.isScrollInProgress ||
                        overscrollController.isRebounding

            override val overscrollOffsetPx: Float
                get() = overscrollController.overscrollOffset.value

            override fun scrollBy(deltaPx: Float) {
                lazyListState.dispatchRawDelta(deltaPx)
            }
        }
    }
}
