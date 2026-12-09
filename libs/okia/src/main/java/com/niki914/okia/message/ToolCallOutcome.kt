package com.niki914.okia.message

import kotlinx.serialization.Serializable

@Serializable
sealed interface ToolCallOutcome {

    @Serializable
    data class Success(val content: String, val images: List<ContentBlock.Image> = emptyList()) :
        ToolCallOutcome

    @Serializable
    data class Failure(val message: String, val content: String? = null) : ToolCallOutcome

    // WHY: hook interception distinct from tool failure; isError controls whether providers encode it as an error.
    @Serializable
    data class Intercepted(
        val reason: String,
        val content: String? = null,
        val isError: Boolean = false
    ) : ToolCallOutcome

    @Serializable
    data class Interrupted(val content: String? = null) : ToolCallOutcome

    // WHY: remote call may have already run before cancellation; never retried.
    @Serializable
    data class Unknown(val message: String, val content: String? = null) : ToolCallOutcome
}
