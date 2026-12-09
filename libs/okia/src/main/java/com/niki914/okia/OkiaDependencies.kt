package com.niki914.okia

import com.niki914.okia.loop.AgentLoop
import com.niki914.okia.mcp.McpClient
import com.niki914.okia.protocol.ProtocolCompatMapper

interface OkiaDependencies {

    val agentLoop: AgentLoop

    val protocolMapper: ProtocolCompatMapper

    val mcpClient: McpClient
}
