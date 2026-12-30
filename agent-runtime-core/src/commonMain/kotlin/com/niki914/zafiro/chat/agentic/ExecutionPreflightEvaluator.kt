package com.niki914.zafiro.chat.agentic

import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.settings.RuntimeEnvironment
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode
import com.niki914.zafiro.util.TextPatternMatcher

data class PreflightDecision(
    val allowed: Boolean,
    val code: String = "OK",
    val reason: String = "",
    val matchedRuleId: String? = null,
    val matchedRuleName: String? = null,
    val matchedPattern: String? = null,
    val matchedText: String? = null,
)

// WHY: preflight checks are regex heuristics; dynamically constructed paths or commands fail at runtime.
class ExecutionPreflightEvaluator(
    private val listExecutionRules: suspend () -> List<RuntimeExecutionRule> = {
        RuntimeEnvironment.awaitSettingsGateway().listExecutionRules()
    },
    private val isUnlocked: suspend () -> Boolean = { true },
    private val agentControlProvider: () -> AgentControl? = { findService() }, // githooks:ignore ctor-service-default
) {
    // WHY: root sessions implicitly inject SU_TOKEN as a match candidate so default \bsu\b rules can block root execution.
    suspend fun evaluate(
        command: String,
        toolName: String,
        identity: String? = null,
    ): PreflightDecision {
        val rules = listExecutionRules()
        if (rules.isEmpty()) {
            return PreflightDecision(allowed = true)
        }
        val unlocked = if (rules.any { it.enabledMode == RuntimeExecutionRuleEnabledMode.LOCKED_ONLY }) {
            isUnlocked()
        } else {
            true
        }
        val candidates = command.matchCandidates().let {
            if (identity?.trim()?.lowercase() == ROOT_SESSION_IDENTITY) it + SU_TOKEN else it
        }
        for (rule in rules.filter { it.isActive(unlocked) }) {
            val hit = rule.patterns.asSequence()
                .map(String::trim)
                .filter(String::isNotBlank)
                .firstNotNullOfOrNull { pattern ->
                    val matchedText = candidates.firstNotNullOfOrNull { candidate ->
                        TextPatternMatcher.find(candidate, pattern)
                    }
                    matchedText?.let { pattern to it }
                }
                ?: continue
            val (pattern, matchedText) = hit
            val blocked = PreflightDecision(
                allowed = false,
                code = "RULE_BLOCKED",
                reason = "Command blocked by execution rule '${rule.name}' with pattern '$pattern'.",
                matchedRuleId = rule.id,
                matchedRuleName = rule.name,
                matchedPattern = pattern,
                matchedText = matchedText,
            )
            when (rule.enabledMode) {
                RuntimeExecutionRuleEnabledMode.ALWAYS,
                RuntimeExecutionRuleEnabledMode.LOCKED_ONLY -> return blocked

                RuntimeExecutionRuleEnabledMode.DISABLED -> Unit
                RuntimeExecutionRuleEnabledMode.CONFIRM -> {
                    val agentControl = currentAgentControl() ?: agentControlProvider()
                    val decision = agentControl?.decideApproval(
                        ApprovalRequest.ToolExecution(
                            toolName = toolName,
                            command = command,
                            ruleName = rule.name,
                            matchedPattern = matchedText,
                        )
                    ) ?: ApprovalDecision.Abstain
                    when (decision) {
                        ApprovalDecision.Allow -> continue
                        ApprovalDecision.Deny -> return blocked.copy(
                            code = "CONFIRM_DENIED",
                            reason = "The user denied this operation.",
                        )

                        ApprovalDecision.Abstain -> return blocked.copy(
                            code = "CONFIRM_UNAVAILABLE",
                            reason = "Tool execution requires user confirmation, but this session " +
                                    "cannot request permission from the user. The operation was denied.",
                        )
                    }
                }
            }
        }
        return PreflightDecision(allowed = true)
    }

    private fun String.shellLikeTokens(): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var escaped = false

        fun flush() {
            if (current.isNotEmpty()) {
                tokens += current.toString()
                current.clear()
            }
        }

        for (char in this) {
            when {
                escaped -> {
                    current.append(char)
                    escaped = false
                }

                char == '\\' -> escaped = true
                quote != null -> {
                    if (char == quote) {
                        quote = null
                    } else {
                        current.append(char)
                    }
                }

                char == '\'' || char == '"' -> quote = char
                char.isWhitespace() || char in SHELL_TOKEN_SEPARATORS -> flush()
                else -> current.append(char)
            }
        }
        if (escaped) {
            current.append('\\')
        }
        flush()
        return tokens
    }

    private fun String.matchCandidates(): List<String> {
        val candidates = linkedSetOf<String>()
        collectMatchCandidates(depth = 0, candidates = candidates)
        return candidates.toList()
    }

    private fun String.collectMatchCandidates(depth: Int, candidates: MutableSet<String>) {
        if (depth > MAX_SHELL_PAYLOAD_DEPTH) {
            return
        }
        val tokens = shellLikeTokens()
        val normalizedTokens = tokens
            .map { it.normalizedShellToken() }
            .filter { it.isNotBlank() }
        candidates += this
        candidates += normalizedTokens.joinToString(separator = " ")
        normalizedTokens.nestedShellPayloads().forEach { payload ->
            candidates += payload
            payload.collectMatchCandidates(depth = depth + 1, candidates = candidates)
        }
    }

    private fun String.normalizedShellToken(): String =
        lowercase()
            .trim()
            .trim('"', '\'')

    private fun List<String>.nestedShellPayloads(): List<String> {
        val payloads = mutableListOf<String>()
        for (index in indices) {
            val executable = this[index].executableName()
            val payload = when {
                executable in SHELL_COMMANDS -> shellCommandPayloadAfterC(startIndex = index + 1)
                executable == "eval" -> drop(index + 1).joinToString(" ").takeIf { it.isNotBlank() }
                else -> null
            }
            if (payload != null) {
                payloads += payload
            }
        }
        return payloads
    }

    private fun List<String>.shellCommandPayloadAfterC(startIndex: Int): String? {
        for (index in startIndex until size) {
            val token = this[index]
            if (token == "-c") {
                return getOrNull(index + 1)
            }
            if (!token.startsWith("-")) {
                return null
            }
        }
        return null
    }

    private fun String.executableName(): String = substringAfterLast('/')

    private fun RuntimeExecutionRule.isActive(unlocked: Boolean): Boolean =
        when (enabledMode) {
            RuntimeExecutionRuleEnabledMode.ALWAYS,
            RuntimeExecutionRuleEnabledMode.CONFIRM -> true

            RuntimeExecutionRuleEnabledMode.LOCKED_ONLY -> !unlocked
            RuntimeExecutionRuleEnabledMode.DISABLED -> false
        }

    private companion object {
        const val ROOT_SESSION_IDENTITY = "root"
        const val SU_TOKEN = "su"
        const val MAX_SHELL_PAYLOAD_DEPTH = 8
        val SHELL_TOKEN_SEPARATORS = setOf(';', '&', '|', '`', '$', '(', ')', '<', '>')
        val SHELL_COMMANDS = setOf("sh", "bash", "mksh")
    }
}
