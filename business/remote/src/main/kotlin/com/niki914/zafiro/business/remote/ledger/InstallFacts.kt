package com.niki914.zafiro.business.remote.ledger

import com.niki914.zafiro.api.telemetry.TelemetryContract
import com.niki914.zafiro.business.remote.channel.ApkChannelReader
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

internal data class InstallFacts(
    val v: Int,
    val installStampMs: Long,
    val firstChannel: String,
    val firstVersionCode: Int?,
    val installDay: String,
    val installId: String = "",
) {
    companion object {
        const val VERSION = 1
        private val UUID_V4_REGEX = Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
        )

        fun isValidInstallId(value: String?): Boolean =
            value != null && UUID_V4_REGEX.matches(value)

        fun resolve(
            firstInstallTimeMs: Long,
            lastUpdateTimeMs: Long,
            versionCode: Int,
            isDebug: Boolean,
            stampedChannel: String?,
            stored: InstallFacts? = null,
            installIdFactory: () -> String = { UUID.randomUUID().toString() },
        ): InstallFacts {
            if (stored != null &&
                stored.v == VERSION &&
                stored.installStampMs == firstInstallTimeMs
            ) {
                return if (isValidInstallId(stored.installId)) {
                    stored
                } else {
                    stored.copy(installId = installIdFactory())
                }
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
                installId = installIdFactory(),
            )
        }

        private fun utcDay(epochMs: Long): String =
            Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.UTC).toLocalDate().toString()
    }
}
