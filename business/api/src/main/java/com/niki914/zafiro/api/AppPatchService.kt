package com.niki914.zafiro.api

data class PatchTarget(
    val packageName: String,
    val includeSubProcesses: Boolean = false,
)

data class PatchPaths(
    val hooksDir: String,
    val eventsDir: String,
)

data class PatchSuiteSummary(
    val name: String,
    val description: String,
    val targets: List<PatchTarget>,
    val stage: String,
    val enabled: Boolean,
    val suiteDir: String,
    val srcDir: String,
    val sourceFileCount: Int,
    val hasBuild: Boolean,
    val dirty: Boolean,
    val tripped: Boolean,
    val entryClass: String?,
    val updatedAtMs: Long,
)

data class PatchDiagnostic(
    val file: String?,
    val line: Int,
    val column: Int,
    val message: String,
)

sealed interface PatchOpResult {
    data class Success(
        val name: String,
        val suiteDir: String,
        val srcDir: String,
        val eventsDir: String,
        val message: String,
        val filePlantStatus: String? = null,
        val filePlantDetail: String? = null,
    ) : PatchOpResult

    data class Failure(
        val code: String,
        val message: String,
    ) : PatchOpResult
}

sealed interface PatchBuildResult {
    data class Success(
        val name: String,
        val entryClass: String,
        val cached: Boolean,
        val dexBytes: Int,
        val totalMs: Long,
        val suiteDir: String,
        val eventsDir: String,
        val filePlantStatus: String? = null,
        val filePlantDetail: String? = null,
    ) : PatchBuildResult

    data class CompileFailure(
        val diagnostics: List<PatchDiagnostic>,
        val totalMs: Long,
    ) : PatchBuildResult

    data class Failure(
        val code: String,
        val message: String,
    ) : PatchBuildResult
}

interface AppPatchService {
    fun paths(): PatchPaths

    fun listSuites(): List<PatchSuiteSummary>

    suspend fun createSuite(
        name: String,
        targets: List<PatchTarget>,
        description: String = "",
        enabled: Boolean = true,
    ): PatchOpResult

    suspend fun buildSuite(name: String, force: Boolean = false): PatchBuildResult

    suspend fun moveSuite(fromName: String, toName: String): PatchOpResult

    suspend fun deleteSuite(name: String): PatchOpResult

    suspend fun setEnabled(name: String, enabled: Boolean): PatchOpResult

    fun setStage(name: String, stage: String): PatchOpResult

    fun resetTrip(name: String, packageName: String? = null, processName: String? = null): PatchOpResult

    // WHY: default empty so non-host implementations and fakes stay valid; the app-side implementation forwards to the dex compiler warm-up when the app-patch skill loads.
    fun warmUpCompiler() {}
}
