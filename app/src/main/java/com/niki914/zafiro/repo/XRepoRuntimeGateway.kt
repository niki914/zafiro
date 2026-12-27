package com.niki914.zafiro.repo

import com.niki914.logging.Logger
import com.niki914.okia.error.RequestAuthException
import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.app.R
import com.niki914.zafiro.repo.chatgpt.ChatGptAccounts
import com.niki914.zafiro.repo.chatgpt.PlanPermissionMissing
import com.niki914.zafiro.repo.chatgpt.SignInRequired
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.settings.MemoryMutationResult
import com.niki914.zafiro.settings.RuntimeSettingsGateway
import com.niki914.zafiro.settings.model.ChatGptPlan
import com.niki914.zafiro.settings.model.DEFAULT_CONTEXT_WINDOW_TOKENS
import com.niki914.zafiro.settings.model.DEFAULT_MAX_TOKENS
import com.niki914.zafiro.settings.model.LlmProtocol
import com.niki914.zafiro.settings.model.RuntimeBuiltinToolSetting
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import com.niki914.zafiro.settings.model.RuntimeLoadedSkill
import com.niki914.zafiro.settings.model.RuntimeMaskingRule
import com.niki914.zafiro.settings.model.RuntimeMcpServer
import com.niki914.zafiro.settings.model.RuntimeSkillMetadata
import com.niki914.zafiro.settings.model.RuntimeToolValidation

