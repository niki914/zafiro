package com.niki914.zafiro.envcontext

internal expect fun formatEnvDate(
    timestampMs: Long,
    timeZoneId: String?,
    localeTag: String?,
): String

internal expect fun formatEnvTime(
    timestampMs: Long,
    timeZoneId: String?,
    localeTag: String?,
): String
