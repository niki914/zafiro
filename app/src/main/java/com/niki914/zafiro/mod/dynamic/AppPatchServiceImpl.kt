package com.niki914.zafiro.mod.dynamic

import android.content.Context
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.PatchBuildResult
import com.niki914.zafiro.api.PatchDiagnostic
import com.niki914.zafiro.api.PatchOpResult
import com.niki914.zafiro.api.PatchPaths
import com.niki914.zafiro.api.PatchSuiteSummary
import com.niki914.zafiro.api.PatchTarget
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.service.findService
import com.niki914.xsettings.XSettings

class AppPatchServiceImpl(
    private val manager: HookManager,
    private val settings: () -> XSettings? = { findService() },
    private val askConsent: suspend () -> ApprovalDecision = {
        findService<AgentControl>()?.decideApproval(ApprovalRequest.AppPatchConsent)
            ?: ApprovalDecision.Deny
    },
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

    override suspend fun createSuite(
        name: String,
        targets: List<PatchTarget>,
        description: String,
        enabled: Boolean,
    ): PatchOpResult {
        ensureConsent()?.let { return it }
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
            is BuildSuiteResult.Success -> {
                val plantReport = HookPlanter(manager).plantSuite(result.name)
                PatchBuildResult.Success(
                    name = result.name,
                    entryClass = result.buildState.entryClass,
                    cached = result.cached,
                    dexBytes = result.buildState.dexSizeBytes,
                    totalMs = result.metrics.totalMs,
                    suiteDir = manager.store.suiteDir(name).absolutePath,
                    eventsDir = manager.store.eventsDir.absolutePath,
                    filePlantStatus = plantReport.status,
                    filePlantDetail = plantReport.detail,
                )
            }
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

    override fun warmUpCompiler() = manager.warmUp()

    override suspend fun moveSuite(fromName: String, toName: String): PatchOpResult {
        return try {
            val moved = manager.moveSuite(fromName, toName)
            if (!moved) {
                return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$fromName' not found or rename failed.")
            }
            val plantReport = HookPlanter(manager).plantSuite(toName)
            PatchOpResult.Success(
                name = toName,
                suiteDir = manager.store.suiteDir(toName).absolutePath,
                srcDir = manager.store.srcDir(toName).absolutePath,
                eventsDir = manager.store.eventsDir.absolutePath,
                message = "Moved patch suite '$fromName' -> '$toName'.",
                filePlantStatus = plantReport.status,
                filePlantDetail = plantReport.detail,
            )
        } catch (e: IllegalArgumentException) {
            PatchOpResult.Failure("INVALID_ARGUMENTS", e.message ?: "Failed to move suite")
        }
    }

    override suspend fun deleteSuite(name: String): PatchOpResult {
        val packages = manager.store.getManifest(name)?.targets?.map { it.packageName }
            ?: emptyList()
        val deleted = manager.deleteSuite(name)
        if (!deleted) {
            return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$name' does not exist.")
        }
        val removeReport = HookPlanter(manager).removeSuite(name, packages)
        return PatchOpResult.Success(
            name = name,
            suiteDir = manager.store.suiteDir(name).absolutePath,
            srcDir = manager.store.srcDir(name).absolutePath,
            eventsDir = manager.store.eventsDir.absolutePath,
            message = "Deleted patch suite '$name'.",
            filePlantStatus = removeReport.status,
            filePlantDetail = removeReport.detail,
        )
    }

    override suspend fun setEnabled(name: String, enabled: Boolean): PatchOpResult {
        val updated = manager.setEnabled(name, enabled)
        if (!updated) {
            return PatchOpResult.Failure("SUITE_NOT_FOUND", "Patch suite '$name' does not exist.")
        }
        val planter = HookPlanter(manager)
        val plantReport = if (enabled) {
            planter.plantSuite(name)
        } else {
            val packages = manager.store.getManifest(name)?.targets?.map { it.packageName }
                ?: emptyList()
            planter.removeSuite(name, packages)
        }
        return PatchOpResult.Success(
            name = name,
            suiteDir = manager.store.suiteDir(name).absolutePath,
            srcDir = manager.store.srcDir(name).absolutePath,
            eventsDir = manager.store.eventsDir.absolutePath,
            message = "Set patch suite '$name' enabled=$enabled.",
            filePlantStatus = plantReport.status,
            filePlantDetail = plantReport.detail,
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

    // WHY: mirrors PhoneScreenAccess.ensureConsent — first suite creation asks once, granting persists so later creations skip the ask, denying creates nothing.
    private suspend fun ensureConsent(): PatchOpResult.Failure? {
        if (settings()?.appPatchConsentGranted?.value == true) return null
        if (askConsent() != ApprovalDecision.Allow) {
            return PatchOpResult.Failure(
                code = "CONSENT_DENIED",
                message = "User declined app-patch consent (the agent writes dynamic hooks " +
                    "that run inside target apps). Tell the user consent is required before " +
                    "creating a patch suite; they can retry or approve when asked again.",
            )
        }
        settings()?.setAppPatchConsentGranted(true)
        return null
    }
}
