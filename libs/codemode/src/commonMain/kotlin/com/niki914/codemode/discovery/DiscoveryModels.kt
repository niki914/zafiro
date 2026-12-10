package com.niki914.codemode.discovery

import com.niki914.codemode.CodeModeTool
import kotlinx.serialization.json.JsonElement

data class DiscoveryTool(
    val name: String,
    val description: String? = null,
    val inputSchema: JsonElement? = null,
    val outputSchema: JsonElement? = null,
    val namespace: String? = null,
)

data class DiscoveryNamespace(
    val name: String,
    val description: String? = null,
    val instructions: String? = null,
    val aliases: List<String> = emptyList(),
)

data class DiscoveryCatalog(
    val tools: List<DiscoveryTool>,
    val namespaces: List<DiscoveryNamespace> = emptyList(),
)

enum class DiscoveryGlobal(val jsName: String) {
    API("api"),
    SEARCH_TOOLS("searchTools"),
    DESCRIBE_TOOL("describeTool"),
    DESCRIBE_NAMESPACE("describeNamespace"),
}

fun CodeModeTool.toDiscoveryTool(): DiscoveryTool = DiscoveryTool(
    name = name,
    description = description,
    inputSchema = inputSchema,
    outputSchema = outputSchema,
    namespace = namespace,
)
