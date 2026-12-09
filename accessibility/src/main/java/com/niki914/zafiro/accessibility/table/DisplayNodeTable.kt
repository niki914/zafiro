package com.niki914.zafiro.accessibility.table

import com.niki914.zafiro.api.screen.NodeInfo
import com.niki914.zafiro.api.screen.NodeTable
import com.niki914.zafiro.api.screen.SemanticToken
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

class DisplayNodeTable : NodeTable {
    private val rng = SecureRandom()
    private val nodeCache = ConcurrentHashMap<Int, NodeInfo>()

    @Volatile
    override var version: String = ""
        private set

    fun mintVersion(): String {
        val bytes = ByteArray(6)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun remember(version: String, nodes: List<NodeInfo>): String {
        nodeCache.clear()
        nodes.forEach { node ->
            nodeCache[node.index] = node
        }
        this.version = version
        return version
    }

    override fun remember(nodes: List<NodeInfo>): String {
        return remember(mintVersion(), nodes)
    }

    override fun resolve(token: SemanticToken): NodeInfo? {
        if (token.version != version) return null
        return nodeCache[token.index]
    }

    fun clear() {
        nodeCache.clear()
        version = ""
    }

    val nodeCount: Int get() = nodeCache.size

    fun allNodes(): List<NodeInfo> = nodeCache.values.sortedBy { it.index }
}
