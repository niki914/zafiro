package com.niki914.zafiro.chat.agentic.device

import android.content.Intent
import android.net.Uri
import com.niki914.logging.Logger
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.zafiro.api.screen.ShowResult
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryIgnore
import com.niki914.zafiro.chat.agentic.shell.TerminalCommandOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool

object UriOpener {
    private const val LOG_TAG = "niki914_zafiro_UriOpener"
    private const val OPEN_TIMEOUT_MS = 10_000L

    suspend fun open(uri: String): ShowResult {
        if (uri.isBlank()) {
            return ShowResult.Failed("MISSING_REQUIRED_FIELD")
        }
        val parsed = Uri.parse(uri)
        if (parsed.scheme.isNullOrBlank()) {
            return ShowResult.Failed("INVALID_URI")
        }
        // 优先用 `am start -W` 打开：它会等到目标 Activity 真正成为前台再返回，
        // 避免紧随其后的 screen_operation read 抢在窗口切换前读到 Zafiro 自己。
        if (openViaAmStart(uri)) {
            return ShowResult.Shown("URI opened.")
        }
        return runCatchingCancellable {
            val context = ContextProvider.await().applicationContext
            val intent = Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            ShowResult.Shown("URI opened.")
        }.getOrElse {
            ShowResult.Failed("URI_OPEN_FAILED")
        }
    }

    private suspend fun openViaAmStart(uri: String): Boolean {
        // 对 shell 转义：单引号内把 ' 变成 '\''。
        val escaped = uri.replace("'", "'\\''")
        val command = "am start -W -a android.intent.action.VIEW -d '$escaped'"
        for (identity in listOf("root", "shizuku")) {
            val outcome = runCatchingCancellable {
                TerminalSessionPool.openAndExecute(
                    identity = identity,
                    cwd = null,
                    command = command,
                    timeoutMs = OPEN_TIMEOUT_MS,
                )
            }.getOrElse { e ->
                Logger.w(LOG_TAG, "am start uri exception identity=$identity: ${e.message}")
                null
            }
            val session = (outcome as? TerminalCommandOutcome.Success)?.session
                ?: (outcome as? TerminalCommandOutcome.Timeout)?.session
            if (session != null) tryIgnore { TerminalSessionPool.close(session) }
            if (outcome is TerminalCommandOutcome.Success && outcome.result.exitCode == 0) {
                val output = outcome.result.stdout.toByteArray().decodeToString() +
                    outcome.result.stderr.toByteArray().decodeToString()
                val hasError = output.contains("Error:", ignoreCase = true) ||
                    output.contains("Permission Denial", ignoreCase = true) ||
                    output.contains("SecurityException", ignoreCase = true)
                if (!hasError) {
                    Logger.d(LOG_TAG, "open uri succeeded via identity=$identity")
                    return true
                }
                Logger.w(LOG_TAG, "am start uri identity=$identity reported error: $output")
            }
        }
        return false
    }
}
