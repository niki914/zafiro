package com.niki914.zafiro.api.telemetry

import com.niki914.zafiro.service.findService

object Metrics {
    private const val FIRST_TOKEN_CAP_MS = 120_000L

    private fun telemetry(): Telemetry? = findService<Telemetry>()

    fun markColdStart(source: String) {
        telemetry()?.markColdStart(source)
    }

    fun onboardComplete(provider: String) {
        telemetry()?.record(EventDef.OnboardComplete, label = sanitizeLabel(provider))
        telemetry()?.record(EventDef.FirstOnboard)
    }

    fun pageView(pageName: String) {
        telemetry()?.record(EventDef.PageView, label = sanitizeLabel(pageName))
    }

    fun conversationCreate(source: String) {
        telemetry()?.record(EventDef.ConversationCreate, label = sanitizeLabel(source))
    }

    fun chatTurnStart(modality: String) {
        telemetry()?.record(EventDef.ChatTurnStart, label = sanitizeLabel(modality))
    }

    fun chatTurnEnd(status: String) {
        telemetry()?.record(EventDef.ChatTurnEnd, label = sanitizeLabel(status))
        if (status == "success") {
            telemetry()?.record(EventDef.FirstChat)
        }
    }

    fun modelTurn(model: String) {
        val trimmed = model.trim()
        if (trimmed.isEmpty()) return
        telemetry()?.record(EventDef.ModelTurn, label = sanitizeLabel(trimmed))
    }

    fun thinkingTurn() {
        telemetry()?.record(EventDef.ThinkingTurn)
    }

    fun chatCompact(source: String) {
        telemetry()?.record(EventDef.ChatCompact, label = sanitizeLabel(source))
    }

    fun llmRetry() {
        telemetry()?.record(EventDef.LlmRetry)
    }

    fun llmFirstToken(source: String, elapsedMs: Long) {
        if (elapsedMs <= 0L) return
        val label = if (source == "takeover") "takeover" else "chat"
        telemetry()?.record(
            EventDef.LlmFirstTokenMs,
            label = label,
            n = elapsedMs.coerceAtMost(FIRST_TOKEN_CAP_MS).toInt(),
        )
    }

    fun hookLoad(source: String) {
        telemetry()?.record(EventDef.HookLoad, label = hookSourceLabel(source))
    }

    fun hookLoadFail(source: String) {
        telemetry()?.record(EventDef.HookLoadFail, label = hookSourceLabel(source))
    }

    private fun hookSourceLabel(source: String): String =
        if (source == "local_file" || source == "file") "file" else "content_provider"

    fun turnDepth(toolCount: Int) {
        val count = toolCount.coerceAtLeast(0)
        val bucket = when {
            count == 0 -> "d0"
            count <= 2 -> "d1_2"
            count <= 7 -> "d3_7"
            else -> "d8_plus"
        }
        val t = telemetry() ?: return
        t.record(EventDef.TurnDepth, label = bucket)
        t.setDayCustomMax(CustomKeyDef.MaxTurnTools, count)
    }

    fun contextBucket(tokens: Long) {
        if (tokens <= 0L) return
        val bucket = when {
            tokens < 8_000L -> "lt_8k"
            tokens < 32_000L -> "8k_32k"
            tokens < 100_000L -> "32k_100k"
            else -> "gt_100k"
        }
        telemetry()?.record(EventDef.ContextBucket, label = bucket)
    }

    fun toolCall(toolLabel: String) {
        val clean = sanitizeLabel(toolLabel)
        val t = telemetry() ?: return
        t.record(EventDef.ToolCall, label = clean)
        t.record(EventDef.FirstToolCall)
        when (clean) {
            "screen_operation", "screens", "screenshot" -> t.record(EventDef.FirstPhoneUse)
            "mcp" -> t.record(EventDef.FirstMcp)
            "load_skill" -> t.record(EventDef.FirstSkill)
            "execute_python", "py_meta_tools", "custom_py" -> t.record(EventDef.FirstPyTool)
            "memory" -> t.record(EventDef.FirstMemory)
            "codemode" -> t.record(EventDef.FirstCodemode)
            "app_patch" -> t.record(EventDef.FirstAppPatch)
        }
    }

    fun toolFail(toolLabel: String) {
        val clean = sanitizeLabel(toolLabel)
        toolCall(clean)
        telemetry()?.record(EventDef.ToolFail, label = clean)
    }

    fun approvalDecision(decision: String) {
        telemetry()?.record(EventDef.ApprovalDecision, label = sanitizeLabel(decision))
    }

    fun screenOpen(kind: String) {
        val clean = sanitizeLabel(kind)
        val t = telemetry() ?: return
        t.record(EventDef.ScreenOpen, label = clean)
        if (clean == "virtual_display") {
            t.record(EventDef.FirstVirtualDisplay)
        }
    }

    fun takeoverInvoke(host: String) {
        telemetry()?.record(EventDef.TakeoverInvoke, label = sanitizeLabel(host))
        telemetry()?.record(EventDef.FirstTakeover)
    }

    fun featureUse(feature: String) {
        telemetry()?.record(EventDef.FeatureUse, label = sanitizeLabel(feature))
    }
}

fun sanitizeLabel(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "unknown"
    val sanitized = buildString(trimmed.length.coerceAtMost(TelemetryContract.LIMIT_LABEL_LENGTH)) {
        for (ch in trimmed) {
            val out = when {
                ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' -> ch
                ch == '_' || ch == '.' || ch == ':' || ch == '/' || ch == '@' || ch == '-' -> ch
                ch.isWhitespace() -> '_'
                else -> continue
            }
            append(out)
            if (length >= TelemetryContract.LIMIT_LABEL_LENGTH) break
        }
    }
    return sanitized.ifEmpty { "unknown" }
}
