package com.niki914.zafiro.mod.dynamic

import android.content.Context
import com.niki914.dexcompiler.AndroidDexCompiler
import com.niki914.dexcompiler.CompileDiagnostic
import com.niki914.dexcompiler.CompileMetrics
import com.niki914.dexcompiler.CompileResult
import com.niki914.dexcompiler.DexCompiler
import com.niki914.xposed.runtime.dynamic.HookEvent
import java.io.File

sealed interface BuildSuiteResult {
    data class Success(
        val name: String,
        val buildState: HookBuildState,
        val cached: Boolean,
        val metrics: CompileMetrics
    ) : BuildSuiteResult

    data class CompileFailure(
        val diagnostics: List<CompileDiagnostic>,
        val metrics: CompileMetrics
    ) : BuildSuiteResult

    data class Rejected(
        val code: String,
        val reason: String
    ) : BuildSuiteResult
}

class HookManager(
    context: Context,
    private val compiler: DexCompiler = AndroidDexCompiler(context.applicationContext),
    val store: HookStore = HookStore(File(context.applicationContext.filesDir, "dynamic_hooks"))
) {
    private val toolchainFingerprint: String get() = compiler.toolchainFingerprint

    fun warmUp() = compiler.warmUp()

    fun createSuite(
        name: String,
        targets: List<TargetRule>,
        description: String = "",
        stage: HookStage = HookStage.DRAFT,
        enabled: Boolean = true
    ): HookSuiteManifest = store.createSuite(
        name = name,
        targets = targets,
        description = description,
        stage = stage,
        enabled = enabled
    )

    suspend fun buildSuite(name: String, force: Boolean = false): BuildSuiteResult {
        if (!HookStore.isValidSuiteName(name)) {
            return BuildSuiteResult.Rejected("INVALID_NAME", "Invalid patch suite name '$name'")
        }
        val manifest = store.getManifest(name)
            ?: return BuildSuiteResult.Rejected("SUITE_NOT_FOUND", "Patch suite '$name' does not exist")

        val blocked = SystemPackageBlacklist.findBlocked(manifest.targets)
        if (blocked.isNotEmpty()) {
            return BuildSuiteResult.Rejected(
                "BLACKLISTED_PACKAGE",
                "Target packages are blacklisted: ${blocked.joinToString()}"
            )
        }

        val sources = store.readSources(name)
        if (sources.isEmpty()) {
            return BuildSuiteResult.Rejected(
                "NO_SOURCES",
                "No .java files found under ${store.srcDir(name).absolutePath}"
            )
        }

        val sourceHash = store.computeSourceHash(name, toolchainFingerprint)
            ?: return BuildSuiteResult.Rejected("NO_SOURCES", "Failed to hash sources for '$name'")

        if (!force) {
            val cachedState = store.getBuildState(name)
            val existingDex = store.readDexBytes(name)
            if (
                cachedState != null &&
                cachedState.sourceHash == sourceHash &&
                cachedState.toolchainFingerprint == toolchainFingerprint &&
                existingDex != null &&
                existingDex.isNotEmpty()
            ) {
                return BuildSuiteResult.Success(
                    name = name,
                    buildState = cachedState,
                    cached = true,
                    metrics = CompileMetrics(
                        totalMs = 0L,
                        ecjMs = 0L,
                        d8Ms = 0L,
                        sourceFiles = sources.size,
                        totalLines = sources.values.sumOf { content ->
                            if (content.isEmpty()) 0 else content.count { it == '\n' } + 1
                        },
                        dexBytes = existingDex.size,
                        coldStart = false
                    )
                )
            }
        }

        return when (val compiled = compiler.compile(sources)) {
            is CompileResult.Failure -> BuildSuiteResult.CompileFailure(
                diagnostics = compiled.diagnostics,
                metrics = compiled.metrics
            )
            is CompileResult.Success -> {
                val buildState = HookBuildState(
                    sourceHash = sourceHash,
                    toolchainFingerprint = toolchainFingerprint,
                    entryClass = compiled.entryClass,
                    compiledAtMs = System.currentTimeMillis(),
                    dexSizeBytes = compiled.dexBytes.size
                )
                store.saveBuild(name, buildState, compiled.dexBytes)
                BuildSuiteResult.Success(
                    name = name,
                    buildState = buildState,
                    cached = false,
                    metrics = compiled.metrics
                )
            }
        }
    }

    fun listSuites(stage: HookStage? = null): List<HookSuiteInfo> =
        store.listSuites(toolchainFingerprint, stage)

    fun moveSuite(fromName: String, toName: String): Boolean = store.moveSuite(fromName, toName)

    fun deleteSuite(name: String): Boolean = store.deleteSuite(name)

    fun setEnabled(name: String, enabled: Boolean): Boolean = store.setEnabled(name, enabled)

    fun setStage(name: String, stage: HookStage): Boolean = store.setStage(name, stage)

    fun resetTrip(name: String, packageName: String? = null, processName: String? = null) =
        store.resetTrip(name, packageName, processName)

    fun readEvents(packageName: String, limit: Int = 200): List<HookEvent> =
        store.readEvents(packageName, limit)

    fun clearEvents(packageName: String): Boolean = store.clearEvents(packageName)

    fun release() = compiler.release()
}
