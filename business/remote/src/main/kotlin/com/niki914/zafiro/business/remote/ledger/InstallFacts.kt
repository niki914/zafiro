package com.niki914.zafiro.business.remote.ledger

import com.niki914.zafiro.api.telemetry.TelemetryContract
import com.niki914.zafiro.business.remote.channel.ApkChannelReader
import java.time.Instant
import java.time.ZoneOffset

internal data class InstallFacts(
    val v: Int,
    val installStampMs: Long,
    val firstChannel: String,
    val firstVersionCode: Int?,
    val installDay: String,
) {
    companion object {
        const val VERSION = 1

        fun resolve(
            firstInstallTimeMs: Long,
            lastUpdateTimeMs: Long,
            versionCode: Int,
            isDebug: Boolean,
            stampedChannel: String?,
            stored: InstallFacts? = null,
        ): InstallFacts {
            if (stored != null &&
                stored.v == VERSION &&
                stored.installStampMs == firstInstallTimeMs
            ) {
                return stored
            }
            val legacy = firstInstallTimeMs < lastUpdateTimeMs
            return InstallFacts(
                v = VERSION,
                installStampMs = firstInstallTimeMs,
                firstChannel = if (legacy) {
                    TelemetryContract.CHANNEL_LEGACY_NAME
                } else {
                    ApkChannelReader.freshInstallChannel(isDebug, stampedChannel)
                },
                firstVersionCode = if (legacy) null else versionCode,
                installDay = utcDay(firstInstallTimeMs),
            )
        }

        private fun utcDay(epochMs: Long): String =
            Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.UTC).toLocalDate().toString()
    }
}
