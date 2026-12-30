package com.niki914.zafiro.chat.agentic.codemode

import com.niki914.codemode.CodeModeExecuteOptions
import com.niki914.codemode.CodeModeResult
import com.niki914.codemode.CodeModeSandbox
import com.niki914.codemode.CodeModeSandboxConfig
import com.niki914.codemode.CodeModeSourceError
import com.niki914.codemode.discovery.DiscoveryEngine
import com.niki914.codemode.parseCodemodeSource
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.zafiro.chat.agentic.AgentTenantContext
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

typealias CodeModeOutputExporter = (content: String) -> String?

class CodeModeRuntime(
    private val sandboxConfig: CodeModeSandboxConfig = CodeModeSandboxConfig(),
) {
    private val stateMutex = Mutex()
    private val store = linkedMapOf<String, JsonElement>()
    private val activeSandboxes = linkedSetOf<CodeModeSandbox>()

    suspend fun execute(
        rawSource: String,
        toolRegistry: ToolRegistry,
        isCustomPyTool: (String) -> Boolean,
        outputExporter: CodeModeOutputExporter? = null,
    ): TextToolResult {
        val parsed = try {
            parseCodemodeSource(rawSource)
        } catch (e: CodeModeSourceError) {
            return TextToolResult.failure(
                code = "INVALID_SOURCE",
                message = e.message ?: "Invalid codemode JavaScript source.",
            )
        }

        val tenantContext = currentCoroutineContext()[AgentTenantContext]
        val bundle = CodeModeToolCatalogAdapter.build(
            toolRegistry = toolRegistry,
            isCustomPyTool = isCustomPyTool,
            tenantContext = tenantContext,
        )
        val globals = DiscoveryEngine.asDiscoveryGlobals(bundle.catalog)
        val sandbox = CodeModeSandbox(
            tools = bundle.tools,
            globals = globals,
            config = sandboxConfig,
        )
        val storeSnapshot = stateMutex.withLock {
            activeSandboxes.add(sandbox)
            store.toMap()
        }

        val result = try {
            sandbox.execute(
                code = parsed.code,
                options = CodeModeExecuteOptions(
                    timeoutMs = parsed.options.timeoutMs?.toLong(),
                    store = storeSnapshot,
                ),
            )
        } finally {
            withContext(NonCancellable) {
                stateMutex.withLock {
                    activeSandboxes.remove(sandbox)
                }
                sandbox.close()
            }
        }

        if (result is CodeModeResult.Success) {
            stateMutex.withLock {
                for (key in result.storeWrites.delete) {
                    store.remove(key)
                }
                for ((key, value) in result.storeWrites.set) {
                    store[key] = value
                }
            }
        }

        return CodeModeResultFormatter.format(
            result = result,
            maxOutputTokens = parsed.options.maxOutputTokens,
            outputExporter = outputExporter,
        )
    }

    suspend fun abortActive() {
        val sandboxes = stateMutex.withLock { activeSandboxes.toList() }
        for (sandbox in sandboxes) {
            sandbox.close()
        }
    }

    suspend fun reset() {
        val sandboxes = stateMutex.withLock {
            store.clear()
            activeSandboxes.toList()
        }
        for (sandbox in sandboxes) {
            sandbox.close()
        }
    }
}
