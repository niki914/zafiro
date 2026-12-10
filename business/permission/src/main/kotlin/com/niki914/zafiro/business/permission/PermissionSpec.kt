package com.niki914.zafiro.business.permission

import android.Manifest
import android.os.Build

internal sealed interface GrantMechanism {

    data object None : GrantMechanism

    // WHY: appOps is a fallback for OEM ROMs that ignore pm grant and only honor appops.
    data class Runtime(
        val names: List<String>,
        val appOps: List<String> = names,
    ) : GrantMechanism

    data class AppOp(val op: String) : GrantMechanism

    data object Accessibility : GrantMechanism

    data object BatteryOptimization : GrantMechanism
}

internal object PermissionSpec {

    const val NOTIFICATION_API = 33

    // WHY: appops op name is singular POST_NOTIFICATION, unlike Manifest.permission.POST_NOTIFICATIONS.
    const val OP_POST_NOTIFICATION = "POST_NOTIFICATION"
    const val OP_MANAGE_EXTERNAL_STORAGE = "MANAGE_EXTERNAL_STORAGE"
    const val OP_SYSTEM_ALERT_WINDOW = "SYSTEM_ALERT_WINDOW"

    fun appLevelMechanism(permission: Permission, api: Int): GrantMechanism? = when (permission) {
        Permission.NOTIFICATION ->
            if (api < NOTIFICATION_API) {
                GrantMechanism.None
            } else {
                GrantMechanism.Runtime(
                    names = listOf(Manifest.permission.POST_NOTIFICATIONS),
                    appOps = listOf(OP_POST_NOTIFICATION),
                )
            }

        Permission.STORAGE ->
            if (api >= Build.VERSION_CODES.R) {
                GrantMechanism.AppOp(OP_MANAGE_EXTERNAL_STORAGE)
            } else {
                GrantMechanism.Runtime(
                    names = listOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ),
                )
            }

        Permission.OVERLAY -> GrantMechanism.AppOp(OP_SYSTEM_ALERT_WINDOW)
        Permission.ACCESSIBILITY -> GrantMechanism.Accessibility
        Permission.BATTERY_OPTIMIZATION -> GrantMechanism.BatteryOptimization
        Permission.ROOT, Permission.SHIZUKU -> null
    }
}
