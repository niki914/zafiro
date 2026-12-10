package com.niki914.zafiro.business.permission

enum class Permission {
    ROOT,
    SHIZUKU,
    NOTIFICATION,
    OVERLAY,
    ACCESSIBILITY,

    // WHY: semantic file-access goal; uses MANAGE_EXTERNAL_STORAGE on API 30+ and runtime storage permissions below 30.
    STORAGE,

    BATTERY_OPTIMIZATION,
}

enum class Channel {
    ROOT_SHELL,
    SHIZUKU,
    SYSTEM_DIALOG,
    JUMP_SETTINGS,
}

enum class PermissionState {
    GRANTED,
    DENIED_BY_USER,
    UNAVAILABLE,
    FAILED,

    // WHY: status cannot be queried silently (e.g. root probe would trigger a prompt); treated as non-terminal in fallback chains.
    UNKNOWN,
}

@JvmInline
internal value class MinSdk(val api: Int)

data class Attempt(
    val permission: Permission,
    val channel: Channel,
    val state: PermissionState,
    val detail: String? = null,
)

data class PermissionResult(
    val permission: Permission,
    val finalState: PermissionState,
    val attempts: List<Attempt>,
)
