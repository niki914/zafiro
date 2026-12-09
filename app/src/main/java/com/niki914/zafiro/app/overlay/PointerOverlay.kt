package com.niki914.zafiro.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import com.niki914.zafiro.animation.PointerCurveMath
import com.niki914.zafiro.animation.PointerCurveMath.MovementMode
import com.niki914.zafiro.api.util.tryIgnore
import com.niki914.zafiro.app.R
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class PointerOverlay {

    companion object {
        private const val FADE_DURATION_MS = 300L
        private const val POINTER_SIZE_DP = 80
        private const val AUTO_HIDE_TIMEOUT_MS = 60_000L
    }

    // WHY: view stays attached and toggles visibility via alpha to avoid addView/removeView flash races.
    private var wm: WindowManager? = null
    private var view: ImageView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var attached = false
    private var density = 2f

    @Volatile
    var isShowing = false
        private set

    private var curX = 0f
    private var curY = 0f
    private var curHeading = PointerCurveMath.IDLE_HEADING_RAD
    private var screenW = 0
    private var screenH = 0
    private var runningAnim: ValueAnimator? = null

    private val handler = Handler(Looper.getMainLooper())

    private val autoHideRunnable = Runnable {
        hide()
    }

    private fun scheduleAutoHide() {
        handler.removeCallbacks(autoHideRunnable)
        handler.postDelayed(autoHideRunnable, AUTO_HIDE_TIMEOUT_MS)
    }

    private fun cancelAutoHide() {
        handler.removeCallbacks(autoHideRunnable)
    }

    // WHY: track unwrapped heading across frames and animations to prevent +/-180 deg jumps.
    private var prevAngleDeg =
        Math.toDegrees(PointerCurveMath.IDLE_HEADING_RAD.toDouble()).toFloat()

    fun init(ctx: Context) {
        val dm = ctx.resources.displayMetrics
        density = dm.density
        screenW = dm.widthPixels
        screenH = dm.heightPixels
        val sizePx = (POINTER_SIZE_DP * density).toInt()

        wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        view = ImageView(ctx).apply {
            setImageResource(R.drawable.cursor)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        lp = WindowManager.LayoutParams(
            sizePx, sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        view?.alpha = 0f

        tryAttach()
    }

    fun show(x: Float, y: Float) {
        isShowing = true
        handler.post {
            view?.animate()?.cancel()
            tryAttach()
            curX = x
            curY = y
            curHeading = PointerCurveMath.IDLE_HEADING_RAD
            prevAngleDeg = Math.toDegrees(curHeading.toDouble()).toFloat()
            applyTransform(x, y, curHeading)
            view?.animate()?.alpha(1f)?.setDuration(FADE_DURATION_MS)?.start()
            scheduleAutoHide()
        }
    }

    fun hide() {
        isShowing = false
        handler.post {
            cancelAutoHide()
            view?.animate()?.cancel()
            cancelAnim()
            view?.animate()?.alpha(0f)?.setDuration(FADE_DURATION_MS)?.start()
        }
    }

    fun keepAlive() {
        handler.post {
            if (isShowing) {
                scheduleAutoHide()
            }
        }
    }

    fun dispose() {
        isShowing = false
        handler.post {
            cancelAutoHide()
            view?.animate()?.cancel()
            cancelAnim()
            if (attached) {
                tryIgnore {
                    wm?.removeViewImmediate(view)
                }
                attached = false
            }
        }
    }

    suspend fun animateTo(
        x: Float, y: Float, mode: MovementMode,
    ) {
        if (!attached) return
        isShowing = true
        handler.post {
            scheduleAutoHide()
            view?.animate()?.cancel()
            view?.alpha = 1f
        }
        cancelAnim()
        val t = PointerCurveMath.buildTrajectory(
            curX, curY, curHeading, x, y, mode, screenW, screenH,
        )
        animateAlong(t)
        handler.post { if (isShowing) scheduleAutoHide() }
    }

    suspend fun showSwipe(
        sx: Float, sy: Float, ex: Float, ey: Float, duration: Long,
    ) {
        if (!attached) return
        isShowing = true
        handler.post {
            scheduleAutoHide()
            view?.animate()?.cancel()
            view?.alpha = 1f
        }
        cancelAnim()

        val fly = PointerCurveMath.buildTrajectory(
            curX, curY, curHeading, sx, sy, MovementMode.FLY, screenW, screenH,
        )
        animateAlong(fly)

        delayOnMain(PointerCurveMath.SWIPE_GAP_MS)

        val swipe = PointerCurveMath.buildTrajectory(
            sx, sy, curHeading, ex, ey, MovementMode.TRANSLATE, screenW, screenH,
        )
        animateAlongRaw(swipe, duration)
        handler.post { if (isShowing) scheduleAutoHide() }
    }

    suspend fun stroke(
        x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long,
    ) {
        if (!attached) return
        isShowing = true
        handler.post {
            scheduleAutoHide()
            view?.animate()?.cancel()
            view?.alpha = 1f
        }
        cancelAnim()
        val swipe = PointerCurveMath.buildTrajectory(
            x1, y1, curHeading, x2, y2, MovementMode.TRANSLATE, screenW, screenH,
        )
        animateAlongRaw(swipe, durationMs)
        handler.post { if (isShowing) scheduleAutoHide() }
    }

    private suspend fun animateAlong(
        trajectory: PointerCurveMath.Trajectory,
    ) {
        animateAlongRaw(trajectory, trajectory.totalDurationMs)
    }

    private suspend fun animateAlongRaw(
        trajectory: PointerCurveMath.Trajectory,
        durationMs: Long,
    ) {
        if (trajectory.totalLen <= 0f) return

        val isFly = trajectory.mode == MovementMode.FLY

        suspendCancellableCoroutine<Unit> { cont ->
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                interpolator = LinearInterpolator()
                duration = durationMs
                addUpdateListener {
                    val timeFrac = it.animatedValue as Float
                    val distFrac = if (isFly) {
                        PointerCurveMath.easeInOutSine(timeFrac)
                    } else {
                        timeFrac
                    }
                    val frame = trajectory.sampleAtDistance(distFrac)
                    val rawDeg = Math.toDegrees(frame.headingRad.toDouble()).toFloat()
                    val unwrapped = PointerCurveMath.unwrapAngle(rawDeg, prevAngleDeg)
                    prevAngleDeg = unwrapped
                    val headingRad =
                        Math.toRadians(unwrapped.toDouble()).toFloat()
                    handler.post {
                        curX = frame.x
                        curY = frame.y
                        curHeading = headingRad
                        applyTransform(frame.x, frame.y, headingRad)
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) {
                        runningAnim = null
                        curX = trajectory.endX
                        curY = trajectory.endY
                        handler.post {
                            applyTransform(trajectory.endX, trajectory.endY, curHeading)
                        }
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onAnimationCancel(a: Animator) {
                        runningAnim = null
                        if (cont.isActive) cont.resume(Unit)
                    }
                })
            }
            cont.invokeOnCancellation {
                handler.post {
                    if (runningAnim === anim) {
                        anim.cancel()
                        runningAnim = null
                    }
                }
            }
            handler.post {
                if (cont.isActive) {
                    runningAnim = anim
                    anim.start()
                }
            }
        }
    }

    private fun cancelAnim() {
        val anim = runningAnim
        runningAnim = null
        if (anim != null) {
            handler.post { anim.cancel() }
        }
    }

    // WHY: idempotent attach resets alpha=0 before addView so late overlay-permission grants never flash at alpha=1.
    private fun tryAttach() {
        if (attached || wm == null || view == null || lp == null) return
        tryIgnore {
            view!!.alpha = 0f
            wm!!.addView(view, lp)
            attached = true
        }
    }

    private fun applyTransform(x: Float, y: Float, headingRad: Float) {
        val p = lp ?: return
        val half = (POINTER_SIZE_DP * density / 2f).toInt()
        p.x = x.toInt() - half
        p.y = y.toInt() - half
        // WHY: cursor drawable tip points top-left (IDLE_HEADING_RAD), so subtract it for View.rotation.
        view?.rotation =
            Math.toDegrees((headingRad - PointerCurveMath.IDLE_HEADING_RAD).toDouble()).toFloat()
        tryIgnore {
            if (attached) wm?.updateViewLayout(view, p)
        }
    }

    private suspend fun delayOnMain(ms: Long) {
        suspendCancellableCoroutine<Unit> { cont ->
            handler.postDelayed({ if (cont.isActive) cont.resume(Unit) }, ms)
        }
    }
}
