package com.niki914.zafiro.business.permission

internal interface ChannelHandler {
    val channel: Channel

    val minSdk: MinSdk

    fun status(permission: Permission): PermissionState

    // WHY: must return only after state is settled (no fire-and-forget); cancellation during Activity destruction yields no result.
    suspend fun request(permission: Permission): PermissionState
}

internal fun Permission.isAppLevelGrantable(accessibilityServiceAvailable: Boolean): Boolean =
    when (this) {
        Permission.OVERLAY, Permission.NOTIFICATION, Permission.STORAGE,
        Permission.BATTERY_OPTIMIZATION -> true
        Permission.ACCESSIBILITY -> accessibilityServiceAvailable
        Permission.ROOT, Permission.SHIZUKU -> false
    }
