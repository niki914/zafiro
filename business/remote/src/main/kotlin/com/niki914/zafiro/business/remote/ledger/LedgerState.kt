package com.niki914.zafiro.business.remote.ledger

import com.niki914.zafiro.api.telemetry.CustomValue
import java.time.LocalDate

internal const val LEDGER_FILE_VERSION = 1

internal data class LastActive(
    val day: LocalDate,
    val versionCode: Int,
)

internal data class PageCount(
    val event: String,
    val label: String?,
    val n: Int,
    val custom: Map<String, CustomValue>,
)

internal data class DayPage(
    val day: LocalDate,
    val dayKey: String,
    val rev: Int,
    val ackedRev: Int,
    val versionCode: Int,
    val prevActiveDay: LocalDate?,
    val prevVersionCode: Int?,
    val counts: List<PageCount>,
    val countsTruncated: Int,
    val firsts: List<String>,
    val custom: Map<String, CustomValue>,
)

// WHY: send throttle metadata is preserved verbatim across ledger read/write cycles.
internal data class LedgerSend(
    val lastOkMs: Long?,
    val nextRetryMs: Long,
    val failures: Int,
)

internal data class LedgerState(
    val v: Int = LEDGER_FILE_VERSION,
    val lastActive: LastActive? = null,
    val pages: List<DayPage> = emptyList(),
    val deletedDays: List<LocalDate> = emptyList(),
    val seenEvents: List<String> = emptyList(),
    val envelopeCustom: Map<String, CustomValue> = emptyMap(),
    val droppedDays: Int = 0,
    val send: LedgerSend = LedgerSend(lastOkMs = null, nextRetryMs = 0L, failures = 0),
) {
    companion object {
        fun empty(): LedgerState = LedgerState()
    }
}

internal data class SendSnapshot(
    val days: List<DayPage>,
    val droppedDays: Int,
    val envelopeCustom: Map<String, CustomValue>,
)
