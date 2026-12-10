package com.niki914.zafiro.app.ui.model

import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.service.requireService

internal suspend fun requestBatteryExemptionIfNeeded() {
    val manager = requireService<PermissionManager>()
    if (manager.status(Permission.BATTERY_OPTIMIZATION) == PermissionState.GRANTED) {
        return
    }
    manager.request(Permission.BATTERY_OPTIMIZATION)
}
