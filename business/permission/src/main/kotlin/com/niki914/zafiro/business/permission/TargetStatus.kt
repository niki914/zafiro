package com.niki914.zafiro.business.permission

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings

internal object TargetStatus {

    fun query(
        context: Context,
        permission: Permission,
        accessibilityService: ComponentName?,
    ): PermissionState =
        when (val mechanism = PermissionSpec.appLevelMechanism(permission, Build.VERSION.SDK_INT)) {
            null -> PermissionState.UNKNOWN
            GrantMechanism.None -> PermissionState.GRANTED
            is GrantMechanism.Runtime -> runtimePermission(context, mechanism)
            is GrantMechanism.AppOp -> when (permission) {
                Permission.STORAGE -> storage()
                Permission.OVERLAY -> overlay(context)
                else -> PermissionState.UNKNOWN
            }

            GrantMechanism.Accessibility -> accessibility(context, accessibilityService)
        }

    private fun runtimePermission(
        context: Context,
        mechanism: GrantMechanism.Runtime,
    ): PermissionState {
        val granted = mechanism.names.all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        return if (granted) PermissionState.GRANTED else PermissionState.DENIED_BY_USER
    }

    fun storage(): PermissionState =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
            PermissionState.GRANTED
        } else {
            PermissionState.DENIED_BY_USER
        }

    fun overlay(context: Context): PermissionState =
        if (Settings.canDrawOverlays(context)) {
            PermissionState.GRANTED
        } else {
            PermissionState.DENIED_BY_USER
        }

    // WHY: system settings store accessibility services in either short (pkg/.Cls) or full (pkg/pkg.Cls) form.
    fun accessibility(context: Context, service: ComponentName?): PermissionState {
        if (service == null) return PermissionState.UNAVAILABLE
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return PermissionState.DENIED_BY_USER
        val hit = enabled.split(":").any { matches(it, context, service) }
        return if (hit) PermissionState.GRANTED else PermissionState.DENIED_BY_USER
    }

    private fun matches(stored: String, context: Context, service: ComponentName): Boolean {
        if (stored == service.flattenToShortString()) return true
        val pkg = stored.substringBefore("/", missingDelimiterValue = "")
        val cls = stored.substringAfter("/", missingDelimiterValue = "")
        if (pkg.isEmpty() || cls.isEmpty()) return false
        val fullCls = if (cls.startsWith(".")) pkg + cls else cls
        return pkg == service.packageName && fullCls == service.className
    }
}
