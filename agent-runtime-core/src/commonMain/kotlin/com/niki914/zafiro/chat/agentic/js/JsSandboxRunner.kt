package com.niki914.zafiro.chat.agentic.js

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.niki914.okia.transport.HttpEngine
import com.niki914.zafiro.api.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

internal sealed interface JsExecutionResult {
    val consoleLines: List<String>

    data class Success(
        val returnValue: JsonElement?,
        override val consoleLines: List<String>,
    ) : JsExecutionResult

    data class Failure(
        val kind: ErrorKind,
        val message: String,
        val name: String? = null,
        val stack: String? = null,
        override val consoleLines: List<String>,
    ) : JsExecutionResult

    enum class ErrorKind {
        SCRIPT,
        TIMEOUT,
        SANDBOX,
    }
}

@OptIn(ExperimentalAtomicApi::class)
internal class JsSandboxRunner(
    private val paths: JsSandboxPaths,
    private val fileSystem: JsSandboxFileSystem,
    private val httpEngineProvider: () -> HttpEngine,
    private val jobDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val json: Json = Json,
) {
    private sealed interface DoneSignal {
        data class Success(val valueJson: String?) : DoneSignal
        data class Failure(val errorJson: String) : DoneSignal
    }

    suspend fun execute(
        code: String,
        timeoutMs: Long,
    ): JsExecutionResult {
        val parentJob = currentCoroutineContext()[Job]
        val evalJob = Job(parent = parentJob)
        val asyncScope = CoroutineScope(SupervisorJob(evalJob) + jobDispatcher)
        val consoleLinesRef = AtomicReference<List<String>>(emptyList())
        val consoleCharsRef = AtomicInt(0)
        val doneRef = AtomicReference<DoneSignal?>(null)
        val bridgeBrokenRef = AtomicReference<String?>(null)

        val fsBridge = JsFsHostBridge(paths = paths, fileSystem = fileSystem, json = json)
        val httpBridge = JsHttpHostBridge(httpEngineProvider = httpEngineProvider, json = json)
        val initPayload = buildInitPayload()

        val qjs = QuickJs.create(jobDispatcher)
        val cancelHandle = parentJob?.invokeOnCompletion {
            runCatchingCancellable { qjs.interruptEvaluation() }
        }
        try {
            qjs.memoryLimit = MEMORY_LIMIT_BYTES
            qjs.maxStackSize = MAX_STACK_SIZE_BYTES
            qjs.evaluationTimeoutMillis = timeoutMs

            qjs.function("__zjs_init") { initPayload }
            qjs.function("__zjs_emit") { args ->
                handleEmit(
                    args = args,
                    consoleLinesRef = consoleLinesRef,
                    consoleCharsRef = consoleCharsRef,
                    doneRef = doneRef,
                    bridgeBrokenRef = bridgeBrokenRef,
                    asyncScope = asyncScope,
                )
                Unit
            }
            qjs.function("__zjs_fs") { args ->
                val op = args.getOrNull(0) as? String ?: ""
                val argsJson = args.getOrNull(1) as? String
                fsBridge.dispatch(op, argsJson)
            }
            qjs.asyncFunction("__zjs_fetch") { args ->
                val url = args.getOrNull(0) as? String
                val optionsJson = args.getOrNull(1) as? String
                withContext(asyncScope.coroutineContext) {
                    httpBridge.fetch(
                        rawUrl = url,
                        optionsJson = optionsJson,
                        scriptTimeoutMs = timeoutMs,
                    )
                }
            }
            qjs.asyncFunction("__zjs_sleep") { args ->
                val ms = (args.getOrNull(0) as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                withContext(asyncScope.coroutineContext) {
                    delay(ms)
                }
                Unit
            }

            val evalFailure: JsExecutionResult.Failure? = try {
                // WHY: run evaluation/timeout on jobDispatcher so TestDispatcher virtual time does not fast-forward real async waits.
                withContext(evalJob + jobDispatcher) {
                    withTimeout(timeoutMs) {
                        qjs.evaluate<Unit>(
                            JsSandboxPrelude.SOURCE,
                            filename = JsSandboxPrelude.PRELUDE_FILENAME,
                        )
                        val wrapped = "__zjs_run((async () => {\n$code\n}))"
                        qjs.evaluate<Unit>(
                            wrapped,
                            filename = JsSandboxPrelude.SCRIPT_FILENAME,
                        )
                    }
                }
                null
            } catch (e: TimeoutCancellationException) {
                runCatchingCancellable { qjs.interruptEvaluation() }
                if (parentJob != null && !parentJob.isActive) throw e
                JsExecutionResult.Failure(
                    kind = JsExecutionResult.ErrorKind.TIMEOUT,
                    message = "Execution timed out after $timeoutMs ms",
                    consoleLines = consoleLinesRef.load(),
                )
            } catch (e: QuickJsInterruptedException) {
                if (parentJob != null && !parentJob.isActive) {
                    throw CancellationException("Execution cancelled", e)
                }
                JsExecutionResult.Failure(
                    kind = JsExecutionResult.ErrorKind.TIMEOUT,
                    message = "Execution timed out after $timeoutMs ms",
                    consoleLines = consoleLinesRef.load(),
                )
            } catch (e: QuickJsException) {
                if (doneRef.load() != null) {
                    null
                } else {
                    parseQuickJsException(e, consoleLinesRef.load())
                }
            }

            val consoleLines = consoleLinesRef.load()

            bridgeBrokenRef.load()?.let { broken ->
                return JsExecutionResult.Failure(
                    kind = JsExecutionResult.ErrorKind.SANDBOX,
                    message = broken,
                    consoleLines = consoleLines,
                )
            }

            if (evalFailure != null) {
                return evalFailure.copy(consoleLines = consoleLines)
            }

            return when (val done = doneRef.load()) {
                is DoneSignal.Success -> buildSuccess(done.valueJson, consoleLines)
                is DoneSignal.Failure -> buildScriptFailure(done.errorJson, consoleLines)
                null -> JsExecutionResult.Failure(
                    kind = JsExecutionResult.ErrorKind.SANDBOX,
                    message = "Script finished without reporting a completion result",
                    consoleLines = consoleLines,
                )
            }
        } finally {
            cancelHandle?.dispose()
            asyncScope.cancel()
            evalJob.complete()
            runCatchingCancellable { qjs.close() }
        }
    }

    private fun handleEmit(
        args: Array<Any?>,
        consoleLinesRef: AtomicReference<List<String>>,
        consoleCharsRef: AtomicInt,
        doneRef: AtomicReference<DoneSignal?>,
        bridgeBrokenRef: AtomicReference<String?>,
        asyncScope: CoroutineScope,
    ) {
        val kind = args.getOrNull(0) as? String ?: run {
            bridgeBrokenRef.compareAndSet(null, "Sandbox bridge broken: missing emit kind")
            return
        }
        when (kind) {
            "console" -> {
                val line = args.getOrNull(1) as? String ?: ""
                val updatedChars = consoleCharsRef.addAndFetch(line.length + 1)
                if (updatedChars <= MAX_CONSOLE_CHARS) {
                    while (true) {
                        val current = consoleLinesRef.load()
                        if (consoleLinesRef.compareAndSet(current, current + line)) break
                    }
                }
            }

            "done" -> {
                val ok = args.getOrNull(1) as? Boolean
                if (ok == null) {
                    bridgeBrokenRef.compareAndSet(null, "Sandbox bridge broken: malformed done signal")
                    return
                }
                val payload = args.getOrNull(2) as? String
                val signal = if (ok) {
                    DoneSignal.Success(valueJson = payload)
                } else {
                    DoneSignal.Failure(errorJson = payload ?: "{}")
                }
                if (doneRef.compareAndSet(null, signal)) {
                    // WHY: cancel unawaited async host calls once the script itself has settled.
                    asyncScope.cancel()
                }
            }

            else -> {
                bridgeBrokenRef.compareAndSet(null, "Sandbox bridge broken: unknown emit kind '$kind'")
            }
        }
    }

    private fun buildInitPayload(): String {
        val payload = buildJsonObject {
            put(
                "env",
                buildJsonObject {
                    put("WORKSPACE", paths.workspaceDir)
                    put("SANDBOX", paths.sandboxRootDir)
                    put("CACHE", paths.cacheRootDir)
                    put("TOOL_OUTPUT", paths.toolOutputDir)
                    put("SKILLS", paths.skillsDir)
                    put("LOGS", paths.logsDir)
                    put("DATA", paths.dataDir)
                },
            )
        }
        return json.encodeToString(JsonObject.serializer(), payload)
    }

    private fun buildSuccess(
        valueJson: String?,
        consoleLines: List<String>,
    ): JsExecutionResult {
        if (valueJson == null) {
            return JsExecutionResult.Success(returnValue = null, consoleLines = consoleLines)
        }
        val parsed = runCatchingCancellable { json.parseToJsonElement(valueJson) }.getOrElse {
            return JsExecutionResult.Failure(
                kind = JsExecutionResult.ErrorKind.SANDBOX,
                message = "Sandbox bridge broken: return value is not valid JSON",
                consoleLines = consoleLines,
            )
        }
        return JsExecutionResult.Success(returnValue = parsed, consoleLines = consoleLines)
    }

    private fun buildScriptFailure(
        errorJson: String,
        consoleLines: List<String>,
    ): JsExecutionResult.Failure {
        val parsed = runCatchingCancellable { json.parseToJsonElement(errorJson) }.getOrNull() as? JsonObject
            ?: return JsExecutionResult.Failure(
                kind = JsExecutionResult.ErrorKind.SANDBOX,
                message = "Sandbox bridge broken: script error is malformed",
                consoleLines = consoleLines,
            )
        val message = (parsed["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: "JavaScript execution error"
        val name = (parsed["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val stack = (parsed["stack"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return JsExecutionResult.Failure(
            kind = JsExecutionResult.ErrorKind.SCRIPT,
            message = message,
            name = name,
            stack = stack,
            consoleLines = consoleLines,
        )
    }

    private fun parseQuickJsException(
        e: QuickJsException,
        consoleLines: List<String>,
    ): JsExecutionResult.Failure {
        val rawMessage = e.message?.trim().orEmpty().ifEmpty { "JavaScript execution error" }
        val colonIndex = rawMessage.indexOf(':')
        val parsedName = if (colonIndex > 0) {
            val candidate = rawMessage.substring(0, colonIndex).trim()
            if (candidate.endsWith("Error")) candidate else null
        } else {
            null
        }
        val cleanMessage = if (parsedName != null) {
            rawMessage.substring(colonIndex + 1).trim()
        } else {
            rawMessage
        }
        val cleanStack = e.stack
            ?.lines()
            ?.filter { it.isNotBlank() && !it.contains(JsSandboxPrelude.PRELUDE_FILENAME) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { lines ->
                val head = if (parsedName != null) "$parsedName: $cleanMessage" else cleanMessage
                (listOf(head) + lines).joinToString("\n")
            }
        return JsExecutionResult.Failure(
            kind = JsExecutionResult.ErrorKind.SCRIPT,
            message = cleanMessage,
            name = parsedName,
            stack = cleanStack,
            consoleLines = consoleLines,
        )
    }

    companion object {
        const val MEMORY_LIMIT_BYTES = 48L * 1024L * 1024L
        const val MAX_STACK_SIZE_BYTES = 256L * 1024L
        private const val MAX_CONSOLE_CHARS = 2 * 1024 * 1024
    }
}
