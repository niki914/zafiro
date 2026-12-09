package com.niki914.zafiro.business.application

import android.app.Activity
import android.app.Application
import androidx.activity.result.ActivityResultLauncher

enum class RuntimeDialogResult {
    GRANTED,
    DENIED,

    // WHY: dialog failed to show (no foreground or launcher unavailable), distinct from user denial.
    NOT_SHOWN,
}

interface ApplicationService {

    fun getApplication(): Application

    // WHY: filters out finishing/destroyed activities; callers must not cache the returned reference.
    fun getActivity(): Activity?

    suspend fun awaitForeground(timeoutMs: Long): Activity?

    // WHY: single-slot launcher requires serial requests; ActivityResultLauncher must be registered before STARTED.
    suspend fun requestRuntimePermission(permission: String): RuntimeDialogResult

    suspend fun awaitNextResume(timeoutMs: Long): Boolean

    fun isHomeChatActive(): Boolean = false

    fun setHomeChatActive(active: Boolean) {}

    fun launchMainActivity(targetConversationId: String? = null) {}

    fun handleNavigationIntent(targetConversationId: String?) {}

    // WHY: one-shot delivery per switch request so Activity recreation does not replay consumed targets.
    val conversationSwitchRequests: kotlinx.coroutines.flow.Flow<String>
        get() = kotlinx.coroutines.flow.emptyFlow()

    fun installPermissionLauncher(launcher: ActivityResultLauncher<String>)

    fun onRuntimePermissionResult(granted: Boolean)

    companion object {
        const val EXTRA_TARGET_CONVERSATION_ID = "com.niki914.zafiro.extra.TARGET_CONVERSATION_ID"
    }
}
