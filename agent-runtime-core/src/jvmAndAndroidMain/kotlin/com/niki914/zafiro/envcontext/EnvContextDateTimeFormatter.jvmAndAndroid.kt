package com.niki914.zafiro.envcontext

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal actual fun formatEnvDate(
    timestampMs: Long,
    timeZoneId: String?,
    localeTag: String?,
): String = formatWithPattern(timestampMs, "yyyy-MM-dd EEEE", timeZoneId, localeTag)

internal actual fun formatEnvTime(
    timestampMs: Long,
    timeZoneId: String?,
    localeTag: String?,
): String = formatWithPattern(timestampMs, "HH:mm", timeZoneId, localeTag)

private fun formatWithPattern(
    timestampMs: Long,
    pattern: String,
    timeZoneId: String?,
    localeTag: String?,
): String {
    val zone = timeZoneId?.let(ZoneId::of) ?: ZoneId.systemDefault()
    val locale = localeTag?.let(Locale::forLanguageTag) ?: Locale.getDefault()
    val formatter = DateTimeFormatter.ofPattern(pattern, locale)
    return Instant.ofEpochMilli(timestampMs).atZone(zone).format(formatter)
}
