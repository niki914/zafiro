package com.niki914.zafiro.api.telemetry

import com.niki914.zafiro.service.installService

interface Telemetry {
    fun record(
        event: EventDef,
        label: String? = null,
        n: Int = 1,
        custom: Map<String, CustomValue> = emptyMap(),
    )

    fun setEnvelopeCustom(key: CustomKeyDef, value: CustomValue?)

    fun setDayCustom(key: CustomKeyDef, value: CustomValue?)
}

sealed interface EventDef {
    val wireName: String

    data object AppColdStart : EventDef { override val wireName = "app_cold_start" }
    data object AppForeground : EventDef { override val wireName = "app_foreground" }
    data object AppActiveDuration : EventDef { override val wireName = "app_active_duration" }
    data object OnboardComplete : EventDef { override val wireName = "onboard_complete" }
    data object ChatTurnStart : EventDef { override val wireName = "chat_turn_start" }
    data object ChatTurnEnd : EventDef { override val wireName = "chat_turn_end" }
    data object TakeoverInvoke : EventDef { override val wireName = "takeover_invoke" }
    data object FirstOnboard : EventDef { override val wireName = "first_onboard" }
    data object FirstChat : EventDef { override val wireName = "first_chat" }
    data object FirstTakeover : EventDef { override val wireName = "first_takeover" }
}

sealed interface CustomKeyDef {
    val wireName: String

    data object UserCohort : CustomKeyDef { override val wireName = "user_cohort" }
}

sealed interface CustomValue {
    data class Str(val value: String) : CustomValue
    data class Num(val value: Int) : CustomValue
    data class Bool(val value: Boolean) : CustomValue
}
