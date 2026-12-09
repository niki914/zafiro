package com.niki914.okia.tooling

import java.lang.Long
import kotlin.Int
import kotlin.String

// WHY: providers enforce ^[a-zA-Z0-9_-]{1,64}$ on function names, so MCP/local names are sanitized, truncated, and FNV-1a disambiguated.
object ToolWireName {

    const val MAX_LENGTH = 64

    private const val MCP_PREFIX = "mcp__"
    private const val SEP = "__"
    private const val HASH_HEX_LENGTH = 12
    private const val HASH_SUFFIX_LENGTH = HASH_HEX_LENGTH + 1
    private const val MAX_SERVER_SEGMENT = 32

    fun forLocal(name: String): String = truncate(sanitizeSegment(name, "tool"), MAX_LENGTH)

    fun forMcp(serverName: String, toolName: String): String {
        val server = truncate(sanitizeSegment(serverName, "s"), MAX_SERVER_SEGMENT)
        val toolBudget = MAX_LENGTH - MCP_PREFIX.length - SEP.length - server.length
        val tool = truncate(sanitizeSegment(toolName, "t"), toolBudget)
        return MCP_PREFIX + server + SEP + tool
    }

    fun disambiguate(base: String, rawIdentity: String, used: Set<String>): String {
        if (base.length <= MAX_LENGTH && base !in used) return base
        var attempt = 0
        while (true) {
            val identity = if (attempt == 0) rawIdentity else "$rawIdentity\u0000$attempt"
            val suffix = "_" + fnvHex(identity).takeLast(HASH_HEX_LENGTH)
            val budget = MAX_LENGTH - HASH_SUFFIX_LENGTH
            val candidate = truncate(base, budget) + suffix
            if (candidate !in used) return candidate
            attempt++
        }
    }

    private fun sanitizeSegment(name: String, prefix: String = "s"): String {
        if (name.isEmpty()) return "${prefix}_empty"
        val raw = buildString(name.length) {
            for (c in name) {
                append(
                    if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_') c
                    else '_'
                )
            }
        }
        val clean = raw.replace(Regex("_+"), "_").trim('_')
        return if (clean.any { it.isLetterOrDigit() }) {
            clean
        } else {
            "${prefix}_${fnvHex(name).take(8)}"
        }
    }

    private fun truncate(value: String, maxLen: Int): String =
        if (value.length <= maxLen) value else value.take(maxLen)

    // WHY: FNV-1a 64-bit hash for deterministic disambiguation suffixes; not cryptographic.
    private fun fnvHex(input: String): String {
        var hash = -3750763034362895579L
        for (b in input.encodeToByteArray()) {
            hash = hash xor (b.toLong() and 0xffL)
            hash = hash * 1099511628211L
        }
        return Long.toHexString(hash)
    }
}
