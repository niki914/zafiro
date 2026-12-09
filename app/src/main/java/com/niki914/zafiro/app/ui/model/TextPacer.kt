package com.niki914.zafiro.app.ui.model

import com.niki914.zafiro.app.ui.model.TextPacer.Companion.BASE_CHARS_PER_SECOND
import com.niki914.zafiro.app.ui.model.TextPacer.Companion.CATCH_UP_SECONDS
import com.niki914.zafiro.app.ui.model.TextPacer.Companion.MAX_CHARS_PER_SECOND
import kotlinx.coroutines.delay

// WHY: paces streaming text frames and snaps on STALL_SNAP_MS; caller must call reset() at each segment boundary.
internal class TextPacer(
    private val delayFn: suspend (Long) -> Unit = ::delay,
) {
    internal var released: Int = 0
        private set

    private var lastFrameMs: Long = 0L

    internal suspend fun pace(targetChars: Int, onRelease: suspend (Int, Int) -> Unit) {
        if (targetChars <= released) {
            return
        }
        var firstFrame = lastFrameMs == 0L
        while (released < targetChars) {
            val now = System.currentTimeMillis()
            if (!firstFrame && now - lastFrameMs > STALL_SNAP_MS) {
                val from = released
                released = targetChars
                onRelease(from, released)
                break
            }
            // WHY: clamp elapsed time to >= FRAME_MS so virtual-time tests without advancing wall clock still make progress.
            val elapsedS = if (firstFrame) {
                0f
            } else {
                maxOf((now - lastFrameMs) / 1000f, FRAME_MS / 1000f)
            }
            val step = advance(
                current = released.toFloat(),
                target = targetChars.toFloat(),
                elapsedSeconds = elapsedS,
            ).toInt()
            if (step <= 0) {
                delayFn(FRAME_MS)
                lastFrameMs = System.currentTimeMillis()
                firstFrame = false
                continue
            }
            val from = released
            released = (released + step).coerceAtMost(targetChars)
            onRelease(from, released)
            if (released < targetChars) {
                delayFn(FRAME_MS)
            }
            lastFrameMs = System.currentTimeMillis()
            firstFrame = false
        }
        lastFrameMs = System.currentTimeMillis()
    }

    internal fun reset() {
        released = 0
        lastFrameMs = 0L
    }

    internal fun syncReleased(value: Int) {
        if (value > released) released = value
    }

    companion object {
        internal fun advance(
            current: Float,
            target: Float,
            elapsedSeconds: Float,
        ): Float {
            if (current >= target) return target
            val backlog = target - current
            val speed = maxOf(
                BASE_CHARS_PER_SECOND,
                backlog / CATCH_UP_SECONDS,
            ).coerceAtMost(MAX_CHARS_PER_SECOND)
            val step = speed * elapsedSeconds.coerceIn(0f, MAX_FRAME_SECONDS)
            return (current + step).coerceAtMost(target)
        }

        internal const val BASE_CHARS_PER_SECOND = 36f
        internal const val MAX_CHARS_PER_SECOND = 240f
        internal const val CATCH_UP_SECONDS = 0.20f
        internal const val MAX_FRAME_SECONDS = 0.05f
        internal const val STALL_SNAP_MS = 250L
        internal const val FRAME_MS = 50L
    }
}
