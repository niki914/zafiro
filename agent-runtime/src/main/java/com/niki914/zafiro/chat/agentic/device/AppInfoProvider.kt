package com.niki914.zafiro.chat.agentic.device

import com.niki914.xposed.api.util.ContextProvider
import com.niki914.xposed.api.util.XProvider
import kotlin.time.Duration.Companion.seconds

object AppInfoProvider : XProvider<AppInfoCache>() {
    @Volatile
    private var installed = false

    suspend fun cache(): AppInfoCache {
        if (!installed) {
            val context = ContextProvider.awaitOrNull(2.seconds)?.applicationContext
                ?: throw IllegalStateException("Context unavailable after timeout: cannot create AppInfoCache")
            installed = provide(AppInfoCache(context)) || installed
        }
        return await()
    }

    suspend fun warmUp() {
        cache().warmUp()
    }
}
