package com.niki914.xsettings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// WHY: read-only cross-module settings contract; add a field only when a module outside :app depends on it.
interface XSettings {

    val floatingBallAutoExpand: StateFlow<Boolean>

    // WHY: empty string means follow system locale.
    val appLanguageTag: StateFlow<String>

    val stopRoundOnCommandDeny: StateFlow<Boolean>
        get() = MutableStateFlow(true)

    val phoneUseConsentGranted: StateFlow<Boolean>
        get() = MutableStateFlow(false)

    suspend fun setPhoneUseConsentGranted(granted: Boolean) {}

    val appPatchConsentGranted: StateFlow<Boolean>
        get() = MutableStateFlow(false)

    suspend fun setAppPatchConsentGranted(granted: Boolean) {}
}
