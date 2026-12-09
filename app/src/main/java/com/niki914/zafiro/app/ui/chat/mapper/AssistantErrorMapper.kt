package com.niki914.zafiro.app.ui.chat.mapper

import com.niki914.zafiro.app.R
import com.niki914.zafiro.chat.LlmErrorCode

internal data class AssistantErrorUi(
    val titleRes: Int,
    val bodyRes: Int? = null,
    val body: String? = null,
)

internal fun toAssistantErrorUi(
    message: String?,
    code: LlmErrorCode?,
    attempts: Int? = null,
): AssistantErrorUi {
    return when (code) {
        LlmErrorCode.ConfigRequired -> AssistantErrorUi(
            titleRes = R.string.ui_home_error_config_required_title,
            bodyRes = R.string.ui_home_error_config_required_body,
        )

        LlmErrorCode.RetryExhausted if attempts != null -> AssistantErrorUi(
            titleRes = R.string.ui_home_error_retry_exhausted_title,
            bodyRes = if (message.isNullOrBlank()) R.string.ui_home_error_retry_body else null,
            body = message?.trim()?.ifEmpty { null },
        )

        // WHY: Parse covers 4xx client/provider errors (e.g. invalid model name) so it routes to network/server error UI rather than internal error.
        LlmErrorCode.Auth, LlmErrorCode.Quota, LlmErrorCode.RateLimit,
        LlmErrorCode.Overloaded, LlmErrorCode.Transport, LlmErrorCode.Parse,
        LlmErrorCode.RetryExhausted,
            -> AssistantErrorUi(
            titleRes = R.string.ui_home_error_network_title,
            bodyRes = if (message.isNullOrBlank()) R.string.ui_home_error_retry_body else null,
            body = message?.trim()?.ifEmpty { null },
        )

        LlmErrorCode.IdleTimeout -> AssistantErrorUi(
            titleRes = R.string.ui_home_error_idle_timeout_title,
            bodyRes = if (message.isNullOrBlank()) R.string.ui_home_error_retry_body else null,
            body = message?.trim()?.ifEmpty { null },
        )

        LlmErrorCode.OutputTruncated -> AssistantErrorUi(
            titleRes = R.string.ui_home_error_output_truncated_title,
            bodyRes = R.string.ui_home_error_output_truncated_body,
        )

        LlmErrorCode.Repetition -> AssistantErrorUi(
            titleRes = R.string.ui_home_error_repetition_title,
            bodyRes = R.string.ui_home_error_repetition_body,
        )

        LlmErrorCode.TurnConflict, LlmErrorCode.HookFailed,
        LlmErrorCode.ToolExecutionFailed, null,
            -> {
            val normalized = message?.trim()
            if (normalized.isNullOrEmpty()) {
                AssistantErrorUi(
                    titleRes = R.string.ui_home_error_internal_title,
                    bodyRes = R.string.ui_home_error_retry_body,
                )
            } else {
                AssistantErrorUi(
                    titleRes = R.string.ui_home_error_internal_title,
                    body = normalized,
                )
            }
        }
    }
}

internal fun toAssistantErrorUi(message: String?): AssistantErrorUi {
    return toAssistantErrorUi(message = message, code = null)
}
