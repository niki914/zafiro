package com.niki914.zafiro.chat.agentic

import com.niki914.logging.Logger
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolExecutor
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.chat.LocalTool
import com.niki914.zafiro.chat.ResolvedTools
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolExecutor
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import com.niki914.zafiro.chat.agentic.stream.LocalToolResultClassifier
import com.niki914.zafiro.chat.currentRuntimePlatformHooks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// WHY: execute() never throws; it always returns ToolCallOutcome per OKIA's ToolExecutor contract.
@OptIn(ExperimentalTime::class)
class LocalToolExecutor(
    private val builtinToolExecutor: BuiltinToolExecutor = BuiltinToolExecutor(),
    private val customPyToolRunner: suspend (LocalTool.Py, String) -> String = { tool, args ->
        currentRuntimePlatformHooks().executeCustomPyTool(tool, args)
    },
    private val currentTools: () -> ResolvedTools?,
    private val inlineCustomPyTools: MutableMap<String, LocalTool.Py> = mutableMapOf(),
    private val onCustomPyToolWritten: suspend (LocalTool.Py) -> Unit = {},
    private val tenantId: String = "",
    private val conversationIdProvider: (() -> String?)? = null,
    private val agentControlProvider: (() -> AgentControl?)? = null,
    private val codeModeContextProvider: (() -> CoroutineContext.Element?)? = null,
) : ToolExecutor {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_LocalToolExecutor"
        const val PY_META_TOOLS_NAME = "py_meta_tools"
        const val CUSTOM_PY_TOOL_NAME_PATTERN = """^[a-z][a-z0-9_]{0,63}$"""
    }

    override suspend fun execute(call: ToolCallContext): ToolCallOutcome {
        val control = agentControlProvider?.invoke()
        val convId = conversationIdProvider?.invoke()
        val tenantContext = if (tenantId.isNotBlank() || convId != null || control != null) {
            AgentTenantContext(
                tenantId = tenantId,
                conversationId = convId,
                agentControl = control,
            )
        } else {
            null
        }
        val codeModeContext = codeModeContextProvider?.invoke()
        val combinedContext = listOfNotNull(tenantContext, codeModeContext)
            .fold<CoroutineContext.Element, CoroutineContext?>(null) { acc, element ->
                acc?.plus(element) ?: element
            }
        val raw = if (combinedContext != null) {
            withContext(combinedContext) {
                executeLocal(name = call.name, argumentsJson = call.argumentsJson)
            }
        } else {
            executeLocal(name = call.name, argumentsJson = call.argumentsJson)
        }
        if (call.name == PY_META_TOOLS_NAME) {
            registerInlinePyIfWritten(call, raw)
        }
        return decodeOutcome(raw)
    }

    override fun onInterrupt(call: ToolCallContext): ToolCallOutcome =
        ToolCallOutcome.Interrupted(content = "Tool execution was interrupted by user.")

    private suspend fun executeLocal(name: String, argumentsJson: String): String {
        val startedAtMs = Clock.System.now().toEpochMilliseconds()
        Logger.i(
            LOG_TAG,
            "local tool start name=$name argsLength=${argumentsJson.length}"
        )
        val tools = currentTools()
        val builtinTool = tools
            ?.builtinTools
            .orEmpty()
            .filterIsInstance<LocalTool.Builtin>()
            .firstOrNull { it.name == name }
        if (builtinTool != null) {
            return builtinToolExecutor.execute(
                tool = builtinTool.tool,
                argumentsJson = argumentsJson,
            ).also { result ->
                Logger.i(
                    LOG_TAG,
                    "local tool done name=$name kind=builtin resultLength=${result.length} " +
                            "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
                )
            }
        }

        val customPyTool = tools
            ?.customPyTools
            .orEmpty()
            .filterIsInstance<LocalTool.Py>()
            .firstOrNull { it.name == name }
            ?: inlineCustomPyTools[name]
        if (customPyTool != null) {
            return customPyToolRunner(customPyTool, argumentsJson).also { result ->
                Logger.i(
                    LOG_TAG,
                    "local tool done name=$name kind=py resultLength=${result.length} " +
                            "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
                )
            }
        }

        Logger.w(
            LOG_TAG,
            "local tool not executable name=$name " +
                    "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
        )
        return BuiltinToolResult.failure(
            code = "LOCAL_TOOL_NOT_EXECUTABLE",
            message = "Local tool '$name' is not executable in current runtime.",
            hint = "Check builtin_tool_flags or py_meta_tools configuration.",
        ).toJsonString()
    }

    private fun decodeOutcome(raw: String): ToolCallOutcome {
        val json = try {
            Json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            null
        }
        if (json != null) {
            val failure = LocalToolResultClassifier.failureMessage(raw)
            return if (failure != null) {
                ToolCallOutcome.Failure(message = failure, content = raw)
            } else {
                val images = extractImagesFromResult(json)
                ToolCallOutcome.Success(content = raw, images = images)
            }
        }
        val text = TextToolResultCodec.decode(raw)
        if (text != null) {
            return when (text.status) {
                TextToolResult.Status.Success -> ToolCallOutcome.Success(content = raw)
                TextToolResult.Status.Failure -> ToolCallOutcome.Failure(
                    message = text.message ?: text.code ?: "Tool failed.",
                    content = raw,
                )
            }
        }
        // WHY: unknown non-JSON, non-text-protocol output is treated as success and passed verbatim to the model.
        return ToolCallOutcome.Success(content = raw)
    }

    private fun extractImagesFromResult(json: JsonObject?): List<ContentBlock.Image> {
        if (json == null) return emptyList()
        val imageObj = json["image"] as? JsonObject
            ?: (json["data"] as? JsonObject)?.get("image") as? JsonObject
            ?: return emptyList()
        val path = (imageObj["path"] as? JsonPrimitive)?.contentOrNull
            ?: return emptyList()
        val mimeType =
            (imageObj["mime_type"] as? JsonPrimitive)?.contentOrNull
                ?: "image/jpeg"
        return listOf(ContentBlock.Image(path, mimeType))
    }

    private suspend fun registerInlinePyIfWritten(call: ToolCallContext, raw: String) {
        val result = try {
            Json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            return
        }
        if (result["ok"]?.jsonPrimitive?.booleanOrNull != true) return
        val data = result["data"] as? JsonObject ?: return
        val args = try {
            Json.parseToJsonElement(call.argumentsJson).jsonObject
        } catch (_: Exception) {
            return
        }
        if (args["action"]?.jsonPrimitive?.contentOrNull != "write") return
        val name = data["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (!name.matches(Regex(CUSTOM_PY_TOOL_NAME_PATTERN))) return
        val code = args["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (code.isBlank()) return
        val enabled = data["enabled"]?.jsonPrimitive?.booleanOrNull ?: true
        if (!enabled) {
            inlineCustomPyTools.remove(name)
            return
        }
        val tool = LocalTool.Py(
            name = name,
            description = data["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            code = code,
            inputSchemaJson = data["schema_json"]?.jsonPrimitive?.contentOrNull,
            timeoutMs = data["timeout_ms"]?.jsonPrimitive?.longOrNull ?: 30_000L,
        )
        inlineCustomPyTools[name] = tool
        try {
            onCustomPyToolWritten(tool)
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) throw throwable
            Logger.w(
                LOG_TAG,
                "onCustomPyToolWritten failed name=$name error=${throwable.message}"
            )
        }
    }
}