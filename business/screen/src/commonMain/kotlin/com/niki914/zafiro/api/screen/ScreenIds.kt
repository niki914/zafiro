package com.niki914.zafiro.api.screen

import kotlin.jvm.JvmInline

@JvmInline
value class ScreenId(val value: String)

enum class ScreenKind { Phone, VirtualDisplay, Browser }

enum class OpenKind { VirtualDisplay, Browser }

enum class VirtualDisplayOrientation { Portrait, Landscape }

data class ScreenInfo(
    val id: ScreenId,
    val kind: ScreenKind,
    val width: Int,
    val height: Int,
)

val PhoneScreenId: ScreenId = ScreenId("phone")
