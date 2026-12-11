package com.niki914.zafiro.chat.agentic.python

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import com.niki914.logging.Logger
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.chat.agentic.python.PyRuntime.exec
import com.niki914.zafiro.chat.agentic.python.PyRuntime.kill
import com.niki914.zafiro.chat.agentic.python.PyRuntime.warmUp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

class PythonWorkerUnavailableException(
    reason: String? = null,
) : IllegalStateException(
    if (reason.isNullOrBlank()) {
        "Python worker is not connected"
    } else {
        "Python worker unavailable: $reason"
    }
)

data class PyExecOutput(
    val output: String,
    val file: File?,
    val timedOut: Boolean,
)

// WHY: two-layer timeout—ping() probes for a stuck interpreter before exec(), and exec() uses timeoutMs + 2s grace to catch native GIL deadlocks.
// WHY: Binder calls are dispatched on Dispatchers.IO so withTimeout cancels at the withContext boundary while the blocked Binder thread waits for worker death.
object PyRuntime {

    private const val LOG_TAG = "niki914_zafiro_PyRuntime"

    // WHY: 30s ping timeout matches the worker's cold-start init budget so slow devices are not misdiagnosed as stuck.
    private const val PING_TIMEOUT_MS = 30_000L
    private const val EXEC_GRACE_MS = 2_000L
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val PROCESS_DIE_SETTLE_MS = 200L

    private val connectionMutex = Mutex()

    @Volatile
    private var service: IPythonWorkerService? = null

    // WHY: each bind allocates a fresh ServiceConnection so stale callbacks cannot complete a newer bind deferred.
    @Volatile
    private var activeConnection: ServiceConnection? = null

    @Volatile
    private var lastConnectFailure: String? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    internal var testService: IPythonWorkerService? = null

    @Volatile
    internal var pingTimeoutMsOverride: Long? = null

    internal fun resetForTest() {
        testService = null
        pingTimeoutMsOverride = null
        pythonUsed = false
        terminatePending = false
        activeExecCount.set(0)
        service = null
        activeConnection = null
        lastConnectFailure = null
        appContext = null
    }

    @Volatile
    private var pythonUsed = false

    // WHY: records kill() intent during reconnect when activeExecCount > 0 so killAndReconnect aborts the fresh worker instead of letting in-flight exec continue.
    @Volatile
    private var terminatePending = false

    private val activeExecCount = AtomicInteger(0)

    private val deathRecipient = IBinder.DeathRecipient {
        service = null
    }

    suspend fun warmUp() {
        ensureConnected()
        // WHY: Python.start runs asynchronously on the worker HandlerThread; warmUp leaves unready workers to exec's reconnect path instead of killing during cold start.
        val svc = testService ?: service ?: return
        if (!isHealthy(svc)) {
            return
        }
    }