class XRepoRuntimeGateway(
    private val repo: XRepo = XRepo,
) : RuntimeSettingsGateway {
    private companion object {
        const val LOG_TAG = "niki914_zafiro_XRepoRuntimeGateway"
        const val SOURCE_USER = "user"
        const val SOURCE_PROVIDER = "provider"
        const val SOURCE_OPENROUTER = "openrouter"
        const val SOURCE_DEFAULT = "default"
    }

    override suspend fun readLlmConfig(agentId: String, configId: String?): RuntimeLlmConfig {
        val doc = repo.llmConfigs.document()
        val target = configId?.takeIf { it.isNotBlank() }?.let { id ->
            doc.configs.firstOrNull { it.id == id } ?: run {
                Logger.w(LOG_TAG, "Config id=$id not found, falling back to active config")
                null
            }
        }
        val active = target ?: doc.activeConfig()
        val memories = repo.agents.memoriesFor(agentId)

        // WHY: 4-tier local resolution (user > provider /models > OpenRouter > default); reads caches only on miss.
        suspend fun providerFacts(): CloudModelFacts? {
            return repo.cloudFacts.providerFacts(active?.endpoint, active?.model)
        }

        suspend fun openRouterFacts(): CloudModelFacts? {
            return OpenRouterCatalogApi.match(
                repo.cloudFacts.openRouter().models,
                active?.model.orEmpty()
            )
        }

        val maxTokensLimit = resolveTokenCount(
            userText = active?.maxTokensText,
            providerValue = { providerFacts()?.maxOutputTokens },
            openRouterValue = { openRouterFacts()?.maxOutputTokens },
            fallback = DEFAULT_MAX_TOKENS.toLong(),
        )
        val contextWindowLimit = resolveTokenCount(
            userText = active?.contextWindowText,
            providerValue = { providerFacts()?.windowTokens },
            openRouterValue = { openRouterFacts()?.windowTokens },
            fallback = DEFAULT_CONTEXT_WINDOW_TOKENS,
        )
        val maxTokens = maxTokensLimit.first.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        // WHY: log resolution source because cloud limits often resemble defaults (e.g. 1M vs 1048576).
        Logger.i(
            LOG_TAG,
            "token limits model=${active?.model} " +
                    "maxTokens=$maxTokens(${maxTokensLimit.second}) " +
                    "contextWindow=${contextWindowLimit.first}(${contextWindowLimit.second})"
        )
        val plan = active?.takeIf { it.provider == ChatGptPlan.PROVIDER }?.let { config ->
            ChatGptPlan(config.id) {
                try {
                    ChatGptAccounts.accessToken(config.id)
                } catch (_: SignInRequired) {
                    throw RequestAuthException(repo.context().getString(R.string.chatgpt_failed))
                } catch (_: PlanPermissionMissing) {
                    throw RequestAuthException(repo.context().getString(R.string.chatgpt_permission))
                }
            }
        }
        return RuntimeLlmConfig(
            chatGptPlan = plan,
            provider = active?.provider.orEmpty(),
            endpoint = if (plan != null) ChatGptPlan.ENDPOINT else LlmConfigSanitizer.sanitizeEndpoint(active?.endpoint.orEmpty()),
            apiKey = if (plan != null) "" else LlmConfigSanitizer.sanitizeApiKey(active?.apiKey.orEmpty()),
            model = active?.model.orEmpty(),
            protocol = if (plan != null) LlmProtocol.OpenAiResponses.wireId else active?.protocol.orEmpty(),
            supportsImages = active?.supportsImages ?: false,
            proxy = active?.proxy.orEmpty(),
            thinkingLevel = active?.thinkingLevel.orEmpty(),
            prompt = active?.prompt?.trim()?.takeIf(String::isNotBlank)
                ?: doc.prompt.trim().takeIf(String::isNotBlank)
                ?: "",
            memories = memories,
            idleTimeoutSeconds = repo.llmIdleTimeoutSeconds().takeIf { it > 0L },
            retryMaxAttempts = repo.llmRetryMaxAttempts(),
            repetitionSensitivity = repo.repetitionSensitivity(),
            compactionThresholdPercent = repo.contextCompactionThresholdPercent(),
            maxTokens = maxTokens,
            contextWindowTokens = contextWindowLimit.first,
            envContext = doc.envContext,
            headers = if (plan != null) emptyMap() else active?.headers.orEmpty(),
        )
    }

    private suspend fun resolveTokenCount(
        userText: String?,
        providerValue: suspend () -> Long?,
        openRouterValue: suspend () -> Long?,
        fallback: Long,
    ): Pair<Long, String> {
        userText?.let(TokenCountText::parse)?.takeIf { it > 0L }
            ?.let { return it to SOURCE_USER }
        providerValue()?.takeIf { it > 0L }?.let { return it to SOURCE_PROVIDER }
        openRouterValue()?.takeIf { it > 0L }?.let { return it to SOURCE_OPENROUTER }
        return fallback to SOURCE_DEFAULT
    }

    override suspend fun listMcpServers(): List<RuntimeMcpServer> = repo.mcp.list()

    override suspend fun listEnabledSkills(): List<RuntimeSkillMetadata> {
        return repo.skills.listEnabled()
    }

    override suspend fun loadSkill(id: String): RuntimeLoadedSkill? {
        val detail = repo.skills.getDetail(id)
        // WHY: the agent writes Java right after loading app-patch, so warming the dex compiler here hides its cold start in that window; other skills skip it.
        if (id == "app-patch" && detail?.enabled == true) {
            findService<AppPatchService>()?.warmUpCompiler()
        }
        return detail
    }

    override suspend fun addMemory(value: String) {
        repo.memory.add(value)
    }

    override suspend fun removeMemory(oldText: String): MemoryMutationResult {
        return repo.memory.removeByText(oldText)
    }

    override suspend fun replaceMemory(oldText: String, content: String): MemoryMutationResult {
        return repo.memory.replaceByText(oldText, content)
    }

    override suspend fun listCustomPyTools(): List<RuntimeCustomPyTool> = repo.customPyTools.list()

    override suspend fun saveCustomPyTool(
        tool: RuntimeCustomPyTool,
        overwrite: Boolean,
    ): RuntimeToolValidation? {
        return repo.customPyTools.save(tool, overwrite)
    }

    override suspend fun deleteCustomPyTool(name: String) {
        repo.customPyTools.delete(name)
    }

    override suspend fun setCustomPyToolEnabled(name: String, enabled: Boolean) {
        repo.customPyTools.setEnabled(name, enabled)
    }

    override suspend fun listBuiltinToolSettings(): List<RuntimeBuiltinToolSetting> {
        return repo.builtinTools.list()
    }

    override suspend fun setBuiltinToolEnabled(
        name: String,
        enabled: Boolean,
    ): RuntimeToolValidation? {
        return repo.builtinTools.setEnabled(name, enabled)
    }

    override suspend fun setBuiltinToolGroupEnabled(
        groupId: String,
        enabled: Boolean,
    ): RuntimeToolValidation? {
        return repo.builtinTools.setGroupEnabled(groupId, enabled)
    }

    override suspend fun listExecutionRules(): List<RuntimeExecutionRule> {
        return repo.executionRules.list()
    }

    override suspend fun listMaskingRules(): List<RuntimeMaskingRule> {
        return repo.maskingRules.list()
    }
}
