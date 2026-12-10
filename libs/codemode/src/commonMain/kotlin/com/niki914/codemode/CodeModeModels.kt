package com.niki914.codemode

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class CodeModeToolContext(
    val toolName: String,
    val callId: Int,
)

class CodeModeToolException(
    override val message: String,
    val properties: JsonObject? = null,
    override val cause: Throwable? = null,
) : RuntimeException(message, cause)

data class CodeModeTool(
    val name: String,
    val description: String? = null,
    val inputSchema: JsonElement? = null,
    val outputSchema: JsonElement? = null,
    val namespace: String? = null,
    val spread: Boolean = false,
    val signature: String? = null,
    val execute: suspend (args: JsonElement?, context: CodeModeToolContext) -> JsonElement?,
)

sealed interface CodeModeOutputItem {
    data class Text(
        val text: String,
        val isConsole: Boolean = false,
    ) : CodeModeOutputItem

    data class Image(
        val data: String,
        val mimeType: String,
    ) : CodeModeOutputItem
}

enum class CodeModeCallStatus {
    OK,
    ERROR,
    CANCELLED,
}

data class CodeModeCall(
    val name: String,
    val status: CodeModeCallStatus,
    val durationMs: Long,
)

enum class CodeModeErrorKind {
    SCRIPT,
    TIMEOUT,
    ABORTED,
    SANDBOX,
}

data class CodeModeError(
    val kind: CodeModeErrorKind,
    val message: String,
    val name: String? = null,
    val stack: String? = null,
)

data class CodeModeStoreWrites(
    val set: Map<String, JsonElement> = emptyMap(),
    val delete: List<String> = emptyList(),
)

sealed interface CodeModeResult {
    val output: List<CodeModeOutputItem>
    val calls: List<CodeModeCall>

    data class Success(
        val value: JsonElement?,
        override val output: List<CodeModeOutputItem>,
        override val calls: List<CodeModeCall>,
        val storeWrites: CodeModeStoreWrites,
    ) : CodeModeResult

    data class Failure(
        val error: CodeModeError,
        override val output: List<CodeModeOutputItem>,
        override val calls: List<CodeModeCall>,
    ) : CodeModeResult
}

data class CodeModeSandboxConfig(
    val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    val memoryLimitBytes: Long = DEFAULT_MEMORY_LIMIT_BYTES,
    val maxStackSizeBytes: Long = DEFAULT_MAX_STACK_SIZE_BYTES,
    val maxOutputChars: Int = DEFAULT_MAX_OUTPUT_CHARS,
    val maxOutputItems: Int = DEFAULT_MAX_OUTPUT_ITEMS,
    val maxStoreValueChars: Int = DEFAULT_MAX_STORE_VALUE_CHARS,
    val maxStoreTotalChars: Int = DEFAULT_MAX_STORE_TOTAL_CHARS,
) {
    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 300_000L
        const val DEFAULT_MEMORY_LIMIT_BYTES: Long = 48L * 1024L * 1024L
        const val DEFAULT_MAX_STACK_SIZE_BYTES: Long = 256L * 1024L
        const val DEFAULT_MAX_OUTPUT_CHARS: Int = 16 * 1024 * 1024
        const val DEFAULT_MAX_OUTPUT_ITEMS: Int = 100_000
        const val DEFAULT_MAX_STORE_VALUE_CHARS: Int = 256 * 1024
        const val DEFAULT_MAX_STORE_TOTAL_CHARS: Int = 1024 * 1024
    }
}

data class CodeModeExecuteOptions(
    val timeoutMs: Long? = null,
    val store: Map<String, JsonElement> = emptyMap(),
)
