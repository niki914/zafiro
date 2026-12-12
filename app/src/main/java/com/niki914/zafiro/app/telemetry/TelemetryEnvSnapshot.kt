package com.niki914.zafiro.app.telemetry

import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.telemetry.CustomKeyDef
import com.niki914.zafiro.api.telemetry.CustomValue
import com.niki914.zafiro.api.telemetry.TelemetryContract
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.repo.BuiltinToolGroups
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.findService
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

internal object TelemetryEnvSnapshot {
    private val OFFICIAL_HOSTS = setOf(
        "api.deepseek.com",
        "api.openai.com",
        "api.anthropic.com",
        "generativelanguage.googleapis.com",
        "openrouter.ai",
        "api.moonshot.cn",
        "dashscope.aliyuncs.com",
        "api.siliconflow.cn",
        "ark.cn-beijing.volces.com",
        "opencode.ai",
        "api.commandcode.ai",
    )

    suspend fun collect(permissionManager: PermissionManager): Map<String, CustomValue> {
        val result = LinkedHashMap<String, CustomValue>(24)

        val llmDoc = runCatchingCancellable { XRepo.llmConfigs.document() }.getOrNull()
        val active = llmDoc?.activeConfig()
        val provider = active?.provider?.trim()
            ?.take(TelemetryContract.LIMIT_CUSTOM_STRING_LENGTH)
            ?.ifEmpty { "none" }
            ?: "none"
        val model = active?.model?.trim()
            ?.take(TelemetryContract.LIMIT_CUSTOM_STRING_LENGTH)
            ?.ifEmpty { "none" }
            ?: "none"

        result[CustomKeyDef.ActiveProvider.wireName] = CustomValue.Str(provider)
        result[CustomKeyDef.ActiveModel.wireName] = CustomValue.Str(model)
        result[CustomKeyDef.EndpointKind.wireName] = CustomValue.Str(classifyEndpointKind(active?.endpoint))
        result[CustomKeyDef.LlmConfigsN.wireName] = CustomValue.Num(llmDoc?.configs?.size ?: 0)

        result[CustomKeyDef.McpServersN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.mcp.list().count { it.enabled } }.getOrDefault(0)
        )
        result[CustomKeyDef.SkillsN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.skills.listEnabled().size }.getOrDefault(0)
        )
        result[CustomKeyDef.PyToolsN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.customPyTools.list().size }.getOrDefault(0)
        )
        result[CustomKeyDef.MemoriesN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.memory.list().size }.getOrDefault(0)
        )
        result[CustomKeyDef.ExecRulesN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.executionRules.list().size }.getOrDefault(0)
        )
        result[CustomKeyDef.MaskRulesN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.maskingRules.list().size }.getOrDefault(0)
        )
        result[CustomKeyDef.TakeoverRulesN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.takeoverRules.list().size }.getOrDefault(0)
        )
        result[CustomKeyDef.QuickPromptsN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.quickPrompts.list().size }.getOrDefault(0)
        )
        result[CustomKeyDef.TextActionsN.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.textActions.list().size }.getOrDefault(0)
        )

        result[CustomKeyDef.PhoneUseConsent.wireName] = CustomValue.Bool(
            runCatchingCancellable { XRepo.phoneUseConsentGranted() }.getOrDefault(false)
        )
        result[CustomKeyDef.AccessibilityOn.wireName] = CustomValue.Bool(
            runCatchingCancellable {
                permissionManager.status(Permission.ACCESSIBILITY) == PermissionState.GRANTED
            }.getOrDefault(false)
        )
        result[CustomKeyDef.ShizukuReady.wireName] = CustomValue.Bool(
            runCatchingCancellable {
                permissionManager.status(Permission.SHIZUKU) == PermissionState.GRANTED
            }.getOrDefault(false)
        )
        result[CustomKeyDef.RootReady.wireName] = CustomValue.Bool(
            runCatchingCancellable {
                permissionManager.status(Permission.ROOT) == PermissionState.GRANTED
            }.getOrDefault(false)
        )

        result[CustomKeyDef.McpServiceOn.wireName] = CustomValue.Bool(
            runCatchingCancellable { XRepo.mcpService.get().enabled }.getOrDefault(false)
        )
        result[CustomKeyDef.FloatingBallOn.wireName] = CustomValue.Bool(
            runCatchingCancellable { XRepo.floatingBallEnabled() }.getOrDefault(false)
        )
        result[CustomKeyDef.TakeoverIsolated.wireName] = CustomValue.Bool(
            runCatchingCancellable { XRepo.voiceAssistantIsolatedSession() }.getOrDefault(true)
        )

        val builtinByName = runCatchingCancellable {
            XRepo.builtinTools.list().associateBy { it.name }
        }.getOrDefault(emptyMap())
        val toolScreenOn = BuiltinToolGroups.find("screen_operation")?.members
            ?.all { builtinByName[it]?.enabled == true } ?: false
        val toolDevOn = BuiltinToolGroups.find("dev_tools")?.members
            ?.any { builtinByName[it]?.enabled == true } ?: false

        result[CustomKeyDef.ToolScreenOn.wireName] = CustomValue.Bool(toolScreenOn)
        result[CustomKeyDef.ToolDevOn.wireName] = CustomValue.Bool(toolDevOn)
        result[CustomKeyDef.CodemodeOn.wireName] = CustomValue.Bool(
            builtinByName["codemode"]?.enabled == true
        )
        result[CustomKeyDef.AppPatchSuitesN.wireName] = CustomValue.Num(
            runCatchingCancellable { findService<AppPatchService>()?.listSuites()?.size ?: 0 }
                .getOrDefault(0)
        )
        result[CustomKeyDef.CompactionPct.wireName] = CustomValue.Num(
            runCatchingCancellable { XRepo.contextCompactionThresholdPercent() }.getOrDefault(70)
        )
        result[CustomKeyDef.RepetitionSens.wireName] = CustomValue.Str(
            runCatchingCancellable { XRepo.repetitionSensitivity().wireValue }.getOrDefault("loose")
        )

        return result
    }

    internal fun classifyEndpointKind(rawEndpoint: String?): String {
        val trimmed = rawEndpoint?.trim().orEmpty()
        if (trimmed.isEmpty()) return "unknown"
        val rawHost = trimmed.toHttpUrlOrNull()?.host
            ?: runCatchingCancellable { URI(trimmed).host }.getOrNull()
            ?: return "unknown"
        val host = rawHost.trim().trimStart('[').trimEnd(']').lowercase()
        if (host.isEmpty()) return "unknown"

        if (isLocalHost(host)) return "local"
        if (host in OFFICIAL_HOSTS || host.endsWith(".deepseek.com")) return "official"
        return "relay"
    }

    private fun isLocalHost(host: String): Boolean {
        if (host == "localhost" || host == "0.0.0.0" || host == "::1" || host.endsWith(".local")) {
            return true
        }
        if (':' in host && (host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:"))) {
            return true
        }
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val (a, b) = octets[0] to octets[1]
        return a == 127 ||
            a == 10 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31)
    }
}
