package com.niki914.zafiro.business.remote.profile

import com.niki914.xsettings.XSettings
import com.niki914.zafiro.api.telemetry.TelemetryContract
import com.niki914.zafiro.service.requireService

internal object ReportedAppLanguage {
    private val settings: XSettings
        get() = requireService()

    fun read(): String? = boundedLanguageTag(
        settings.appLanguageTag.value,
        TelemetryContract.LIMIT_APP_LANG_LENGTH,
    )
}
