package com.niki914.zafiro.mod.dynamic

import android.content.Context
import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.PatchBuildResult
import com.niki914.zafiro.api.PatchDiagnostic
import com.niki914.zafiro.api.PatchOpResult
import com.niki914.zafiro.api.PatchPaths
import com.niki914.zafiro.api.PatchSuiteSummary
import com.niki914.zafiro.api.PatchTarget

class AppPatchServiceImpl(
    private val manager: HookManager
) : AppPatchService {
    constructor(context: Context) : this(HookManager(context.applicationContext))

    override fun paths(): PatchPaths = PatchPaths(
        hooksDir = manager.store.hooksDir.absolutePath,
        eventsDir = manager.store.eventsDir.absolutePath,
    )

    override fun listSuites(): List<PatchSuiteSummary> = manager.listSuites().map { info ->
        PatchSuiteSummary(
            name = info.name,
            description = info.manifest.description,
            targets = info.manifest.targets.map { PatchTarget(it.packageName, it.includeSubProcesses) },
            stage = info.manifest.stage.name.lowercase(),
            enabled = info.manifest.enabled,
            suiteDir = info.suiteDir.absolutePath,
            srcDir = info.srcDir.absolutePath,
            sourceFileCount = info.sourceFileCount,
            hasBuild = info.hasBuild,
            dirty = info.dirty,
            tripped = info.tripped,
            entryClass = info.buildState?.entryClass,
            updatedAtMs = info.manifest.updatedAtMs,
        )
    }

    override fun createSuite(
        name: String,
        targets: List<PatchTarget>,
        description: String,
        enabled: Boolean,
    ): PatchOpResult {
        return try {
            manager.createSuite(
                name = name,
                targets = targets.map { TargetRule(it.packageName, it.includeSubProcesses) },
                description = description,
                enabled = enabled,
            )
            PatchOpResult.Success(
                name = name,
                suiteDir = manager.store.suiteDir(name).absolutePath,
                srcDir = manager.store.srcDir(name).absolutePath,
                eventsDir = manager.store.eventsDir.absolutePath,
                message = "Created patch suite '$name'.",
            )
        } catch (e: IllegalArgumentException) {
            PatchOpResult.Failure("INVALID_ARGUMENTS", e.message ?: "Failed to create suite")
        }
    }

    override suspend fun buildSuite(name: String, force: Boolean): PatchBuildResult {
        return when (val result = manager.buildSuite(name, force = force)) {
            is BuildSuiteResult.Success -> PatchBuildResult.Success(
                name = result.name,
                entryClass = result.buildState.entryClass,
                cached = result.cached,
                dexBytes = result.buildState.dexSizeBytes,
                totalMs = result.metrics.totalMs,
                suiteDir = manager.store.suiteDir(name).absolutePath,
                eventsDir = manager.store.eventsDir.absolutePath,
            )
            is BuildSuiteResult.CompileFailure -> PatchBuildResult.CompileFailure(
                diagnostics = result.diagnostics.map { diag ->
                    PatchDiagnostic(
                        file = diag.file?.let { "src/$it" },
                        line = diag.line,
                        column = diag.column,
                        message = diag.message,
                    )
                },
                totalMs = result.metrics.totalMs,
            )
            is BuildSuiteResult.Rejected -> PatchBuildResult.Failure(
                code = result.code,
                message = result.reason,
            )
        }
    }

    override fun moveSuite(fromName: String, toName: String): PatchOpResult {
        return try {
            val moved = manager.moveSuite(fromName, toName)
            if (!moved) {
                return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$fromName' not found or rename failed.")
            }
            PatchOpResult.Success(
                name = toName,
                suiteDir = manager.store.suiteDir(toName).absolutePath,
                srcDir = manager.store.srcDir(toName).absolutePath,
                eventsDir = manager.store.eventsDir.absolutePath,
                message = "Moved patch suite '$fromName' -> '$toName'.",
            )
        } catch (e: IllegalArgumentException) {
            PatchOpResult.Failure("INVALID_ARGUMENTS", e.message ?: "Failed to move suite")
        }
    }

    override fun deleteSuite(name: String): PatchOpResult {
        val deleted = manager.deleteSuite(name)
        if (!deleted) {
            return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$name' does not exist.")
        }
        return PatchOpResult.Success(
            name = name,
            suiteDir = manager.store.suiteDir(name).absolutePath,
            srcDir = manager.store.srcDir(name).absolutePath,
            eventsDir = manager.store.eventsDir.absolutePath,
            message = "Deleted patch suite '$name'.",
        )
    }

    override fun setEnabled(name: String, enabled: Boolean): PatchOpResult {
        val updated = manager.setEnabled(name, enabled)
        if (!updated) {
            return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$name' does not exist.")
        }
        return PatchOpResult.Success(
            name = name,
            suiteDir = manager.store.suiteDir(name).absolutePath,
            srcDir = manager.store.srcDir(name).absolutePath,
            eventsDir = manager.store.eventsDir.absolutePath,
            message = "Set patch suite '$name' enabled=$enabled.",
        )
    }

    override fun setStage(name: String, stage: String): PatchOpResult {
        val parsed = try {
            HookStage.valueOf(stage.trim().uppercase())
        } catch (_: IllegalArgumentException) {
            return PatchOpResult.Failure("INVALID_ARGUMENTS", "stage must be 'draft' or 'installed'.")
        }
        val updated = manager.setStage(name, parsed)
        if (!updated) {
            return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$name' does not exist.")
        }
        return PatchOpResult.Success(
            name = name,
            suiteDir = manager.store.suiteDir(name).absolutePath,
            srcDir = manager.store.srcDir(name).absolutePath,
            eventsDir = manager.store.eventsDir.absolutePath,
            message = "Set patch suite '$name' stage=${parsed.name.lowercase()}.",
        )
    }

    override fun resetTrip(name: String, packageName: String?, processName: String?): PatchOpResult {
        if (manager.store.getManifest(name) == null) {
            return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$name' does not exist.")
        }
        manager.resetTrip(name, packageName, processName)
        return PatchOpResult.Success(
            name = name,
            suiteDir = manager.store.suiteDir(name).absolutePath,
            srcDir = manager.store.srcDir(name).absolutePath,
            eventsDir = manager.store.eventsDir.absolutePath,
            message = "Reset crash-loop trip state for '$name'.",
        )
    }
}
