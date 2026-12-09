package com.niki914.zafiro.business.permission

// WHY: null exitCode indicates timeout or process creation failure.
internal data class ShellOutcome(
    val exitCode: Int?,
    val stdout: List<String> = emptyList(),
) {
    val isSuccess: Boolean get() = exitCode == 0
}
