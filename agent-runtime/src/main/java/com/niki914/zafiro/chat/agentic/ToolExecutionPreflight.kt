package com.niki914.zafiro.chat.agentic

import com.niki914.xposed.api.util.ContextProvider
import com.niki914.xposed.api.util.LockState
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.service.requireService
import com.niki914.zafiro.settings.RuntimeEnvironment
import com.niki914.zafiro.util.TextPatternMatcher
import kotlinx.coroutines.CancellationException
import java.io.File
import com.niki914.zafiro.settings.model.RuntimeExecutionRule as ExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode as ExecutionRuleEnabledMode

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
class ToolExecutionPreflight(
    private val listExecutionRules: suspend () -> List<ExecutionRule> = {
        RuntimeEnvironment.awaitSettingsGateway().listExecutionRules()
    },
    private val isUnlocked: suspend () -> Boolean = { LockState.isUnlocked() },
    private val agentControlProvider: () -> AgentControl? = {
        runCatching { requireService<AgentControl>() }.getOrNull()
    },
    private val permissionsProvider: () -> PermissionManager? = {
        runCatching { requireService<PermissionManager>() }.getOrNull()
    },
    private val sandboxRootsProvider: () -> Set<String> = ::defaultSandboxRoots,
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
        val unlocked = if (rules.any { it.enabledMode == ExecutionRuleEnabledMode.LOCKED_ONLY }) {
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
                .filter(String::isNotBlank).firstNotNullOfOrNull { pattern ->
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
                ExecutionRuleEnabledMode.ALWAYS, ExecutionRuleEnabledMode.LOCKED_ONLY -> return blocked
                ExecutionRuleEnabledMode.DISABLED -> {}
                ExecutionRuleEnabledMode.CONFIRM -> {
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

    // WHY: best-effort storage permission prompt for external paths; failures or denials still let execution proceed.
    suspend fun ensurePathAccess(text: String) {
        if (extractExternalPathIntents(text, sandboxRootsProvider()).isEmpty()) return
        val permissions = permissionsProvider() ?: return
        if (permissions.status(Permission.STORAGE) == PermissionState.GRANTED) return
        try {
            permissions.request(Permission.STORAGE)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    internal fun extractExternalPathIntents(text: String, sandboxRoots: Set<String>): Set<String> =
        ABSOLUTE_PATH.findAll(text)
            .map { it.value.trimEnd('.', '/') }
            .filter { path -> WATCHED_PREFIXES.any { prefix -> isSegmentPrefix(path, prefix) } }
            .filter { path -> sandboxRoots.none { root -> isSegmentPrefix(path, root) } }
            .toSet()

    // WHY: requires a path segment boundary so /data/data/pkg.x does not match /data/data/pkg.
    private fun isSegmentPrefix(path: String, root: String): Boolean =
        path == root || path.startsWith("$root/")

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

    private fun String.normalizedShellToken(): String {
        return lowercase()
            .trim()
            .trim('"', '\'')
    }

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

    private fun String.executableName(): String {
        return substringAfterLast('/')
    }

    private fun ExecutionRule.isActive(unlocked: Boolean): Boolean {
        return when (enabledMode) {
            ExecutionRuleEnabledMode.ALWAYS, ExecutionRuleEnabledMode.CONFIRM -> true
            ExecutionRuleEnabledMode.LOCKED_ONLY -> !unlocked
            ExecutionRuleEnabledMode.DISABLED -> false
        }
    }

    companion object {
        private const val ROOT_SESSION_IDENTITY = "root"
        private const val SU_TOKEN = "su"

        private const val MAX_SHELL_PAYLOAD_DEPTH = 8
        private val SHELL_TOKEN_SEPARATORS = setOf(';', '&', '|', '`', '$', '(', ')', '<', '>')
        private val SHELL_COMMANDS = setOf("sh", "bash", "mksh")

        // WHY: includes /data despite all-files permission scope because a false positive only triggers a silent status check.
        internal val WATCHED_PREFIXES = listOf("/sdcard", "/storage", "/mnt", "/data")

        // WHY: lookbehind excludes URLs, relative segments, and escaped slashes while matching standalone absolute paths.
        private val ABSOLUTE_PATH =
            Regex("""(?<![\w.:/])/[A-Za-z0-9_.\-]+(?:/[A-Za-z0-9_.\-]+)*/?""")

        // WHY: includes /data/data and /data/user/0 aliases alongside context dirs so private storage aliases are excluded.
        private fun defaultSandboxRoots(): Set<String> {
            val context = ContextProvider.awaitIfAvailable() ?: return emptySet()
            return setOf(
                context.filesDir,
                context.cacheDir,
                context.noBackupFilesDir,
                File("/data/data/${context.packageName}"),
                File("/data/user/0/${context.packageName}"),
            ).map { it.absolutePath }.toSet()
        }
    }
}
