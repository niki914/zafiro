package com.niki914.zafiro.chat

import com.niki914.logging.Logger
import com.niki914.okia.ImageSaver
import com.niki914.okia.Okia
import com.niki914.okia.TurnOptions
import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.error.RetryPolicy
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.SerializationHolder
import com.niki914.okia.loop.RequestLogger
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.protocol.AnthropicMessagesProtocol
import com.niki914.okia.protocol.ChatProtocol
import com.niki914.okia.protocol.GoogleOpenAiCompat
import com.niki914.okia.protocol.OpenAIChatCompletionCompat
import com.niki914.okia.protocol.OpenAIChatCompletionProtocol
import com.niki914.okia.protocol.OpenAIResponsesProtocol
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.zafiro.api.screen.Screens
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.chat.agentic.AndroidImageLoader
import com.niki914.zafiro.chat.agentic.python.PyRuntime
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import com.niki914.zafiro.chat.compaction.ContextPruner
import com.niki914.zafiro.chat.agentic.python.ChaquopyStdioLauncher
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.okia.mcp.StdioProcessLauncher
import com.niki914.zafiro.envcontext.DeviceStateProvider
import com.niki914.zafiro.envcontext.DeviceStateSnapshot
import com.niki914.zafiro.envcontext.EnvContextInjectionHook
import com.niki914.zafiro.masking.MaskingHook
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.settings.RuntimeEnvironment
import com.niki914.zafiro.settings.model.LlmProtocol
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** 孤儿工具调用兜底文案：只说结果缺失与疑似异常中断，不断言进程被杀。 */
private const val TOOL_RESULT_MISSING =
    "Tool result missing: execution may have been interrupted abnormally."

internal class LlmConfigRequiredException : IllegalStateException("LLM config is required")

/**
 * Okia 实例装配器与生命周期持有者。
 *
 * 负责协议解析、OkiaConfig 组装、Hooks 挂载以及会话流转发。
 */
