package com.niki914.zafiro.repo

import com.niki914.xsettings.XSettings
import kotlinx.coroutines.flow.StateFlow

object XSettingsImpl : XSettings {

    override val floatingBallAutoExpand: StateFlow<Boolean>
        get() = XRepo.floatingBallAutoExpandSetting

    override val appLanguageTag: StateFlow<String>
        get() = XRepo.appLanguageTagSetting

    override val stopRoundOnCommandDeny: StateFlow<Boolean>
        get() = XRepo.stopRoundOnCommandDenySetting

    override val phoneUseConsentGranted: StateFlow<Boolean>
        get() = XRepo.phoneUseConsentGrantedSetting

    override suspend fun setPhoneUseConsentGranted(granted: Boolean) {
        XRepo.setPhoneUseConsentGranted(granted)
    }

    override val appPatchConsentGranted: StateFlow<Boolean>
        get() = XRepo.appPatchConsentGrantedSetting

    override suspend fun setAppPatchConsentGranted(granted: Boolean) {
        XRepo.setAppPatchConsentGranted(granted)
    }
}
