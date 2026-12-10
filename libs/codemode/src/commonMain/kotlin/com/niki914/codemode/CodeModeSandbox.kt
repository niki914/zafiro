package com.niki914.codemode

import com.dokar.quickjs.QuickJs
import com.niki914.codemode.internal.tryOrNull
import com.niki914.codemode.runtime.QuickJsRunner
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

@OptIn(ExperimentalAtomicApi::class)
class CodeModeSandbox(
    tools: List<CodeModeTool> = emptyList(),
    globals: List<CodeModeTool> = emptyList(),
    private val config: CodeModeSandboxConfig = CodeModeSandboxConfig(),
    private val jobDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val stateMutex = Mutex()
    private val toolsByName = linkedMapOf<String, CodeModeTool>()
    private val globalsByName = linkedMapOf<String, CodeModeTool>()
    private val inFlight = linkedMapOf<Long, ActiveExecution>()
    private val executionIds = AtomicLong(0L)
    private val closed = AtomicBoolean(false)
    private val runner = QuickJsRunner()

    private class ActiveExecution(
        val evalJob: CompletableJob,
        val abortedByClose: AtomicBoolean,
        val qjsHolder: AtomicReference<QuickJs?>,
    )

    init {
        for (tool in tools) {
            require(!toolsByName.containsKey(tool.name)) { "Tool \"${tool.name}\" is already registered" }
            toolsByName[tool.name] = tool
        }
        validateGlobals(globals)
        for (global in globals) {
            globalsByName[global.name] = global
        }
    }

    suspend fun registerTool(tool: CodeModeTool) {
        stateMutex.withLock {
            require(!toolsByName.containsKey(tool.name)) { "Tool \"${tool.name}\" is already registered" }
            toolsByName[tool.name] = tool
        }
    }

    suspend fun unregisterTool(name: String): Boolean {
        return stateMutex.withLock {
            toolsByName.remove(name) != null
        }
    }

    suspend fun registeredTools(): List<CodeModeTool> {
        return stateMutex.withLock { toolsByName.values.toList() }
    }

    fun registeredGlobals(): List<CodeModeTool> = globalsByName.values.toList()

    suspend fun executeSource(
        source: String,
        options: CodeModeExecuteOptions = CodeModeExecuteOptions(),
    ): CodeModeResult {
        val parsed = parseCodemodeSource(source)
        val mergedOptions = options.copy(
            timeoutMs = parsed.options.timeoutMs?.toLong() ?: options.timeoutMs,
        )
        return execute(parsed.code, mergedOptions)
    }

    suspend fun execute(
        code: String,
        options: CodeModeExecuteOptions = CodeModeExecuteOptions(),
    ): CodeModeResult {
        check(!closed.load()) { "Sandbox is closed" }

        val snapshotTools: List<CodeModeTool>
        val executionId = executionIds.incrementAndFetch()
        val abortedByClose = AtomicBoolean(false)
        val qjsHolder = AtomicReference<QuickJs?>(null)
        val parentJob = currentCoroutineContext()[Job]
        val evalJob = Job(parent = parentJob)

        stateMutex.withLock {
            check(!closed.load()) { "Sandbox is closed" }
            snapshotTools = toolsByName.values.toList()
            inFlight[executionId] = ActiveExecution(
                evalJob = evalJob,
                abortedByClose = abortedByClose,
                qjsHolder = qjsHolder,
            )
        }

        try {
            return runner.execute(
                code = code,
                tools = snapshotTools,
                globals = globalsByName.values.toList(),
                config = config,
                options = options,
                jobDispatcher = jobDispatcher,
                parentJob = parentJob,
                evalJob = evalJob,
                abortedByClose = abortedByClose,
                qjsHolder = qjsHolder,
            )
        } finally {
            evalJob.complete()
            withContext(NonCancellable) {
                stateMutex.withLock {
                    inFlight.remove(executionId)
                }
            }
        }
    }

    suspend fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        val executions = stateMutex.withLock { inFlight.values.toList() }
        for (execution in executions) {
            execution.abortedByClose.store(true)
            tryOrNull { execution.qjsHolder.load()?.interruptEvaluation() }
            execution.evalJob.cancel()
        }
        for (execution in executions) {
            execution.evalJob.join()
        }
    }

    private companion object {
        val IDENTIFIER_REGEX = Regex("^[A-Za-z_$][A-Za-z0-9_$]*$")
        val RESERVED_GLOBALS = setOf(
            "tools",
            "ALL_TOOLS",
            "console",
            "text",
            "image",
            "exit",
            "globalThis",
            "store",
            "load",
        )

        fun validateGlobals(globals: List<CodeModeTool>) {
            val names = hashSetOf<String>()
            val namespaces = hashSetOf<String>()
            for (global in globals) {
                val parts = global.name.split('.')
                require(parts.size <= 2 && parts.all { IDENTIFIER_REGEX.matches(it) } && parts[0] !in RESERVED_GLOBALS) {
                    "Invalid global name \"${global.name}\""
                }
                require(names.add(global.name)) { "Global \"${global.name}\" is already registered" }
                if (parts.size == 2) {
                    namespaces.add(parts[0])
                }
            }
            for (namespace in namespaces) {
                require(namespace !in names) { "Global \"$namespace\" conflicts with the namespace \"$namespace\"" }
            }
        }
    }
}
