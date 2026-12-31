package com.niki914.zafiro.chat

import com.niki914.logging.Logger
import com.niki914.okia.Okia
import com.niki914.okia.mcp.McpDiscoveryState
import com.niki914.okia.mcp.McpServerDiscoverySnapshot
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.text.FilesBlock
import com.niki914.zafiro.api.text.TurnTextComposer
import kotlin.concurrent.Volatile

internal class TurnPrefixComposer {
    private companion object {
        const val LOG_TAG = "niki914_zafiro_TurnPrefixComposer"
    }

    @Volatile
    private var mcpNoticeSignature: String? = null

    @Volatile
    private var codemodeNamespaceSignature: String? = null

    fun reset() {
        mcpNoticeSignature = null
        codemodeNamespaceSignature = null
    }

    // WHY: deduplicates injected MCP status notices by state signature so identical loading/failed states are not repeated every turn.
    suspend fun mcpNotice(session: Okia?): String? {
        val okia = session ?: return null
        val servers = okia.getMcpDiscoverySnapshot().servers.values.filter { it.enabled }
        Logger.i(
            LOG_TAG,
            "mcp discovery " + servers.sortedBy { it.serverName }
                .joinToString(" ") { "${it.serverName}=${it.state}" },
        )
        val loading = servers.filter {
            it.state == McpDiscoveryState.Discovering || it.state == McpDiscoveryState.Idle
        }.sortedBy { it.serverName }
        val failed = servers.filter {
            it.state == McpDiscoveryState.Failed
        }.sortedBy { it.serverName }
        if (loading.isEmpty() && failed.isEmpty()) {
            mcpNoticeSignature = null
            return null
        }
        val signature = "L:" + loading.joinToString(",") { it.serverName } +
                "|F:" + failed.joinToString(",") { "${it.serverName}:${it.errorMessage.orEmpty()}" }
        if (signature == mcpNoticeSignature) return null
        mcpNoticeSignature = signature
        return buildMcpNotice(loading = loading, failed = failed)
    }

    // WHY: deduplicates injected codemode namespace hints by signature so they are sent on cold start/new session/config changes without polluting every turn.
    fun codemodeNamespaceNotice(
        codeModeEnabled: Boolean,
        tools: ResolvedTools,
    ): String? {
        if (!codeModeEnabled) {
            codemodeNamespaceSignature = null
            return null
        }
        val namespaces = buildList {
            tools.mcpServers
                .filter { it.enabled }
                .map { "mcp__${it.name}" }
                .distinct()
                .sorted()
                .forEach { add(it) }
            if (tools.customPyTools.isNotEmpty()) {
                add("custom_py")
            }
        }
        if (namespaces.isEmpty()) {
            codemodeNamespaceSignature = null
            return null
        }
        val signature = namespaces.joinToString(",")
        if (signature == codemodeNamespaceSignature) return null
        codemodeNamespaceSignature = signature
        return "[Note: Available codemode namespaces: ${namespaces.joinToString(", ")} " +
            "(call `api(\"<namespace>\")` inside codemode to discover tools)]"
    }

    fun buildInjectionPrefixes(
        files: List<FileRef>,
        mcpNotice: String?,
        notifications: List<String>,
        codemodeNotice: String? = null,
    ): String? {
        val noticeBody = (listOfNotNull(mcpNotice, codemodeNotice) + notifications)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        val notificationsBlock = noticeBody.takeIf { it.isNotEmpty() }
            ?.let { TurnTextComposer.wrapBlock("notifications", it) }
        val prefixes = listOfNotNull(FilesBlock.block(files), notificationsBlock)
        return prefixes.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    fun buildMcpNotice(
        loading: List<McpServerDiscoverySnapshot> = emptyList(),
        failed: List<McpServerDiscoverySnapshot> = emptyList(),
    ): String {
        if (loading.isEmpty() && failed.isEmpty()) return ""
        return buildString {
            append("[Note: MCP status snapshot when this message was sent")
            if (loading.isNotEmpty()) {
                append(". Some tools may not be ready at this moment")
            }
            appendLine(":")
            if (loading.isNotEmpty()) {
                appendLine("- Loading: " + loading.joinToString(", ") { it.serverName })
            }
            failed.forEach { server ->
                val reason =
                    server.errorMessage?.lineSequence()?.firstOrNull()?.trim()?.take(120)?.ifEmpty { null }
                        ?: "unknown error"
                appendLine("- Failed: ${server.serverName} ($reason)")
            }
        }.trimEnd() + "]"
    }
}
