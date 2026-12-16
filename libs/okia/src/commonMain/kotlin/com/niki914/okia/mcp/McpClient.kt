package com.niki914.okia.mcp

interface McpClient {

    suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool>

    // WHY: McpCallResult.isError distinguishes MCP tool-level errors (JSON-RPC result with isError=true) from transport failures; inputSchemaJson drives SEP-2243 x-mcp-header mapping.
    suspend fun callTool(
        server: McpServer,
        toolName: String,
        argumentsJson: String,
        inputSchemaJson: String? = null
    ): McpCallResult
}

data class McpCallResult(
    val isError: Boolean,
    val content: List<McpContentBlock>
)

sealed interface McpContentBlock {

    data class Text(val text: String) : McpContentBlock

    // WHY: data is base64-encoded; host materializes it to a file path.
    data class Image(val data: String, val mimeType: String) : McpContentBlock
}

data class McpDiscoveredTool(
    val name: String,
    val description: String?,
    val inputSchemaJson: String?
)
