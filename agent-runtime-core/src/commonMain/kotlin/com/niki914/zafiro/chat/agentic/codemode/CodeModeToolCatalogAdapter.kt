package com.niki914.zafiro.chat.agentic.codemode

import com.niki914.codemode.CodeModeTool
import com.niki914.codemode.discovery.DiscoveryCatalog
import com.niki914.codemode.discovery.DiscoveryNamespace
import com.niki914.codemode.discovery.toDiscoveryTool
import com.niki914.okia.tooling.ToolExposure
import com.niki914.okia.tooling.ToolKind
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.chat.agentic.AgentTenantContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

internal data class CodeModeCatalogBundle(
    val tools: List<CodeModeTool>,
    val catalog: DiscoveryCatalog,
)

internal object CodeModeToolCatalogAdapter {

    private const val NAMESPACE_BUILTIN = "builtin"
    private const val NAMESPACE_CUSTOM_PY = "custom_py"

    // WHY: write/edit/execute_js are direct tools excluded from codemode discovery so scripts cannot bypass direct-tool visibility or preflight.
    private val CODEMODE_EXCLUDED_LOCAL_NAMES = setOf("codemode", "write", "edit", "execute_js")

    fun build(
        toolRegistry: ToolRegistry,
        isCustomPyTool: (String) -> Boolean,
        tenantContext: AgentTenantContext?,
    ): CodeModeCatalogBundle {
        val registeredTools = toolRegistry.snapshot()
            .filter {
                it.descriptor.exposure != ToolExposure.ModelOnly &&
                    !(it.descriptor.kind is ToolKind.Local && it.descriptor.name in CODEMODE_EXCLUDED_LOCAL_NAMES)
            }

        val mcpServers = linkedSetOf<String>()
        var hasBuiltin = false
        var hasCustomPy = false

        val codeModeTools = registeredTools.map { registered ->
            val descriptor = registered.descriptor
            val namespace = when (val kind = descriptor.kind) {
                is ToolKind.Mcp -> {
                    val ns = "mcp__${kind.serverName}"
                    mcpServers.add(kind.serverName)
                    ns
                }

                ToolKind.Local -> {
                    if (isCustomPyTool(descriptor.name)) {
                        hasCustomPy = true
                        NAMESPACE_CUSTOM_PY
                    } else {
                        hasBuiltin = true
                        NAMESPACE_BUILTIN
                    }
                }
            }
            val toolName = when (descriptor.kind) {
                is ToolKind.Mcp -> descriptor.wireName
                ToolKind.Local -> descriptor.name
            }
            CodeModeTool(
                name = toolName,
                description = descriptor.description,
                inputSchema = parseSchema(descriptor.inputSchemaJson),
                namespace = namespace,
                execute = { args, callContext ->
                    CodeModeToolBridge.invoke(
                        registered = registered,
                        args = args,
                        callContext = callContext,
                        tenantContext = tenantContext,
                    )
                },
            )
        }

        val namespaces = buildList {
            if (hasBuiltin) {
                add(
                    DiscoveryNamespace(
                        name = NAMESPACE_BUILTIN,
                        description = "Built-in Zafiro tools",
                        instructions = "Call tools directly as tools.<name>(args); there is no tools.builtin namespace object.",
                    )
                )
            }
            if (hasCustomPy) {
                add(
                    DiscoveryNamespace(
                        name = NAMESPACE_CUSTOM_PY,
                        description = "User-defined custom Python tools",
                        instructions = "Call tools directly as tools.<name>(args); there is no tools.custom_py namespace object.",
                    )
                )
            }
            mcpServers.sorted().forEach { serverName ->
                add(
                    DiscoveryNamespace(
                        name = "mcp__$serverName",
                        description = "MCP server '$serverName' tools",
                        aliases = listOf(serverName),
                    )
                )
            }
        }

        val catalog = DiscoveryCatalog(
            tools = codeModeTools.map { it.toDiscoveryTool() },
            namespaces = namespaces,
        )
        return CodeModeCatalogBundle(tools = codeModeTools, catalog = catalog)
    }

    private fun parseSchema(schemaJson: String?): JsonElement? {
        val raw = schemaJson?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatchingCancellable { Json.parseToJsonElement(raw) }.getOrNull()
    }
}
