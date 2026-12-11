package com.niki914.zafiro.mod.dynamic

import android.content.Context
import com.niki914.dexcompiler.AndroidDexCompiler
import com.niki914.dexcompiler.CompileDiagnostic
import com.niki914.dexcompiler.CompileMetrics
import com.niki914.dexcompiler.CompileResult
import com.niki914.dexcompiler.DexCompiler
import com.niki914.xposed.runtime.dynamic.HookEvent
import java.io.File

sealed interface CompileAndSaveResult {
    data class Success(
        val meta: HookBundleMeta,
        val metrics: CompileMetrics
    ) : CompileAndSaveResult

    data class CompileFailure(
        val diagnostics: List<CompileDiagnostic>,
        val metrics: CompileMetrics
    ) : CompileAndSaveResult

    data class Rejected(val reason: String) : CompileAndSaveResult
}

class HookManager(
    context: Context,
    private val compiler: DexCompiler = AndroidDexCompiler(context.applicationContext),
    private val store: HookStore = HookStore(File(context.applicationContext.filesDir, "dynamic_hooks"))
) {
    fun warmUp() = compiler.warmUp()

    suspend fun compileAndSave(
        bundleId: String,
        sources: Map<String, String>,
        targets: List<TargetRule>,
        name: String = bundleId,
        stage: HookStage = HookStage.DRAFT,
        enabled: Boolean = true
    ): CompileAndSaveResult {
        val blocked = SystemPackageBlacklist.findBlocked(targets)
        if (blocked.isNotEmpty()) {
            return CompileAndSaveResult.Rejected(
                "Target packages are blacklisted: ${blocked.joinToString()}"
            )
        }
        return when (val compiled = compiler.compile(sources)) {
            is CompileResult.Failure -> CompileAndSaveResult.CompileFailure(
                diagnostics = compiled.diagnostics,
                metrics = compiled.metrics
            )
            is CompileResult.Success -> {
                val now = System.currentTimeMillis()
                val existing = store.getBundle(bundleId)?.meta
                val meta = HookBundleMeta(
                    bundleId = bundleId,
                    name = name,
                    entryClass = compiled.entryClass,
                    targets = targets,
                    stage = stage,
                    enabled = enabled,
                    createdAtMs = existing?.createdAtMs ?: now,
                    updatedAtMs = now
                )
                store.saveBundle(meta, sources, compiled.dexBytes)
                CompileAndSaveResult.Success(meta = meta, metrics = compiled.metrics)
            }
        }
    }

    fun listBundles(stage: HookStage? = null): List<HookBundleMeta> = store.listBundles(stage)

    fun getBundle(bundleId: String): HookBundleRecord? = store.getBundle(bundleId)

    fun deleteBundle(bundleId: String): Boolean = store.deleteBundle(bundleId)

    fun setEnabled(bundleId: String, enabled: Boolean): Boolean = store.setEnabled(bundleId, enabled)

    fun setStage(bundleId: String, stage: HookStage): Boolean = store.setStage(bundleId, stage)

    fun resetTrip(bundleId: String, packageName: String? = null, processName: String? = null) =
        store.resetTrip(bundleId, packageName, processName)

    fun readEvents(packageName: String, limit: Int = 200): List<HookEvent> =
        store.readEvents(packageName, limit)

    fun clearEvents(packageName: String): Boolean = store.clearEvents(packageName)

    fun release() = compiler.release()
}
