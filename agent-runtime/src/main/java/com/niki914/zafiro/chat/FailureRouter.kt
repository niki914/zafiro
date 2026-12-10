package com.niki914.zafiro.chat

import com.niki914.logging.Logger
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.zafiro.settings.RuntimeEnvironment
import kotlinx.coroutines.CancellationException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 失败分流：把一次失败判为「模型可控」（工具误用、参数错、思路错）还是
 * 「模型不可控」（上游 provider、缺依赖、权限、环境），并落到正确的去处：
 *
 * - 可控 → 追加一条「预防」到 Zafiro memory（每回合注入，模型本轮即可见），
 *   并提示模型把同样的 guard 记到 baton（会话级失败台账，模型按需读取）。
 * - 不可控 → 写入本会话的错误文件 `files/error_logs/session-<id>.log`，
 *   不写 memory / baton（模型没做错，不该污染学习台账）。
 *
 * 设计取舍：分流由 App 确定性地做（不交给模型），避免模型把所有错误都塞进 memory
 * 造成提示词膨胀；实际的 baton 写入仍由模型经 MCP 工具完成（已验证可用）。
 */
internal class FailureRouter(
    private val appendMemory: suspend (String) -> Unit = { line ->
        RuntimeEnvironment.awaitSettingsGateway().addMemory(line)
    },
    private val errorLogDir: () -> File? = {
        ContextProvider.awaitIfAvailable()?.let { File(it.filesDir, "error_logs") }
    },
) {

    enum class Kind { IN_CONTROL, EXTERNAL }

    /**
     * 对一次工具失败分流。
     *
     * @param toolName 失败的工具体名
     * @param message 失败简述（来自 ToolCallOutcome.Failure）
     * @param conversationId 当前会话 id（用于错误文件名）
     */
    suspend fun onToolFailure(toolName: String?, message: String, conversationId: String?) {
        val kind = classifyToolFailure(message)
        route(
            kind = kind,
            summary = buildToolSummary(toolName, message),
            conversationId = conversationId,
        )
    }

    /** 对一次回合级（流）错误分流。 */
    suspend fun onTurnError(
        code: LlmErrorCode?,
        message: String?,
        conversationId: String?,
    ) {
        val kind = classifyTurnError(code)
        route(
            kind = kind,
            summary = buildTurnSummary(code, message),
            conversationId = conversationId,
        )
    }

    /**
     * 工具失败分类。明确属于「模型可控」的信号：参数/schema 错误、未知工具、
     * 用法错误。其余（超时、权限、缺文件、网络、依赖缺失）都按不可控处理，
     * 因为模型无法通过改自己的行为修好它们。
     */
    fun classifyToolFailure(message: String): Kind {
        val m = message.lowercase(Locale.ROOT)
        val inControl = listOf(
            "invalid argument", "invalid schema", "missing required", "unknown tool",
            "tool not found", "no such tool", "invalid json", "expected ", "unexpected keyword",
            "unsupported parameter", "argument", "schema validation", "bad request payload",
        )
        return if (inControl.any { it in m }) Kind.IN_CONTROL else Kind.EXTERNAL
    }

    /**
     * 回合错误分类。provider/网络/解析/额度/上下文溢出 = 外部；复读/钩子失败
     * = 模型侧（可通过提示/行为修正）。
     */
    fun classifyTurnError(code: LlmErrorCode?): Kind = when (code) {
        LlmErrorCode.Repetition, LlmErrorCode.HookFailed, LlmErrorCode.IdleTimeout -> Kind.IN_CONTROL
        LlmErrorCode.Auth, LlmErrorCode.Quota, LlmErrorCode.RateLimit, LlmErrorCode.Overloaded,
        LlmErrorCode.Transport, LlmErrorCode.Parse,
        LlmErrorCode.RetryExhausted, LlmErrorCode.ToolExecutionFailed,
        LlmErrorCode.ConfigRequired, LlmErrorCode.TurnConflict, LlmErrorCode.OutputTruncated,
        null,
        -> Kind.EXTERNAL
    }

    private suspend fun route(kind: Kind, summary: String, conversationId: String?) {
        when (kind) {
            Kind.IN_CONTROL -> {
                // 记忆条目写成「预防」而非叙述，简短、稳定、可复用
                val memoryLine = "Pitfall: $summary"
                runCatchingCancellableSuspend { appendMemory(memoryLine) }
                    .onFailure { Logger.w(LOG_TAG, "route memory failed: ${it.message}") }
            }
            Kind.EXTERNAL -> {
                appendSessionError(summary, conversationId)
            }
        }
    }

    private fun appendSessionError(summary: String, conversationId: String?) {
        val dir = errorLogDir() ?: return
        try {
            if (!dir.exists()) dir.mkdirs()
            val safeId = (conversationId ?: "unknown").replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = File(dir, "session-$safeId.log")
            val ts = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).format(Date())
            file.appendText("[$ts] $summary\n", Charsets.UTF_8)
        } catch (e: java.io.IOException) {
            Logger.w(LOG_TAG, "write session error log failed: ${e.message}")
        }
    }

    private fun buildToolSummary(toolName: String?, message: String): String {
        val name = toolName?.takeIf { it.isNotBlank() } ?: "tool"
        return "$name failed: ${message.trim().take(300)}"
    }

    private fun buildTurnSummary(code: LlmErrorCode?, message: String?): String {
        val c = code?.name ?: "unknown"
        val msg = message?.trim()?.take(300) ?: "no message"
        return "turn error ($c): $msg"
    }

    private companion object {
        const val LOG_TAG = "niki914_zafiro_FailureRouter"

        suspend fun <T> runCatchingCancellableSuspend(block: suspend () -> T): Result<T> = try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // githooks:ignore bare-catch
            Result.failure(e)
        }
    }
}
