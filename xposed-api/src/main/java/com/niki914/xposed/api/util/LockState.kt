package com.niki914.xposed.api.util

import android.app.KeyguardManager
import android.os.UserManager
import kotlin.time.Duration.Companion.seconds

object LockState {

    suspend fun isUnlocked(): Boolean {
        val context = ContextProvider.awaitOrNull(1.seconds) ?: return false
        val keyguardManager = context.getSystemService(KeyguardManager::class.java)
            ?: return false
        val userManager = context.getSystemService(UserManager::class.java)
            ?: return false

        return userManager.isUserUnlocked && !keyguardManager.isDeviceLocked
    }
}
