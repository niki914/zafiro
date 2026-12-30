package com.niki914.zafiro.apple

import com.niki914.xsettings.XSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class AppleXSettings(
    initialStopRoundOnCommandDeny: Boolean = true,
) : XSettings {
    private val stopRoundFlow = MutableStateFlow(initialStopRoundOnCommandDeny)

    override val floatingBallAutoExpand: StateFlow<Boolean> = MutableStateFlow(false)

    override val appLanguageTag: StateFlow<String> = MutableStateFlow("")

    override val stopRoundOnCommandDeny: StateFlow<Boolean> = stopRoundFlow.asStateFlow()

    fun updateStopRoundOnCommandDeny(enabled: Boolean) {
        stopRoundFlow.value = enabled
    }
}
