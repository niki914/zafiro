package com.niki914.zafiro.api.telemetry

import com.niki914.zafiro.service.findService

object Metrics {
    private fun telemetry(): Telemetry? = findService<Telemetry>()

    fun onboardComplete(provider: String) {
        telemetry()?.record(EventDef.OnboardComplete, label = sanitizeLabel(provider))
        telemetry()?.record(EventDef.FirstOnboard)
    }

    fun chatTurnStart(hasAttachment: Boolean) {
        val label = if (hasAttachment) "attachment" else "text"
        telemetry()?.record(EventDef.ChatTurnStart, label = label)
    }

    fun chatTurnEnd(status: String) {
        telemetry()?.record(EventDef.ChatTurnEnd, label = status)
        if (status == "success") {
            telemetry()?.record(EventDef.FirstChat)
        }
    }

    fun takeoverInvoke(host: String) {
        telemetry()?.record(EventDef.TakeoverInvoke, label = sanitizeLabel(host))
        telemetry()?.record(EventDef.FirstTakeover)
    }
}

fun sanitizeLabel(raw: String): String {
    if (raw.isBlank()) return "unknown"
    val replaced = buildString {
        for (ch in raw.trim().lowercase()) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> append(ch)
                ch == '-' || ch.isWhitespace() || ch == '_' -> append('_')
                else -> Unit
            }
        }
    }
    val collapsed = replaced.replace(Regex("_+"), "_").trim('_')
    if (collapsed.isEmpty()) return "unknown"
    val validStart = if (collapsed[0] in 'a'..'z') collapsed else "p_$collapsed"
    val truncated = validStart.take(TelemetryContract.LIMIT_NAME_LENGTH).trimEnd('_')
    return truncated.ifEmpty { "unknown" }
}
