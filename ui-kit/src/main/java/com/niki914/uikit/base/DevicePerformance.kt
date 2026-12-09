package com.niki914.uikit.base

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

val LocalLowEndDevice = staticCompositionLocalOf { false }

// WHY: Android totalMem excludes kernel/hardware reserved RAM, so 6 GB devices report ~5.4-5.7 GB while 8 GB devices report 7.3+ GB.
private const val LOW_END_RAM_THRESHOLD_BYTES = 6L * 1024L * 1024L * 1024L

@Volatile
private var cachedLowEndDevice: Boolean? = null

fun isLowEndDevice(context: Context): Boolean {
    cachedLowEndDevice?.let { return it }

    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val isLowRam = activityManager?.isLowRamDevice == true
    val totalMemBelowThreshold = if (activityManager != null) {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        memInfo.totalMem in 1 until LOW_END_RAM_THRESHOLD_BYTES
    } else {
        false
    }

    // WHY: OEM ROMs commonly report 0 for undeclared Media Performance Class; only explicit values 1..30 indicate low-end.
    val lowPerformanceClass = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        Build.VERSION.MEDIA_PERFORMANCE_CLASS in 1 until Build.VERSION_CODES.S

    return (isLowRam || totalMemBelowThreshold || lowPerformanceClass).also {
        cachedLowEndDevice = it
    }
}

@Composable
internal fun rememberIsLowEndDevice(): Boolean {
    val view = LocalView.current
    if (view.isInEditMode) return false
    val context = LocalContext.current
    return remember(context) { isLowEndDevice(context) }
}
