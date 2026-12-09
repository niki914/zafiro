package com.niki914.zafiro.repo

import com.niki914.zafiro.mod.WebSettings
import kotlinx.serialization.json.JsonObject

sealed interface WebSettingsResult {
    data class Success(
        val settings: WebSettings,
        val requestedVersionCode: Long?,
        val resolvedVersionCode: Long?,
        val source: WebSettingsSource,
        val isFallbackVersion: Boolean,
    ) : WebSettingsResult

    data class RequestFailed(
        val reason: WebSettingsFailureReason,
        val cause: Throwable? = null,
    ) : WebSettingsResult

    data object IpcUnreachable : WebSettingsResult

    fun configOrNull(): JsonObject? = (this as? Success)?.settings?.config
}

enum class WebSettingsSource

enum class WebSettingsFailureReason

object WebSettingsVersionFallback
