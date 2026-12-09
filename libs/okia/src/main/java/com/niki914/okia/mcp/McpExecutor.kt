package com.niki914.okia.mcp

import com.niki914.okia.ImageSaver
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolExecutor
import com.niki914.okia.tooling.ToolKind
import kotlinx.coroutines.CancellationException

class McpExecutor(
    private val client: McpClient,
    private val servers: (serverName: String) -> McpServer?,
    private val imageSaver: ImageSaver? = null
) : ToolExecutor {

    override suspend fun execute(call: ToolCallContext): ToolCallOutcome {
        return try {
            val serverName = (call.descriptor.kind as? ToolKind.Mcp)?.serverName
                ?: return ToolCallOutcome.Failure("not an MCP tool: ${call.name}", content = "not an MCP tool: ${call.name}")
            val toolName = call.descriptor.name
            val server = servers(serverName)
                ?: return ToolCallOutcome.Failure("MCP server not found: $serverName", content = "MCP server not found: $serverName")
            val result = client.callTool(
                server = server,
                toolName = toolName,
                argumentsJson = call.argumentsJson,
                inputSchemaJson = call.descriptor.inputSchemaJson
            )
            val textContent = StringBuilder()
            val images = mutableListOf<ContentBlock.Image>()
            val saveFailures = mutableListOf<String>()
            for (block in result.content) {
                when (block) {
                    is McpContentBlock.Text -> {
                        if (textContent.isNotEmpty()) textContent.append("\n")
                        textContent.append(block.text)
                    }

                    is McpContentBlock.Image -> {
                        val saver = imageSaver
                        if (saver == null) {
                            // WHY: silently drop images when host did not provide an ImageSaver.
                        } else {
                            val path = saver.save(block.data)
                            if (path != null) {
                                images += ContentBlock.Image(path, block.mimeType)
                            } else {
                                // WHY: surface image save failure in text content instead of failing the entire tool call.
                                saveFailures += "[image omitted: save failed (${block.mimeType})]"
                            }
                        }
                    }
                }
            }
            if (result.isError) {
                ToolCallOutcome.Failure(
                    "tool returned isError=true",
                    content = textContent.toString().ifEmpty { null })
            } else {
                ToolCallOutcome.Success(
                    content = (listOf(textContent.toString()) + saveFailures)
                        .filter { it.isNotEmpty() }
                        .joinToString("\n"),
                    images = images
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: McpProtocolException) {
            val errorMsg = e.message ?: "MCP tool call failed"
            ToolCallOutcome.Failure(message = errorMsg, content = errorMsg)
        } catch (e: Exception) { // githooks:ignore bare-catch
            // WHY: ToolExecutor contract converts non-cancellation exceptions into Failure outcomes.
            val errorMsg = "MCP tool call failed: ${e.message}"
            ToolCallOutcome.Failure(message = errorMsg, content = errorMsg)
        }
    }

    // WHY: HTTP request may have already executed remotely, so onInterrupt returns Unknown to prevent unsafe retries.
    override fun onInterrupt(call: ToolCallContext): ToolCallOutcome =
        ToolCallOutcome.Unknown("MCP call may have executed remotely (request already dispatched)")
}