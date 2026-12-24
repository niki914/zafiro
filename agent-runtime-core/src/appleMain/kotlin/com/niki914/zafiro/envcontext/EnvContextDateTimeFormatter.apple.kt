package com.niki914.zafiro.envcontext

import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.timeZoneWithName

internal actual fun formatEnvDate(
    timestampMs: Long,
    timeZoneId: String?,
    localeTag: String?,
): String = formatWithPattern(timestampMs, "yyyy-MM-dd EEEE", timeZoneId, localeTag)

internal actual fun formatEnvTime(
    timestampMs: Long,
    timeZoneId: String?,
    localeTag: String?,
): String = formatWithPattern(timestampMs, "HH:mm", timeZoneId, "en_US_POSIX")

private fun formatWithPattern(
    timestampMs: Long,
    pattern: String,
    timeZoneId: String?,
    localeTag: String?,
): String {
    val formatter = NSDateFormatter()
    formatter.calendar = NSCalendar(calendarIdentifier = NSCalendarIdentifierGregorian)
    formatter.timeZone = timeZoneId?.let { NSTimeZone.timeZoneWithName(it) } ?: NSTimeZone.localTimeZone
    formatter.locale = localeTag?.let { NSLocale(localeIdentifier = it) } ?: NSLocale.currentLocale
    formatter.dateFormat = pattern
    val date = NSDate.dateWithTimeIntervalSince1970(timestampMs / 1000.0)
    return formatter.stringFromDate(date)
}
