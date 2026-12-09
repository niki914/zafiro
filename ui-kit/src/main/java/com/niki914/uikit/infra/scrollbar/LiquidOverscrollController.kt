package com.niki914.uikit.infra.scrollbar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

@Stable
class LiquidOverscrollController internal constructor(
    private val scope: CoroutineScope,
) {
    val overscrollOffset = Animatable(0f)

    var viewportHeightPx by mutableFloatStateOf(0f)

    var isRebounding by mutableStateOf(false)
        private set

    val nestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            val current = overscrollOffset.value
            if (current == 0f) return Offset.Zero

            return if (current > 0f && available.y < 0f) {
                val consumedY = available.y.coerceAtLeast(-current)
                scope.launch { overscrollOffset.snapTo(current + consumedY) }
                Offset(0f, consumedY)
            } else if (current < 0f && available.y > 0f) {
                val consumedY = available.y.coerceAtMost(-current)
                scope.launch { overscrollOffset.snapTo(current + consumedY) }
                Offset(0f, consumedY)
            } else {
                Offset.Zero
            }
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (available.y == 0f) return Offset.Zero

            val current = overscrollOffset.value
            val vH = if (viewportHeightPx > 0f) viewportHeightPx else 1000f
            val rubberScale = (1f - abs(current) / (vH * 0.9f)).coerceIn(0.12f, 1f)
            val delta = available.y * rubberScale * LiquidScrollbarDefaults.RubberBandDamping

            scope.launch {
                overscrollOffset.snapTo(current + delta)
            }
            // WHY: return Zero so overscroll deltas are not reported as consumed scroll to parent nestedScroll.
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            // WHY: consume remaining fling velocity when released in overscroll so it never flips into reverse momentum.
            if (abs(overscrollOffset.value) > 0.5f) {
                animateReturn()
                return available
            }
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            // WHY: feed leftover fling velocity into a critically-damped spring for smooth overshoot and single-pass return.
            if (available.y != 0f) {
                isRebounding = true
                try {
                    overscrollOffset.animateTo(
                        targetValue = 0f,
                        initialVelocity = available.y * 0.42f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessLow,
                        ),
                    )
                } finally {
                    isRebounding = false
                }
                return Velocity(0f, available.y)
            }
            return Velocity.Zero
        }
    }

    suspend fun animateReturn() {
        isRebounding = true
        try {
            overscrollOffset.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        } finally {
            isRebounding = false
        }
    }
}

@Composable
fun rememberLiquidOverscrollController(): LiquidOverscrollController {
    val scope = rememberCoroutineScope()
    return remember { LiquidOverscrollController(scope) }
}
