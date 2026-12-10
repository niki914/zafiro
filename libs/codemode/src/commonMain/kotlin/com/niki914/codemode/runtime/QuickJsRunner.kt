package com.niki914.codemode.runtime

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.niki914.codemode.CodeModeCall
import com.niki914.codemode.CodeModeCallStatus
import com.niki914.codemode.CodeModeError
import com.niki914.codemode.CodeModeErrorKind
import com.niki914.codemode.CodeModeExecuteOptions
import com.niki914.codemode.CodeModeOutputItem
import com.niki914.codemode.CodeModeResult
import com.niki914.codemode.CodeModeSandboxConfig
import com.niki914.codemode.CodeModeTool
import com.niki914.codemode.CodeModeToolContext
import com.niki914.codemode.CodeModeToolException
import com.niki914.codemode.internal.ThreadSafeQueue
import com.niki914.codemode.internal.platformNanoTime
import com.niki914.codemode.internal.runCatchingCancellable
import com.niki914.codemode.internal.tryOrNull
import com.niki914.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

@OptIn(ExperimentalAtomicApi::class)
internal class QuickJsRunner(
    private val json: Json = Json,
    private val codec: QuickJsCodec = QuickJsCodec(json),
) {
    private companion object {
        const val TAG = "niki914_zafiro_QuickJsRunner"
    }

    private class CallSlot(
        val name: String,
        val startNanos: Long,
    ) {
        @Volatile
        var status: CodeModeCallStatus = CodeModeCallStatus.CANCELLED

        @Volatile
        var durationMs: Long = 0L

        fun toRecord(): CodeModeCall = CodeModeCall(name = name, status = status, durationMs = durationMs)
    }

    private sealed interface DoneSignal {
        data class Success(val valueJson: String?, val writesJson: String) : DoneSignal
        data class Failure(val errorJson: String) : DoneSignal
    }

    suspend fun execute(
        code: String,
        tools: List<CodeModeTool>,
        globals: List<CodeModeTool>,
        config: CodeModeSandboxConfig,
        options: CodeModeExecuteOptions,
        jobDispatcher: CoroutineDispatcher,
        parentJob: Job?,
        evalJob: CompletableJob,
        abortedByClose: AtomicBoolean,
        qjsHolder: AtomicReference<QuickJs?>,
    ): CodeModeResult {
        val timeoutMs = options.timeoutMs ?: config.timeoutMs
        val toolsMap = tools.associateBy { it.name }
        val globalsMap = globals.associateBy { it.name }

        val initPayload = codec.buildInitJson(tools, globals, options.store, config)
        val outputQueue = ThreadSafeQueue<CodeModeOutputItem>()
        val callSlots = ThreadSafeQueue<CallSlot>()
        val callIdCounter = AtomicInt(0)
        val doneRef = AtomicReference<DoneSignal?>(null)
        val bridgeBroken = AtomicReference<String?>(null)
        val toolScope = CoroutineScope(SupervisorJob() + jobDispatcher)

        val qjs = QuickJs.create(jobDispatcher)
        qjsHolder.store(qjs)
        try {
            qjs.memoryLimit = config.memoryLimitBytes
            qjs.maxStackSize = config.maxStackSizeBytes
            if (timeoutMs > 0L && timeoutMs < Long.MAX_VALUE) {
                qjs.evaluationTimeoutMillis = timeoutMs
            }

            qjs.function("__qjs_init") { initPayload }
            qjs.function("__qjs_emit") { args ->
                handleEmit(args, outputQueue, doneRef, bridgeBroken, toolScope)
                Unit
            }
            qjs.asyncFunction("__qjs_call") { args ->
                handleCall(
                    args = args,
                    toolsMap = toolsMap,
                    globalsMap = globalsMap,
                    callSlots = callSlots,
                    callIdCounter = callIdCounter,
                    doneRef = doneRef,
                    toolScope = toolScope,
                )
            }

            val runBlock: suspend () -> Unit = {
                qjs.evaluate<Unit>(PreludeSource.SOURCE, filename = PreludeSource.PRELUDE_FILENAME)
                val wrapped = "__qjs_run((async () => {$code\n}))"
                qjs.evaluate<Unit>(wrapped, filename = PreludeSource.SCRIPT_FILENAME)
            }

            val evalFailure: CodeModeError? = try {
                // WHY: run evaluation/timeout on jobDispatcher so TestDispatcher virtual time does not fast-forward real async tool waits.
                withContext(evalJob + jobDispatcher) {
                    if (timeoutMs > 0L && timeoutMs < Long.MAX_VALUE) {
                        withTimeout(timeoutMs) {
                            runBlock()
                        }
                    } else {
                        runBlock()
                    }
                }
                null
            } catch (e: TimeoutCancellationException) {
                if (parentJob != null && !parentJob.isActive) throw e
                CodeModeError(
                    kind = CodeModeErrorKind.TIMEOUT,
                    message = "Execution timed out after $timeoutMs ms",
                )
            } catch (e: QuickJsInterruptedException) {
                if (parentJob != null && !parentJob.isActive) throw CancellationException("Execution cancelled", e)
                if (abortedByClose.load()) {
                    CodeModeError(kind = CodeModeErrorKind.ABORTED, message = "Sandbox closed")
                } else {
                    CodeModeError(
                        kind = CodeModeErrorKind.TIMEOUT,
                        message = "Execution timed out after $timeoutMs ms",
                    )
                }
            } catch (e: QuickJsException) {
                if (doneRef.load() != null) {
                    null
                } else {
                    codec.parseQuickJsException(e)
                }
            } catch (e: CancellationException) {
                if (parentJob != null && !parentJob.isActive) throw e
                if (abortedByClose.load()) {
                    CodeModeError(kind = CodeModeErrorKind.ABORTED, message = "Sandbox closed")
                } else {
                    throw e
                }
            }

            finalizeInterruptedSlots(callSlots)
            val finalOutput = outputQueue.toList()
            val calls = callSlots.toList().map { it.toRecord() }

            bridgeBroken.load()?.let { brokenMessage ->
                return CodeModeResult.Failure(
                    error = CodeModeError(kind = CodeModeErrorKind.SANDBOX, message = brokenMessage),
                    output = finalOutput,
                    calls = calls,
                )
            }

            if (evalFailure != null) {
                return CodeModeResult.Failure(
                    error = evalFailure,
                    output = finalOutput,
                    calls = calls,
                )
            }

            return when (val done = doneRef.load()) {
                is DoneSignal.Success -> codec.buildSuccessResult(
                    valueJson = done.valueJson,
                    writesJson = done.writesJson,
                    output = finalOutput,
                    calls = calls,
                )
                is DoneSignal.Failure -> codec.buildScriptFailureResult(
                    errorJson = done.errorJson,
                    output = finalOutput,
                    calls = calls,
                )
                null -> CodeModeResult.Failure(
                    error = CodeModeError(
                        kind = CodeModeErrorKind.SANDBOX,
                        message = "Script finished without reporting a completion result",
                    ),
                    output = finalOutput,
                    calls = calls,
                )
            }
        } finally {
            qjsHolder.store(null)
            toolScope.cancel()
            tryOrNull { qjs.close() }
        }
    }

    private fun handleEmit(
        args: Array<Any?>,
        outputQueue: ThreadSafeQueue<CodeModeOutputItem>,
        doneRef: AtomicReference<DoneSignal?>,
        bridgeBroken: AtomicReference<String?>,
        toolScope: CoroutineScope,
    ) {
        val kind = args.getOrNull(0) as? String ?: run {
            bridgeBroken.compareAndSet(null, "Sandbox bridge broken: missing emit kind")
            return
        }
        when (kind) {
            "output" -> {
                val subKind = args.getOrNull(1) as? String ?: ""
                val data = args.getOrNull(2) as? String ?: ""
                val mimeType = args.getOrNull(3) as? String ?: ""
                val item = when (subKind) {
                    "image" -> CodeModeOutputItem.Image(data = data, mimeType = mimeType)
                    "console" -> CodeModeOutputItem.Text(text = data, isConsole = true)
                    else -> CodeModeOutputItem.Text(text = data, isConsole = false)
                }
                outputQueue.add(item)
            }

            "done" -> {
                val ok = args.getOrNull(1) as? Boolean
                if (ok == null) {
                    bridgeBroken.compareAndSet(null, "Sandbox bridge broken: malformed done signal")
                    return
                }
                val payload = args.getOrNull(2) as? String
                val writes = args.getOrNull(3) as? String ?: "[]"
                val signal = if (ok) {
                    DoneSignal.Success(valueJson = payload, writesJson = writes)
                } else {
                    DoneSignal.Failure(errorJson = payload ?: "{}")
                }
                if (doneRef.compareAndSet(null, signal)) {
                    // WHY: cancel unawaited tool calls once the script itself has completed.
                    toolScope.cancel()
                }
            }

            else -> {
                bridgeBroken.compareAndSet(null, "Sandbox bridge broken: unknown emit kind '$kind'")
            }
        }
    }

    private suspend fun handleCall(
        args: Array<Any?>,
        toolsMap: Map<String, CodeModeTool>,
        globalsMap: Map<String, CodeModeTool>,
        callSlots: ThreadSafeQueue<CallSlot>,
        callIdCounter: AtomicInt,
        doneRef: AtomicReference<DoneSignal?>,
        toolScope: CoroutineScope,
    ): String? {
        if (doneRef.load() != null) return null
        val kind = args.getOrNull(0) as? String ?: ""
        val name = args.getOrNull(1) as? String ?: ""
        val rawArgsJson = args.getOrNull(2) as? String
        val isTool = kind == "tool"
        val callId = callIdCounter.incrementAndFetch()
        val slot = if (isTool) {
            CallSlot(name = name, startNanos = platformNanoTime()).also { callSlots.add(it) }
        } else {
            null
        }

        val outcome = try {
            withContext(toolScope.coroutineContext) {
                runCatchingCancellable {
                    val target = (if (isTool) toolsMap else globalsMap)[name]
                        ?: throw IllegalStateException("Unknown ${if (isTool) "tool" else "global"} \"$name\"")
                    val parsedArgs = rawArgsJson?.let { json.parseToJsonElement(it) }
                    target.execute(parsedArgs, CodeModeToolContext(toolName = name, callId = callId))
                }.fold(
                    onSuccess = { value ->
                        slot?.status = CodeModeCallStatus.OK
                        slot?.durationMs = elapsedMs(slot.startNanos)
                        codec.encodeSuccessOutcome(value)
                    },
                    onFailure = { e ->
                        slot?.status = CodeModeCallStatus.ERROR
                        slot?.durationMs = elapsedMs(slot.startNanos)
                        when (e) {
                            is CodeModeToolException -> codec.encodeErrorOutcome(e.message, e.properties)
                            else -> {
                                Logger.w(TAG, "Tool '$name' failed: ${e.message}", e)
                                codec.encodeErrorOutcome(
                                    e.message ?: e::class.simpleName ?: "Tool execution failed",
                                    null,
                                )
                            }
                        }
                    },
                )
            }
        } catch (e: CancellationException) {
            slot?.durationMs = elapsedMs(slot.startNanos)
            if (doneRef.load() != null) {
                return null
            }
            throw e
        }
        return outcome
    }

    private fun finalizeInterruptedSlots(callSlots: ThreadSafeQueue<CallSlot>) {
        for (slot in callSlots.toList()) {
            if (slot.status == CodeModeCallStatus.CANCELLED && slot.durationMs == 0L) {
                slot.durationMs = elapsedMs(slot.startNanos)
            }
        }
    }

    private fun elapsedMs(startNanos: Long): Long {
        return ((platformNanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
    }
}
