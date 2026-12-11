package com.niki914.zafiro.mod

import android.content.Context
import com.niki914.store.XIpcBridge
import com.niki914.xposed.api.util.ContextProvider
import kotlin.time.Duration.Companion.seconds

object HookLocalSettings {

    @Volatile
    private var cached = LocalSettings()

    suspend fun update(context: Context, client: XIpcBridge.StoreClient?): LocalSettings {
        return XService.getLocalSettings(context, client).also { cached = it }
    }

    suspend fun refreshFromHookContext(client: XIpcBridge.StoreClient?): LocalSettings {
        val context = ContextProvider.awaitOrNull(2.seconds) ?: return cached
        return update(context, client)
    }

    fun current(): LocalSettings = cached
}
