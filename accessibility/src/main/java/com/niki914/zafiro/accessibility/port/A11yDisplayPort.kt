package com.niki914.zafiro.accessibility.port

import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.niki914.logging.Logger
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryOrNull
import com.niki914.zafiro.accessibility.driver.AccessibilityDriver
import com.niki914.zafiro.accessibility.driver.SystemAccessibilityDriver
import com.niki914.zafiro.accessibility.shell.ShellPointerDriver
import com.niki914.zafiro.accessibility.tree.DisplayNodeExtractor
import com.niki914.zafiro.api.screen.ActionStatus
import com.niki914.zafiro.api.screen.DisplayPort
import com.niki914.zafiro.api.screen.ImageFrame
import com.niki914.zafiro.api.screen.NodeAction
import com.niki914.zafiro.api.screen.NodeInfo
import com.niki914.zafiro.api.screen.PointerAction
import com.niki914.zafiro.api.screen.ScreenId
import com.niki914.zafiro.api.screen.ScreenImageUnavailable
import com.niki914.zafiro.api.screen.SemanticToken
import com.niki914.zafiro.api.screen.ShowStatus
import com.niki914.zafiro.api.screen.ShowTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

open class A11yDisplayPort(
    override val displayId: Int,
    protected val driver: AccessibilityDriver = SystemAccessibilityDriver,
    protected val shell: ShellPointerDriver = ShellPointerDriver(),
) : DisplayPort {

    private val rawNodeCache = ConcurrentHashMap<Int, AccessibilityNodeInfo>()

    @Volatile
    protected var lastYamlSnapshot: String = ""

    fun getDisplayMetrics(): Pair<Int, Int> = driver.getDisplayMetrics(displayId)

    private fun recycleOldNodes() {
        val oldNodes = rawNodeCache.values.toList()
        rawNodeCache.clear()
        oldNodes.forEach { node ->
            tryOrNull {
                @Suppress("DEPRECATION")
                node.recycle()
            }
        }
    }

    override suspend fun readNodes(): List<NodeInfo> = readNodes(version = "live")

    open suspend fun readNodes(version: String): List<NodeInfo> {
        var root = driver.getActiveWindowRoot(displayId)
        if (root == null) {
            // WHY: window transitions transiently return null root while reattaching.
            for (i in 1..3) {
                delay(50L)
                root = driver.getActiveWindowRoot(displayId)
                if (root != null) break
            }
        }
        if (root == null) {
            Logger.w(TAG, "readNodes: No active window root on displayId=$displayId")
            recycleOldNodes()
            lastYamlSnapshot = ""
            return emptyList()
        }

        val (width, height) = driver.getDisplayMetrics(displayId)
        val appPkg = root.packageName?.toString().orEmpty()

        val extracted = DisplayNodeExtractor.extract(
            root = root,
            screenWidth = width,
            screenHeight = height,
            appPackage = appPkg,
            version = version,
        )

        recycleOldNodes()
        rawNodeCache.putAll(extracted.rawNodeMap)
        lastYamlSnapshot = extracted.yaml

        return extracted.flatNodes
    }

    open suspend fun settle(timeoutMs: Long = DEFAULT_SETTLE_TIMEOUT_MS) {
        val startTime = uptime()
        val initialDwell = minOf(INITIAL_DWELL_MS, timeoutMs)
        if (initialDwell > 0) {
            delay(initialDwell)
        }

        var previousHash: Int? = computeTreeHash()
        var previousSampleTime = uptime()

        while (true) {
            val now = uptime()
            if (now - startTime >= timeoutMs) {
                Logger.d(TAG, "settle reached timeout (${timeoutMs}ms) on displayId=$displayId")
                break
            }
            delay(SETTLE_SAMPLE_INTERVAL_MS)
            val currentHash = computeTreeHash()
            val sampleTime = uptime()
            val lastEventTime = driver.getLastUiEventTime(displayId)

            if (currentHash != null && currentHash == previousHash &&
                lastEventTime <= previousSampleTime &&
                sampleTime - lastEventTime >= EVENT_QUIET_PERIOD_MS
            ) {
                Logger.d(TAG, "settle achieved on displayId=$displayId in ${sampleTime - startTime}ms")
                break
            }

            previousHash = currentHash
            previousSampleTime = sampleTime
        }
    }

    protected open fun computeTreeHash(): Int? {
        val root = driver.getActiveWindowRoot(displayId) ?: return null
        val (width, height) = driver.getDisplayMetrics(displayId)
        val appPkg = root.packageName?.toString().orEmpty()
        val extracted = DisplayNodeExtractor.extract(
            root = root,
            screenWidth = width,
            screenHeight = height,
            appPackage = appPkg,
            version = "settle",
        )
        val hash = extracted.flatNodes.hashCode()
        recycleNodes(extracted.rawNodeMap.values)
        return hash
    }

    private fun recycleNodes(nodes: Collection<AccessibilityNodeInfo>) {
        nodes.forEach { node ->
            tryOrNull {
                @Suppress("DEPRECATION")
                node.recycle()
            }
        }
    }

    private fun uptime(): Long = tryOrNull { SystemClock.elapsedRealtime() } ?: System.currentTimeMillis()

    override suspend fun frame(): ImageFrame {
        val bitmap = driver.takeScreenshot(displayId)
            ?: throw ScreenImageUnavailable("SCREENSHOT_FAILED", "Failed to capture screenshot on displayId=$displayId")

        val pngBytes = encodeBitmapToPng(bitmap)
            ?: throw ScreenImageUnavailable("CODEC_UNAVAILABLE", "Failed to encode screenshot bitmap on displayId=$displayId")

        return ImageFrame(
            screen = ScreenId(if (displayId == Display.DEFAULT_DISPLAY) "phone" else "vd-$displayId"),
            width = bitmap.width,
            height = bitmap.height,
            png = pngBytes,
        )
    }

    override suspend fun perform(
        token: SemanticToken,
        action: NodeAction,
        text: String?,
    ): ActionStatus {
        val node = rawNodeCache[token.index] ?: return ActionStatus.Failed("NODE_STALE")

        val success = when (action) {
            NodeAction.Click -> {
                if (node.isClickable && driver.performNodeAction(node, AccessibilityNodeInfo.ACTION_CLICK)) {
                    true
                } else {
                    val rect = AndroidRect()
                    node.getBoundsInScreen(rect)
                    val cx = rect.centerX().toFloat()
                    val cy = rect.centerY().toFloat()
                    driver.dispatchGesture(displayId, cx, cy, cx, cy, 100L) ||
                            shell.tap(displayId, rect.centerX(), rect.centerY())
                }
            }
            NodeAction.LongClick -> {
                if (node.isLongClickable && driver.performNodeAction(node, AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                    true
                } else {
                    val rect = AndroidRect()
                    node.getBoundsInScreen(rect)
                    val cx = rect.centerX().toFloat()
                    val cy = rect.centerY().toFloat()
                    driver.dispatchGesture(displayId, cx, cy, cx, cy, 1500L) ||
                            shell.swipe(displayId, rect.centerX(), rect.centerY(), rect.centerX(), rect.centerY(), 1500L)
                }
            }
            NodeAction.SetText -> {
                driver.performNodeAction(node, AccessibilityNodeInfo.ACTION_SET_TEXT, text)
            }
            NodeAction.ScrollForward -> {
                if (driver.performNodeAction(node, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    true
                } else {
                    val rect = AndroidRect()
                    node.getBoundsInScreen(rect)
                    val cx = rect.centerX().toFloat()
                    val cy = rect.centerY().toFloat()
                    val targetY = (cy - 200).coerceAtLeast(0f)
                    driver.dispatchGesture(displayId, cx, cy, cx, targetY, 300L) ||
                            shell.swipe(displayId, rect.centerX(), rect.centerY(), rect.centerX(), targetY.toInt(), 300L)
                }
            }
            NodeAction.ScrollBackward -> {
                if (driver.performNodeAction(node, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                    true
                } else {
                    val rect = AndroidRect()
                    node.getBoundsInScreen(rect)
                    val cx = rect.centerX().toFloat()
                    val cy = rect.centerY().toFloat()
                    val targetY = cy + 200
                    driver.dispatchGesture(displayId, cx, cy, cx, targetY, 300L) ||
                            shell.swipe(displayId, rect.centerX(), rect.centerY(), rect.centerX(), targetY.toInt(), 300L)
                }
            }
        }

        return if (success) ActionStatus.Done else ActionStatus.Failed("ACTION_FAILED")
    }

    override suspend fun inject(action: PointerAction): ActionStatus {
        val ok = when (action) {
            is PointerAction.Tap -> gestureOrShell(
                gesture = {
                    driver.dispatchGesture(
                        displayId,
                        action.x.toFloat(),
                        action.y.toFloat(),
                        action.x.toFloat(),
                        action.y.toFloat(),
                        100L,
                    )
                },
                shell = { shell.tap(displayId, action.x, action.y) },
            )
            is PointerAction.LongClick -> gestureOrShell(
                gesture = {
                    driver.dispatchGesture(
                        displayId,
                        action.x.toFloat(),
                        action.y.toFloat(),
                        action.x.toFloat(),
                        action.y.toFloat(),
                        1500L,
                    )
                },
                shell = {
                    shell.swipe(displayId, action.x, action.y, action.x, action.y, 1500L)
                },
            )
            is PointerAction.Swipe -> gestureOrShell(
                gesture = {
                    driver.dispatchGesture(
                        displayId,
                        action.x1.toFloat(),
                        action.y1.toFloat(),
                        action.x2.toFloat(),
                        action.y2.toFloat(),
                        action.durationMs,
                    )
                },
                shell = {
                    shell.swipe(displayId, action.x1, action.y1, action.x2, action.y2, action.durationMs)
                },
            )
            is PointerAction.Key -> {
                if (displayId != Display.DEFAULT_DISPLAY && action.code in GLOBAL_SYSTEM_KEYCODES) {
                    Logger.w(TAG, "Rejected global keycode ${action.code} on secondary displayId=$displayId")
                    return ActionStatus.Failed("UNSUPPORTED_GLOBAL_KEY_ON_VIRTUAL_SCREEN")
                }
                if (displayId == Display.DEFAULT_DISPLAY) {
                    // WHY: maps KeyEvent keycodes (BACK=4, HOME=3, APP_SWITCH=187, NOTIFICATION=83, QUICK_SETTINGS=84) to AccessibilityService.GLOBAL_ACTION_* ints.
                    val globalAction = when (action.code) {
                        4 -> 1
                        3 -> 2
                        187 -> 3
                        83 -> 4
                        84 -> 5
                        else -> null
                    }
                    if (globalAction != null && driver.performGlobalAction(globalAction)) {
                        return ActionStatus.Done
                    }
                }
                runCatchingCancellable {
                    shell.key(displayId, action.code)
                }.getOrElse { error ->
                    Logger.w(TAG, "shell.key failed for displayId=$displayId code=${action.code}", error)
                    false
                }
            }
        }
        return if (ok) ActionStatus.Done else ActionStatus.Failed("ACTION_FAILED")
    }

    private suspend fun gestureOrShell(
        gesture: suspend () -> Boolean,
        shell: suspend () -> Boolean,
    ): Boolean {
        if (gesture()) return true
        return shell()
    }

    override suspend fun show(target: ShowTarget): ShowStatus {
        // WHY: app launching requires Intent/ActivityOptions at the Screen facade, not the raw DisplayPort.
        return ShowStatus.Failed("NOT_SUPPORTED_ON_PORT")
    }

    fun latestYaml(): String = lastYamlSnapshot

    private suspend fun encodeBitmapToPng(bitmap: Bitmap): ByteArray? = withContext(Dispatchers.Default) {
        runCatchingCancellable {
            val software = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatchingCancellable null
            try {
                ByteArrayOutputStream().use { out ->
                    if (!software.compress(Bitmap.CompressFormat.PNG, 100, out)) return@runCatchingCancellable null
                    out.toByteArray()
                }
            } finally {
                software.recycle()
                bitmap.recycle()
            }
        }.onFailure { error ->
            Logger.w(TAG, "encodeBitmapToPng failed: ${error.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "niki914_zafiro_A11yDisplayPort"
        const val DEFAULT_SETTLE_TIMEOUT_MS = 2_000L
        const val INITIAL_DWELL_MS = 200L
        const val SETTLE_SAMPLE_INTERVAL_MS = 50L
        const val EVENT_QUIET_PERIOD_MS = 300L

        // WHY: AOSP routes global keys to DEFAULT_DISPLAY or whole-device hardware, so virtual displays fast-fail them to avoid disrupting the main screen.
        // WHY: HOME=3, APP_SWITCH=187, RECENT_APPS=312, NOTIFICATION=83, QUICK_SETTINGS=84, POWER=26, SLEEP=223, WAKEUP=224, SOFT_SLEEP=276, ASSIST=219, VOICE_ASSIST=231, VOLUME=24/25/164.
        val GLOBAL_SYSTEM_KEYCODES: Set<Int> = setOf(
            3,
            187,
            312,
            83,
            84,
            26,
            223,
            224,
            276,
            219,
            231,
            24,
            25,
            164,
        )
    }
}