internal class OkiaSessionAssembler(
    private val toolRegistry: ToolRegistry,
    private val imageLoader: AndroidImageLoader?,
    private val ensureImageSaver: suspend () -> ImageSaver?,
    private val conversationIdProvider: () -> String? = { null },
) {
    internal companion object {
        const val LOG_TAG = "niki914_zafiro_OkiaSessionAssembler"

        /**
         * 请求级诊断：每段 HTTP 请求一行。出问题时用来区分「一个请求在复读」
         * 与「app 在反复重发」——okia 无 Logger，由宿主注入实现。
         */
        val androidRequestLogger = object : RequestLogger {
            override fun started(segment: Int, attempt: Int) {
                Logger.i(LOG_TAG, "request start segment=$segment attempt=$attempt")
            }

            override fun completed(
                segment: Int,
                attempt: Int,
                elapsedMs: Long,
                stopReason: String?,
                failed: Boolean,
            ) {
                Logger.i(
                    LOG_TAG,
                    "request done segment=$segment attempt=$attempt elapsedMs=$elapsedMs " +
                            "stopReason=${stopReason ?: "null"} failed=$failed"
                )
            }
        }

        internal val compactPruningHook = object : Hooks {
            override suspend fun beforeSerialization(request: SerializationHolder) {
                val outcome = ContextPruner.prune(request.history)
                if (outcome.hasCompacted) {
                    request.write(request.snapshot, outcome.messages, "compact_prune")
                    Logger.i(
                        LOG_TAG,
                        "compactPruningHook pruned: ${request.history.size} -> ${outcome.messages.size} (dropped ${outcome.prunedCount})"
                    )
                }
            }
        }
    }

    var activeSession: Okia? = null
    var sessionProtocol: LlmProtocol? = null
        private set

    var deviceStateProvider: DeviceStateProvider? = null

    private val envContextInjectionHook = EnvContextInjectionHook(
        getLlmConfig = {
            runCatchingCancellable { RuntimeEnvironment.awaitSettingsGateway().readLlmConfig() }
                .getOrDefault(RuntimeLlmConfig())
        },
        deviceStateProvider = {
            deviceStateProvider?.getDeviceState()
                ?: findService<DeviceStateProvider>()?.getDeviceState()
                ?: DeviceStateSnapshot()
        },
        getConversation = { currentConversation.value },
        virtualDisplayProvider = {
            val convId = conversationIdProvider() ?: currentConversation.value?.id
            if (!convId.isNullOrBlank()) {
                findService<Screens>()?.virtualDisplayContext(convId)
            } else {
                null
            }
        },
    )

    private val maskingHook = MaskingHook(
        listMaskingRules = {
            runCatchingCancellable { RuntimeEnvironment.awaitSettingsGateway().listMaskingRules() }
                .getOrDefault(emptyList())
        }
    )

    private val conversationForwardScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val conversationFlow = MutableStateFlow<Conversation?>(null)
    private var sessionForwardJob: Job? = null

    val currentConversation: StateFlow<Conversation?> get() = conversationFlow

    var okiaFactory: AgentSessionEngine.OkiaFactory =
        AgentSessionEngine.OkiaFactory { protocol, restore, config ->
            openOkiaWithDefaultProtocol(protocol, restore, config)
        }

    fun resetForTest() {
        kotlinx.coroutines.runBlocking { activeSession?.close() }
        activeSession = null
        sessionProtocol = null
        sessionForwardJob?.cancel()
        sessionForwardJob = null
        conversationFlow.value = null
        okiaFactory = AgentSessionEngine.OkiaFactory { protocol, restore, config ->
            openOkiaWithDefaultProtocol(protocol, restore, config)
        }
    }

    suspend fun obtainSession(
        protocol: LlmProtocol?,
        config: ResolvedLlmConfig,
        restore: SessionSnapshot? = null,
        forceNew: Boolean = false,
    ): Okia {
        if (!forceNew && restore == null) {
            activeSession?.takeIf { sessionProtocol == protocol }?.let { return it }
        }
        val carried = restore ?: activeSession?.takeIf { sessionProtocol != protocol }?.export()
        activeSession?.close()
        return openSession(protocol ?: LlmProtocol.Default, config, carried).also {
            activeSession = it
            sessionProtocol = protocol
            forwardConversation(it)
        }
    }

    private suspend fun openSession(
        protocol: LlmProtocol,
        config: ResolvedLlmConfig,
        restore: SessionSnapshot?,
    ): Okia = okiaFactory.create(protocol, restore, config)

    private fun forwardConversation(session: Okia) {
        sessionForwardJob?.cancel()
        sessionForwardJob = conversationForwardScope.launch {
            session.conversation.collect { conversationFlow.value = it }
        }
    }

    suspend fun closeSession() {
        activeSession?.close()
        activeSession = null
        sessionProtocol = null
        sessionForwardJob?.cancel()
        sessionForwardJob = null
        conversationFlow.value = null
    }

    suspend fun resetConversation() {
        PyRuntime.kill()
        TerminalSessionPool.closeAll()
        SessionRegistry.clear()
        closeSession()
    }

    suspend fun stopCurrentRound() {
        activeSession?.stop()
    }

    private suspend fun openOkiaWithDefaultProtocol(
        protocol: LlmProtocol,
        restore: SessionSnapshot?,
        config: ResolvedLlmConfig,
    ): Okia {
        val endpoint = config.endpoint.ifBlank { protocolDefaultEndpointFallback(protocol) }
        val wireProtocol = wireProtocolFor(protocol)
        val saver = ensureImageSaver()
        return Okia.open(wireProtocol, restore) {
            this.endpoint = endpoint
            apiKey = config.apiKey
            model = config.model
            hooks += killToolResourcesHook
            hooks += fixIncompleteToolCallsHook
            hooks += compactPruningHook
            hooks += envContextInjectionHook
            hooks += maskingHook
            idleTimeoutSeconds = config.idleTimeoutSeconds ?: AgentSessionEngine.NO_IDLE_TIMEOUT_SECONDS
            retryPolicy = RetryPolicy(maxAttempts = config.retryMaxAttempts)
            maxTokens = config.maxTokens
            toolRegistry = this@OkiaSessionAssembler.toolRegistry
            imageLoader = this@OkiaSessionAssembler.imageLoader
            imageSaver = saver
            supportsImages = imageLoader != null && config.supportsImages
            thinkingLevel = config.thinkingLevel
            proxy = config.proxy
            requestLogger = androidRequestLogger
            repetitionConfig = config.repetitionSensitivity.toRepetitionConfig()
            stdioLauncher = chaquopyStdioLauncher
        }
    }

    // approach A：Python stdio MCP 服务器跑在 App 内置 Chaquopy 进程内。
    // 惰性构造（需要 cacheDir + PyRuntime），只有配置了 py: 服务器才会用到。
    private val chaquopyStdioLauncher: StdioProcessLauncher by lazy {
        ChaquopyStdioLauncher(
            cacheDir = { ContextProvider.awaitIfAvailable()?.applicationContext?.cacheDir },
            startServer = { dir, module -> PyRuntime.startStdioServer(dir, module) },
            stopServer = { dir -> PyRuntime.stopStdioServer(dir) },
        )
    }

    internal fun isImageSupported(configSupportsImages: Boolean): Boolean {
        return imageLoader != null && configSupportsImages
    }

    internal fun protocolDefaultEndpointFallback(protocol: LlmProtocol): String {
        return when (protocol) {
            LlmProtocol.DeepSeek -> "https://api.deepseek.com/chat/completions"
            LlmProtocol.OpenAiChatCompletions -> "https://api.openai.com/v1/chat/completions"
            LlmProtocol.GoogleOpenAi ->
                "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"

            LlmProtocol.OpenAiResponses -> "https://api.openai.com/v1/responses"
            LlmProtocol.AnthropicMessages -> "https://api.anthropic.com/v1/messages"
        }
    }

    private fun wireProtocolFor(protocol: LlmProtocol): ChatProtocol = when (protocol) {
        LlmProtocol.DeepSeek -> OpenAIChatCompletionProtocol()
        LlmProtocol.OpenAiChatCompletions ->
            OpenAIChatCompletionProtocol(Json, OpenAIChatCompletionCompat())

        LlmProtocol.GoogleOpenAi ->
            OpenAIChatCompletionProtocol(Json, GoogleOpenAiCompat())

        LlmProtocol.OpenAiResponses -> OpenAIResponsesProtocol()
        LlmProtocol.AnthropicMessages -> AnthropicMessagesProtocol()
    }

    suspend fun generateSummary(
        protocol: LlmProtocol,
        config: ResolvedLlmConfig,
        systemPrompt: String,
        userPrompt: String,
    ): String {
        val endpoint = config.endpoint.ifBlank { protocolDefaultEndpointFallback(protocol) }
        val wireProtocol = wireProtocolFor(protocol)
        val session = Okia.open(wireProtocol) {
            this.endpoint = endpoint
            apiKey = config.apiKey
            model = config.model
            idleTimeoutSeconds = config.idleTimeoutSeconds ?: AgentSessionEngine.NO_IDLE_TIMEOUT_SECONDS
            retryPolicy = RetryPolicy(maxAttempts = config.retryMaxAttempts)
            maxTokens = config.maxTokens
            thinkingLevel = config.thinkingLevel
            proxy = config.proxy
            requestLogger = androidRequestLogger
            repetitionConfig = config.repetitionSensitivity.toRepetitionConfig()
        }
        try {
            var summary = ""
            session.send(
                text = userPrompt,
                options = TurnOptions(systemPrompt = systemPrompt),
            ) { event ->
                if (event is TurnEvent.TurnCompleted) {
                    summary = event.message.content.filterIsInstance<ContentBlock.Text>()
                        .joinToString("\n") { it.text }
                }
            }
            return summary
        } finally {
            session.close()
        }
    }

    fun validateLlmConfig(config: RuntimeLlmConfig) {
        if (config.endpoint.isBlank() || config.model.isBlank()) {
            throw LlmConfigRequiredException()
        }
    }

    private val fixIncompleteToolCallsHook = object : Hooks {
        override suspend fun beforeSerialization(request: SerializationHolder) {
            val history = request.history
            val missing = countMissingToolResults(history)
            if (missing > 0) {
                Logger.i(LOG_TAG, "fixIncompleteToolCalls history=${history.size} missing=$missing")
            }
            val fixed = withMissingToolResultsFilled(history)
            if (fixed != history) {
                request.write(request.snapshot, fixed, "fix_incomplete_tool_calls")
                Logger.i(
                    LOG_TAG,
                    "fixIncompleteToolCalls patched ${fixed.size - history.size} results"
                )
            }
        }
    }

    private fun countMissingToolResults(history: List<Message>): Int {
        val answered =
            history.filterIsInstance<Message.ToolResult>().mapTo(mutableSetOf()) { it.callId }
        var missing = 0
        for (message in history) {
            if (message !is Message.Assistant) continue
            missing += message.message.content
                .filterIsInstance<ContentBlock.ToolCall>()
                .count { it.id !in answered }
        }
        return missing
    }

    private fun withMissingToolResultsFilled(history: List<Message>): List<Message> {
        val answered =
            history.filterIsInstance<Message.ToolResult>().mapTo(mutableSetOf()) { it.callId }
        if (answered.isEmpty() && history.none { it is Message.Assistant }) return history
        val patched = mutableListOf<Message>()
        var changed = false
        for (message in history) {
            patched += message
            if (message !is Message.Assistant) continue
            val missing = message.message.content
                .filterIsInstance<ContentBlock.ToolCall>()
                .filter { it.id !in answered }
            if (missing.isEmpty()) continue
            changed = true
            missing.forEach { call ->
                patched += Message.ToolResult(
                    callId = call.id,
                    toolName = call.name,
                    outcome = ToolCallOutcome.Failure(
                        message = TOOL_RESULT_MISSING,
                        content = TOOL_RESULT_MISSING,
                    ),
                )
            }
        }
        return if (changed) patched else history
    }

    private val killToolResourcesHook = object : Hooks {
        override suspend fun beforeStop(calls: List<ContentBlock.ToolCall>) {
            Logger.i(LOG_TAG, "beforeStop killing tool resources dispatchedCalls=${calls.size}")
            PyRuntime.kill()
            TerminalSessionPool.closeAll()
            SessionRegistry.clear()
        }
    }
}
