package com.niki914.zafiro.api.model

sealed interface ApprovalRequest {

    data class ToolExecution(
        val toolName: String,
        val command: String,
        val ruleName: String,
        // WHY: ruleName is always "default" for built-in rules, so matchedPattern carries the actual matched fragment.
        val matchedPattern: String,
    ) : ApprovalRequest

    data object ScreenControlConsent : ApprovalRequest

    data object AppPatchConsent : ApprovalRequest
}
