package com.niki914.dexcompiler

import android.content.Context
import com.niki914.logging.Logger
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class InProcessDexCompiler internal constructor(
    private val runtime: ToolchainRuntime,
    private val workRoot: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val assetToolchainFingerprint: String = DexCompiler.UNKNOWN_TOOLCHAIN_FINGERPRINT
) : DexCompiler {
    constructor(context: Context) : this(
        runtime = AndroidToolchainRuntime(context.applicationContext),
        workRoot = File(context.applicationContext.cacheDir, WORK_SUBDIR),
        assetToolchainFingerprint = DexCompiler.readAssetFingerprint(context.applicationContext)
    )

    override val toolchainFingerprint: String get() = assetToolchainFingerprint

    private val mutex = Mutex()
    private val warmUpScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    override fun warmUp() {
        if (runtime.isWarmedUp) return
        warmUpScope.launch {
            mutex.withLock {
                if (runtime.isWarmedUp) return@withLock
                val startNs = System.nanoTime()
                try {
                    runtime.warmUp()
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    Logger.i(TAG, "Toolchain warmed up in ${elapsedMs}ms")
                } catch (e: IOException) {
                    Logger.w(TAG, "Toolchain warmUp failed", e)
                } catch (e: ReflectiveOperationException) {
                    Logger.w(TAG, "Toolchain warmUp reflection failed", e)
                }
            }
        }
    }

    override suspend fun compile(sources: Map<String, String>): CompileResult =
        withContext(ioDispatcher) {
            mutex.withLock {
                compileLocked(sources)
            }
        }

    override fun release() {
        runtime.release()
    }

    private fun compileLocked(sources: Map<String, String>): CompileResult {
        val totalStartNs = System.nanoTime()
        val coldStart = !runtime.isWarmedUp
        val totalLines = sources.values.sumOf { content ->
            if (content.isEmpty()) 0 else content.count { it == '\n' } + 1
        }

        val validationError = validateSources(sources)
        if (validationError != null) {
            return failure(
                message = validationError,
                totalStartNs = totalStartNs,
                ecjMs = 0L,
                d8Ms = 0L,
                sourceFiles = sources.size,
                totalLines = totalLines,
                coldStart = coldStart
            )
        }

        var ecjMs = 0L
        var d8Ms = 0L
        val jobDir = File(workRoot, "job-${UUID.randomUUID()}")
        val srcDir = File(jobDir, "src")
        val clsDir = File(jobDir, "cls")
        val dexDir = File(jobDir, "dex")

        return try {
            srcDir.mkdirs()
            clsDir.mkdirs()
            dexDir.mkdirs()

            val javaFiles = ArrayList<File>(sources.size)
            for ((relPath, content) in sources) {
                val target = File(srcDir, relPath)
                target.parentFile?.mkdirs()
                target.writeText(content, Charsets.UTF_8)
                javaFiles.add(target)
            }

            runtime.warmUp()
            val stubsPath = runtime.stubsJar().absolutePath

            val ecjStartNs = System.nanoTime()
            val ecjArgs = buildEcjArgs(stubsPath, clsDir, javaFiles)
            val ecjResult = runtime.runEcj(ecjArgs)
            ecjMs = (System.nanoTime() - ecjStartNs) / 1_000_000L

            if (!ecjResult.success) {
                val diagnostics = EcjDiagnosticParser.parse(ecjResult.output, srcDir)
                return CompileResult.Failure(
                    diagnostics = diagnostics,
                    metrics = buildMetrics(
                        totalStartNs = totalStartNs,
                        ecjMs = ecjMs,
                        d8Ms = 0L,
                        sourceFiles = sources.size,
                        totalLines = totalLines,
                        dexBytes = 0,
                        coldStart = coldStart
                    )
                )
            }

            val classFiles = clsDir.walkTopDown()
                .filter { it.isFile && it.extension == "class" }
                .sortedBy { it.absolutePath }
                .toList()
            if (classFiles.isEmpty()) {
                return failure(
                    message = "ECJ succeeded but produced no .class files",
                    totalStartNs = totalStartNs,
                    ecjMs = ecjMs,
                    d8Ms = 0L,
                    sourceFiles = sources.size,
                    totalLines = totalLines,
                    coldStart = coldStart
                )
            }

            val entryClasses = ClassHeaderScanner.findEntryClasses(classFiles)
            if (entryClasses.isEmpty()) {
                return failure(
                    message = "No public concrete class implementing com.niki914.xposed.api.dynamic.DynamicHook found",
                    totalStartNs = totalStartNs,
                    ecjMs = ecjMs,
                    d8Ms = 0L,
                    sourceFiles = sources.size,
                    totalLines = totalLines,
                    coldStart = coldStart
                )
            }
            if (entryClasses.size > 1) {
                return failure(
                    message = "Multiple DynamicHook entry classes found (${entryClasses.joinToString(", ")}); expected exactly one",
                    totalStartNs = totalStartNs,
                    ecjMs = ecjMs,
                    d8Ms = 0L,
                    sourceFiles = sources.size,
                    totalLines = totalLines,
                    coldStart = coldStart
                )
            }
            val entryClass = entryClasses.single()

            val d8StartNs = System.nanoTime()
            val d8Args = buildD8Args(stubsPath, dexDir, classFiles)
            val d8Result = runtime.runD8(d8Args)
            d8Ms = (System.nanoTime() - d8StartNs) / 1_000_000L

            if (!d8Result.success) {
                return failure(
                    message = "D8 failed: ${d8Result.errorMessage ?: "unknown error"}",
                    totalStartNs = totalStartNs,
                    ecjMs = ecjMs,
                    d8Ms = d8Ms,
                    sourceFiles = sources.size,
                    totalLines = totalLines,
                    coldStart = coldStart
                )
            }

            val classesDex = File(dexDir, "classes.dex")
            if (!classesDex.isFile) {
                return failure(
                    message = "D8 completed without producing classes.dex",
                    totalStartNs = totalStartNs,
                    ecjMs = ecjMs,
                    d8Ms = d8Ms,
                    sourceFiles = sources.size,
                    totalLines = totalLines,
                    coldStart = coldStart
                )
            }
            if (File(dexDir, "classes2.dex").isFile) {
                return failure(
                    message = "Compiled hook exceeded single DEX limit (multi-dex output is not supported)",
                    totalStartNs = totalStartNs,
                    ecjMs = ecjMs,
                    d8Ms = d8Ms,
                    sourceFiles = sources.size,
                    totalLines = totalLines,
                    coldStart = coldStart
                )
            }

            val dexBytes = classesDex.readBytes()
            val metrics = buildMetrics(
                totalStartNs = totalStartNs,
                ecjMs = ecjMs,
                d8Ms = d8Ms,
                sourceFiles = sources.size,
                totalLines = totalLines,
                dexBytes = dexBytes.size,
                coldStart = coldStart
            )
            Logger.i(
                TAG,
                "Compiled ${sources.size} file(s) ($totalLines lines) -> ${dexBytes.size}B in ${metrics.totalMs}ms (ecj=${ecjMs}ms, d8=${d8Ms}ms, cold=$coldStart)"
            )
            CompileResult.Success(
                dexBytes = dexBytes,
                entryClass = entryClass,
                metrics = metrics
            )
        } catch (e: IOException) {
            failure(
                message = "Compiler I/O error: ${e.message ?: e.javaClass.simpleName}",
                totalStartNs = totalStartNs,
                ecjMs = ecjMs,
                d8Ms = d8Ms,
                sourceFiles = sources.size,
                totalLines = totalLines,
                coldStart = coldStart
            )
        } catch (e: ReflectiveOperationException) {
            failure(
                message = "Toolchain load error: ${e.message ?: e.javaClass.simpleName}",
                totalStartNs = totalStartNs,
                ecjMs = ecjMs,
                d8Ms = d8Ms,
                sourceFiles = sources.size,
                totalLines = totalLines,
                coldStart = coldStart
            )
        } finally {
            jobDir.deleteRecursively()
        }
    }

    private fun validateSources(sources: Map<String, String>): String? {
        if (sources.isEmpty()) return "No Java source files provided"
        var totalBytes = 0
        for ((path, content) in sources) {
            if (path.isBlank()) return "Source file path must not be blank"
            val normalized = path.replace('\\', '/')
            if (normalized.startsWith("/") || normalized.split("/").any { it == ".." || it.isEmpty() }) {
                return "Invalid relative source path: $path"
            }
            if (!normalized.endsWith(".java")) {
                return "Unsupported non-Java source file: $path"
            }
            totalBytes += content.toByteArray(Charsets.UTF_8).size
            if (totalBytes > MAX_TOTAL_SOURCE_BYTES) {
                return "Total source size exceeds ${MAX_TOTAL_SOURCE_BYTES / 1024}KB limit"
            }
        }
        return null
    }

    private fun buildEcjArgs(stubsPath: String, clsDir: File, javaFiles: List<File>): Array<String> {
        val args = ArrayList<String>(12 + javaFiles.size)
        args.add("-8")
        // WHY: Android lacks javax.annotation.processing.ProcessingEnvironment; -proc:none skips APT initialization in ecj.
        args.add("-proc:none")
        args.add("-nowarn")
        args.add("-Xemacs")
        args.add("-encoding")
        args.add("UTF-8")
        args.add("-bootclasspath")
        args.add(stubsPath)
        args.add("-classpath")
        args.add(stubsPath)
        args.add("-d")
        args.add(clsDir.absolutePath)
        for (file in javaFiles) {
            args.add(file.absolutePath)
        }
        return args.toTypedArray()
    }

    private fun buildD8Args(stubsPath: String, dexDir: File, classFiles: List<File>): Array<String> {
        val args = ArrayList<String>(6 + classFiles.size)
        args.add("--min-api")
        args.add(MIN_DEX_API.toString())
        args.add("--lib")
        args.add(stubsPath)
        args.add("--output")
        args.add(dexDir.absolutePath)
        for (file in classFiles) {
            args.add(file.absolutePath)
        }
        return args.toTypedArray()
    }

    private fun failure(
        message: String,
        totalStartNs: Long,
        ecjMs: Long,
        d8Ms: Long,
        sourceFiles: Int,
        totalLines: Int,
        coldStart: Boolean
    ): CompileResult.Failure = CompileResult.Failure(
        diagnostics = listOf(
            CompileDiagnostic(
                file = null,
                line = 0,
                column = 0,
                severity = CompileDiagnostic.Severity.ERROR,
                message = message
            )
        ),
        metrics = buildMetrics(
            totalStartNs = totalStartNs,
            ecjMs = ecjMs,
            d8Ms = d8Ms,
            sourceFiles = sourceFiles,
            totalLines = totalLines,
            dexBytes = 0,
            coldStart = coldStart
        )
    )

    private fun buildMetrics(
        totalStartNs: Long,
        ecjMs: Long,
        d8Ms: Long,
        sourceFiles: Int,
        totalLines: Int,
        dexBytes: Int,
        coldStart: Boolean
    ): CompileMetrics = CompileMetrics(
        totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L,
        ecjMs = ecjMs,
        d8Ms = d8Ms,
        sourceFiles = sourceFiles,
        totalLines = totalLines,
        dexBytes = dexBytes,
        coldStart = coldStart
    )

    companion object {
        private const val TAG = "niki914_zafiro_InProcessDexCompiler"
        private const val WORK_SUBDIR = "dex-compiler-work"
        private const val MIN_DEX_API = 26
        private const val MAX_TOTAL_SOURCE_BYTES = 512 * 1024
    }
}
