package com.niki914.zafiro.mod.dynamic

import java.io.File
import kotlinx.serialization.Serializable

@Serializable
enum class HookStage {
    DRAFT,
    INSTALLED
}

@Serializable
data class TargetRule(
    val packageName: String,
    val includeSubProcesses: Boolean = false
)

@Serializable
data class HookSuiteManifest(
    val name: String,
    val description: String = "",
    val targets: List<TargetRule>,
    val stage: HookStage = HookStage.DRAFT,
    val enabled: Boolean = true,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
data class HookBuildState(
    val sourceHash: String,
    val toolchainFingerprint: String,
    val entryClass: String,
    val compiledAtMs: Long,
    val dexSizeBytes: Int
)

data class HookSuiteInfo(
    val name: String,
    val manifest: HookSuiteManifest,
    val suiteDir: File,
    val srcDir: File,
    val sourceFileCount: Int,
    val buildState: HookBuildState?,
    val hasBuild: Boolean,
    val dirty: Boolean,
    val tripped: Boolean
)

@Serializable
data class CrashLoopState(
    val pendingCount: Int = 0,
    val lastDispatchAtMs: Long = 0L,
    val tripped: Boolean = false,
    val trippedAtMs: Long = 0L
)
