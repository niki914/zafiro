package com.niki914.dexcompiler

interface DexCompiler {
    fun warmUp()

    suspend fun compile(sources: Map<String, String>): CompileResult

    suspend fun compile(fileName: String, source: String): CompileResult =
        compile(mapOf(fileName to source))

    fun release()
}

sealed interface CompileResult {
    val metrics: CompileMetrics

    data class Success(
        val dexBytes: ByteArray,
        val entryClass: String,
        override val metrics: CompileMetrics
    ) : CompileResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Success) return false
            return dexBytes.contentEquals(other.dexBytes) &&
                entryClass == other.entryClass &&
                metrics == other.metrics
        }

        override fun hashCode(): Int {
            var result = dexBytes.contentHashCode()
            result = 31 * result + entryClass.hashCode()
            result = 31 * result + metrics.hashCode()
            return result
        }
    }

    data class Failure(
        val diagnostics: List<CompileDiagnostic>,
        override val metrics: CompileMetrics
    ) : CompileResult
}

data class CompileDiagnostic(
    val file: String?,
    val line: Int,
    val column: Int,
    val severity: Severity,
    val message: String
) {
    enum class Severity {
        ERROR,
        WARNING
    }
}

data class CompileMetrics(
    val totalMs: Long,
    val ecjMs: Long,
    val d8Ms: Long,
    val sourceFiles: Int,
    val totalLines: Int,
    val dexBytes: Int,
    val coldStart: Boolean
)
