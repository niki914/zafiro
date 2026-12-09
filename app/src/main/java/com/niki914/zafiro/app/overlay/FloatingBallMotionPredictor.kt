package com.niki914.zafiro.app.overlay

import com.niki914.zafiro.remoteview.floatingball.DockSide
import kotlin.math.hypot
import kotlin.math.pow

data class TimedPoint(
    val x: Float,
    val y: Float,
    val timeMillis: Long,
)

data class PredictionResult(
    val targetX: Int,
    val targetY: Int,
    val targetDock: DockSide,
    val willSubmerge: Boolean,
    val durationMillis: Long,
)

class FloatingBallMotionPredictor(
    private val sampleWindowMs: Long = 200L,
    private val maxGlideDistancePx: Float,
    private val snapThresholdPx: Float,
    private val screenWidthPx: Int,
    private val ballWidthPx: Int,
    var submergedPx: Int,
    private val minBallY: Int,
    private val maxBallY: Int,
    private val minVelocityThreshold: Float = 0.45f,
    private val maxVelocityThreshold: Float = 2.2f,
) {
    private val samplePoints = ArrayDeque<TimedPoint>()

    fun recordPoint(x: Float, y: Float, timeMillis: Long = System.currentTimeMillis()) {
        samplePoints.addLast(TimedPoint(x, y, timeMillis))
        pruneOldSamples(timeMillis)
    }

    fun reset() {
        samplePoints.clear()
    }

    private fun pruneOldSamples(nowMillis: Long) {
        val cutoff = nowMillis - sampleWindowMs
        while (samplePoints.size > 2 && samplePoints.first().timeMillis < cutoff) {
            samplePoints.removeFirst()
        }
    }

    fun predict(
        currentBallX: Int,
        currentBallY: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): PredictionResult {
        pruneOldSamples(nowMillis)

        if (samplePoints.size < 2) {
            return resolveStaticSnap(currentBallX, currentBallY)
        }

        val start = samplePoints.first()
        val end = samplePoints.last()
        val dt = (end.timeMillis - start.timeMillis).coerceAtLeast(1)

        // WHY: treat a >100ms pause before release as stationary with no inertia.
        if (nowMillis - end.timeMillis > 100L) {
            return resolveStaticSnap(currentBallX, currentBallY)
        }

        val dx = end.x - start.x
        val dy = end.y - start.y
        val distance = hypot(dx.toDouble(), dy.toDouble()).toFloat()

        if (distance <= 0.001f) {
            return resolveStaticSnap(currentBallX, currentBallY)
        }

        val velocity = distance / dt

        if (velocity < minVelocityThreshold) {
            return resolveStaticSnap(currentBallX, currentBallY)
        }

        // WHY: 1.25 exponent increases low-speed damping to keep glide restrained.
        val speedRatio =
            ((velocity - minVelocityThreshold) / (maxVelocityThreshold - minVelocityThreshold)).coerceIn(
                0f,
                1f
            )
        val glideScale = speedRatio.pow(1.25f)
        val glideDistance = maxGlideDistancePx * glideScale

        val dirX = dx / distance
        val dirY = dy / distance

        val projectedX = currentBallX + (glideDistance * dirX).toInt()
        val projectedY =
            (currentBallY + (glideDistance * dirY).toInt()).coerceIn(minBallY, maxBallY)

        val landing = evaluateLanding(projectedX, projectedY)

        // WHY: parabolic deceleration has v(0) = 1.6 * D / T, so T = 1.6 * D / v0 matches release velocity monotonically.
        val actualDistance = hypot(
            (landing.targetX - currentBallX).toDouble(),
            (landing.targetY - currentBallY).toDouble(),
        ).toFloat()

        val computedDuration = if (velocity > 0.05f) {
            (1.6f * actualDistance / velocity).toLong()
        } else {
            200L
        }
        val clampedDuration = computedDuration.coerceIn(180L, 320L)

        return landing.copy(durationMillis = clampedDuration)
    }

    private fun resolveStaticSnap(currentBallX: Int, currentBallY: Int): PredictionResult {
        return evaluateLanding(currentBallX, currentBallY).copy(durationMillis = 200L)
    }

    private fun evaluateLanding(
        projectedX: Int,
        projectedY: Int,
    ): PredictionResult {
        val leftSubmergedX = -submergedPx
        val rightSubmergedX = screenWidthPx - (ballWidthPx - submergedPx)

        val distanceToLeft = projectedX.toFloat()
        val distanceToRight = (screenWidthPx - (projectedX + ballWidthPx)).toFloat()

        return when {
            distanceToLeft < snapThresholdPx -> {
                PredictionResult(
                    targetX = leftSubmergedX,
                    targetY = projectedY,
                    targetDock = DockSide.Left,
                    willSubmerge = true,
                    durationMillis = 200L,
                )
            }

            distanceToRight < snapThresholdPx -> {
                PredictionResult(
                    targetX = rightSubmergedX,
                    targetY = projectedY,
                    targetDock = DockSide.Right,
                    willSubmerge = true,
                    durationMillis = 200L,
                )
            }

            else -> {
                val dock = if (distanceToLeft < distanceToRight) DockSide.Left else DockSide.Right
                PredictionResult(
                    targetX = projectedX,
                    targetY = projectedY,
                    targetDock = dock,
                    willSubmerge = false,
                    durationMillis = 200L,
                )
            }
        }
    }
}
