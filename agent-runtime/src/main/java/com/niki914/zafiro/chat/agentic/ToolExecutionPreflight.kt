package com.niki914.zafiro.chat.agentic

import com.niki914.xposed.api.util.ContextProvider
import com.niki914.xposed.api.util.LockState
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.settings.RuntimeEnvironment
import kotlinx.coroutines.CancellationException
import java.io.File
import com.niki914.zafiro.settings.model.RuntimeExecutionRule as ExecutionRule

// WHY: preflight checks are regex heuristics; dynamically constructed paths or commands fail at runtime.
class ToolExecutionPreflight(
    private val listExecutionRules: suspend () -> List<ExecutionRule> = {
        RuntimeEnvironment.awaitSettingsGateway().listExecutionRules()
    },
    private val isUnlocked: suspend () -> Boolean = { LockState.isUnlocked() },
    private val agentControlProvider: () -> AgentControl? = { findService() },
    private val permissionsProvider: () -> PermissionManager? = { findService() },
    private val sandboxRootsProvider: () -> Set<String> = ::defaultSandboxRoots,
) {
    private val evaluator = ExecutionPreflightEvaluator(
        listExecutionRules = listExecutionRules,
        isUnlocked = isUnlocked,
        agentControlProvider = agentControlProvider,
    )

    suspend fun evaluate(
        command: String,
        toolName: String,
        identity: String? = null,
    ): PreflightDecision = evaluator.evaluate(
        command = command,
        toolName = toolName,
        identity = identity,
    )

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

    companion object {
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