    suspend fun exec(code: String, timeoutMs: Long): PyExecOutput {
        pythonUsed = true
        activeExecCount.incrementAndGet()
        val startedAtMs = System.currentTimeMillis()
        Logger.i(LOG_TAG, "python exec start codeLength=${code.length} timeoutMs=$timeoutMs")
        try {
            return execInternal(code, timeoutMs).also { result ->
                Logger.i(
                    LOG_TAG,
                    "python exec done codeLength=${code.length} outputLength=${result.output.length} " +
                            "file=${result.file?.path} timedOut=${result.timedOut} " +
                            "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Logger.w(
                LOG_TAG,
                "python exec failed codeLength=${code.length} " +
                        "errorType=${error::class.simpleName} message=${error.message} " +
                        "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
            throw error
        } finally {
            activeExecCount.decrementAndGet()
        }
    }

    private suspend fun execInternal(code: String, timeoutMs: Long): PyExecOutput {
        ensureConnected()
        var svc = testService ?: service ?: throw PythonWorkerUnavailableException(lastConnectFailure)
        if (!isHealthy(svc)) {
            killAndReconnect()
            svc = testService ?: service ?: throw PythonWorkerUnavailableException(lastConnectFailure)
            // WHY: verify health after reconnect so a cold-starting worker fails fast instead of triggering a kill-reconnect loop.
            if (!isHealthy(svc)) {
                throw PythonWorkerUnavailableException(lastConnectFailure)
            }
        }
        return execOn(svc, code, timeoutMs)
    }

    suspend fun kill() {
        if (!pythonUsed) return
        pythonUsed = false
        Logger.i(LOG_TAG, "python worker kill activeExecCount=${activeExecCount.get()}")
        val target = testService ?: service
        service = null
        if (target == null) {
            if (activeExecCount.get() > 0) {
                terminatePending = true
            }
            return
        }
        try {
            withContext(Dispatchers.IO) { target.kill() }
        } catch (_: Throwable) {
            // WHY: target.kill() terminates the remote process mid-Binder transaction.
        }
    }

    private fun pingTimeoutMs(): Long = pingTimeoutMsOverride ?: PING_TIMEOUT_MS

    private suspend fun isHealthy(svc: IPythonWorkerService): Boolean =
        withTimeoutOrNull(pingTimeoutMs()) {
            try {
                withContext(Dispatchers.IO) { svc.ping() } != null
            } catch (_: Exception) {
                false
            }
        } ?: false

    private suspend fun execOn(
        svc: IPythonWorkerService,
        code: String,
        timeoutMs: Long,
    ): PyExecOutput {
        try {
            val result = withTimeout(timeoutMs + EXEC_GRACE_MS) {
                withContext(Dispatchers.IO) { svc.exec(code, timeoutMs) }
            }
            return consume(result)
        } catch (e: TimeoutCancellationException) {
            killAndReconnect()
            throw e
        } catch (e: RemoteException) {
            service = null
            throw PythonWorkerUnavailableException(lastConnectFailure)
        }
    }

    private fun consume(result: PyExecResult): PyExecOutput {
        val file = result.filePath?.takeIf { it.isNotEmpty() }?.let(::File)
        val output = when {
            file != null && file.exists() -> {
                // WHY: reads full file into memory because worker output is already bounded at the source.
                file.readText(Charsets.UTF_8)
            }

            result.inlineText != null -> result.inlineText
            else -> ""
        }
        return PyExecOutput(
            output = output,
            file = file?.takeIf { it.exists() },
            timedOut = result.status == PyExecResult.Status.TIMEOUT,
        )
    }

    suspend fun restart() {
        Logger.i(LOG_TAG, "python worker restart requested")
        killAndReconnect()
        if (testService == null && service == null) {
            throw PythonWorkerUnavailableException(lastConnectFailure)
        }
    }

    private suspend fun ensureConnected() {
        if (testService != null || service != null) return
        connectionMutex.withLock {
            if (testService != null || service != null) return
            val context = ContextProvider.awaitOrNull(CONNECT_TIMEOUT_MS.milliseconds)?.applicationContext
            if (context == null) {
                lastConnectFailure = "context timeout ${CONNECT_TIMEOUT_MS}ms"
                Logger.w(LOG_TAG, "context timeout ${CONNECT_TIMEOUT_MS}ms")
                return
            }
            appContext = context
            bindLocked(context)
        }
    }

    private suspend fun bindLocked(ctx: Context) {
        unbindLocked(ctx)
        // WHY: create deferred before bindService so an immediate onServiceConnected callback completes this attempt's deferred.
        val deferred = CompletableDeferred<IBinder?>()
        val conn = newConnection(deferred)
        val bindAccepted = runCatchingCancellable {
            ctx.bindService(
                Intent(ctx, PythonWorkerService::class.java),
                conn,
                Context.BIND_AUTO_CREATE
            )
        }.onFailure { e ->
            Logger.w(LOG_TAG, "bindService rejected: ${e.message}")
        }.getOrDefault(false)
        if (!bindAccepted) {
            lastConnectFailure = "bindService rejected"
            service = null
            return
        }
        activeConnection = conn
        val binder = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { deferred.await() }
        if (binder == null) {
            lastConnectFailure = "connect timeout ${CONNECT_TIMEOUT_MS}ms"
            Logger.w(LOG_TAG, "python worker connect timeout")
            unbindLocked(ctx)
            service = null
            return
        }
        service = IPythonWorkerService.Stub.asInterface(binder)
        lastConnectFailure = null
    }

    private fun newConnection(deferred: CompletableDeferred<IBinder?>): ServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                try {
                    binder?.linkToDeath(deathRecipient, 0)
                } catch (e: RemoteException) {
                    Logger.w(LOG_TAG, "linkToDeath failed: ${e.message}")
                }
                deferred.complete(binder)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }

    private fun unbindLocked(ctx: Context) {
        val current = activeConnection ?: return
        activeConnection = null
        try {
            ctx.unbindService(current)
        } catch (e: IllegalArgumentException) {
            // WHY: unbindService throws IllegalArgumentException if the connection was never bound.
            Logger.d(LOG_TAG, "unbind ignored: ${e.message}")
        }
    }

    private suspend fun killAndReconnect() {
        Logger.w(LOG_TAG, "python worker kill & reconnect")
        // WHY: keep pythonUsed true across reconnect so a subsequent kill() still terminates the in-flight exec.
        val target = testService ?: service
        service = null
        if (target != null) {
            try {
                withContext(Dispatchers.IO) { target.kill() }
            } catch (e: RemoteException) {
                Logger.d(LOG_TAG, "kill skipped (process already gone): ${e.message}")
            }
        }
        if (testService != null) return
        connectionMutex.withLock {
            delay(PROCESS_DIE_SETTLE_MS)
            val context = appContext
                ?: ContextProvider.awaitOrNull(CONNECT_TIMEOUT_MS.milliseconds)?.applicationContext
            if (context == null) {
                lastConnectFailure = "context timeout ${CONNECT_TIMEOUT_MS}ms"
                Logger.w(LOG_TAG, "context timeout ${CONNECT_TIMEOUT_MS}ms")
                return
            }
            appContext = context
            bindLocked(context)
            if (terminatePending) {
                terminatePending = false
                val fresh = service
                service = null
                fresh?.let {
                    try {
                        withContext(Dispatchers.IO) { it.kill() }
                    } catch (_: Throwable) {
                    }
                }
                Logger.w(LOG_TAG, "python worker terminated during reconnect")
                throw CancellationException("Python worker terminated during reconnect")
            }
        }
    }
}
