package com.niki914.dexcompiler

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import android.os.TransactionTooLargeException
import com.niki914.dexcompiler.ipc.CompileIpcCodec
import com.niki914.dexcompiler.ipc.DexCompilerService
import com.niki914.dexcompiler.ipc.IDexCompilerService
import com.niki914.logging.Logger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class AndroidDexCompiler(
    context: Context,
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    private val bindTimeoutMs: Long = DEFAULT_BIND_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : DexCompiler {
    private val appContext = context.applicationContext

    override val toolchainFingerprint: String by lazy {
        DexCompiler.readAssetFingerprint(appContext)
    }
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val mutex = Mutex()

    @Volatile
    private var service: IDexCompilerService? = null
    private var activeConnection: ServiceConnection? = null
    private var idleReclaimJob: Job? = null
    private val warmUpInFlight = AtomicBoolean(false)

    override fun warmUp() {
        if (service != null) {
            scheduleIdleReclaim()
            return
        }
        if (!warmUpInFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                mutex.withLock {
                    val remote = ensureBoundLocked() ?: return@withLock
                    try {
                        remote.warmUp()
                    } catch (e: RemoteException) {
                        Logger.w(TAG, "Remote warmUp failed", e)
                        unbindLocked()
                    }
                    scheduleIdleReclaimLocked()
                }
            } finally {
                warmUpInFlight.set(false)
            }
        }
    }

    override suspend fun compile(sources: Map<String, String>): CompileResult =
        withContext(ioDispatcher) {
            mutex.withLock {
                idleReclaimJob?.cancel()
                idleReclaimJob = null
                val startNs = System.nanoTime()
                val totalLines = sources.values.sumOf { content ->
                    if (content.isEmpty()) 0 else content.count { it == '\n' } + 1
                }
                val remote = ensureBoundLocked()
                if (remote == null) {
                    return@withLock ipcFailure(
                        message = "Failed to bind :compiler service within ${bindTimeoutMs}ms",
                        startNs = startNs,
                        sourceFiles = sources.size,
                        totalLines = totalLines
                    )
                }
                try {
                    val request = CompileIpcCodec.encodeRequest(sources)
                    val response = remote.compile(request)
                    CompileIpcCodec.decodeResult(response)
                } catch (e: TransactionTooLargeException) {
                    // WHY: Binder payloads cap ~1MB while sources allow 512KB UTF-16; report as compile failure instead of an opaque IPC error.
                    ipcFailure(
                        message = "Sources too large for Binder transport; split the bundle or reduce total source size",
                        startNs = startNs,
                        sourceFiles = sources.size,
                        totalLines = totalLines
                    )
                } catch (e: RemoteException) {
                    Logger.w(TAG, "Remote compile failed", e)
                    unbindLocked()
                    ipcFailure(
                        message = "Compiler process IPC failure: ${e.message ?: e.javaClass.simpleName}",
                        startNs = startNs,
                        sourceFiles = sources.size,
                        totalLines = totalLines
                    )
                } finally {
                    scheduleIdleReclaimLocked()
                }
            }
        }

    override fun release() {
        scope.launch {
            mutex.withLock {
                unbindLocked()
            }
        }
    }

    private suspend fun ensureBoundLocked(): IDexCompilerService? {
        service?.let { existing ->
            if (existing.asBinder().isBinderAlive) return existing
            unbindLocked()
        }

        val connected = CompletableDeferred<IDexCompilerService?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                // WHY: a callback arriving after bind timeout/unbind must not resurrect an orphaned connection that idle reclaim can never reach.
                if (activeConnection !== this) {
                    try {
                        appContext.unbindService(this)
                    } catch (e: IllegalArgumentException) {
                        Logger.d(TAG, "Stale connection already unbound: ${e.message}")
                    }
                    return
                }
                val proxy = IDexCompilerService.Stub.asInterface(binder)
                service = proxy
                connected.complete(proxy)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (activeConnection !== this) return
                service = null
                if (!connected.isCompleted) connected.complete(null)
            }

            override fun onBindingDied(name: ComponentName?) {
                if (activeConnection !== this) return
                service = null
                if (!connected.isCompleted) connected.complete(null)
            }
        }

        val intent = Intent(appContext, DexCompilerService::class.java)
        val bound = try {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Logger.e(TAG, "Failed to bind DexCompilerService", e)
            false
        }
        if (!bound) {
            return null
        }
        activeConnection = connection

        val resolved = withTimeoutOrNull(bindTimeoutMs) { connected.await() }
        if (resolved == null) {
            unbindLocked()
        }
        return resolved
    }

    private fun scheduleIdleReclaim() {
        scope.launch {
            mutex.withLock {
                scheduleIdleReclaimLocked()
            }
        }
    }

    private fun scheduleIdleReclaimLocked() {
        idleReclaimJob?.cancel()
        if (idleTimeoutMs <= 0L || activeConnection == null) return
        idleReclaimJob = scope.launch {
            delay(idleTimeoutMs)
            mutex.withLock {
                if (activeConnection != null) {
                    Logger.i(TAG, "Compiler idle for ${idleTimeoutMs}ms; unbinding :compiler")
                    unbindLocked()
                }
            }
        }
    }

    private fun unbindLocked() {
        idleReclaimJob?.cancel()
        idleReclaimJob = null
        val conn = activeConnection
        activeConnection = null
        service = null
        if (conn != null) {
            try {
                appContext.unbindService(conn)
            } catch (e: IllegalArgumentException) {
                Logger.d(TAG, "Service already unbound: ${e.message}")
            }
        }
    }

    private fun ipcFailure(
        message: String,
        startNs: Long,
        sourceFiles: Int,
        totalLines: Int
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
        metrics = CompileMetrics(
            totalMs = (System.nanoTime() - startNs) / 1_000_000L,
            ecjMs = 0L,
            d8Ms = 0L,
            sourceFiles = sourceFiles,
            totalLines = totalLines,
            dexBytes = 0,
            coldStart = true
        )
    )

    companion object {
        private const val TAG = "niki914_zafiro_AndroidDexCompiler"
        const val DEFAULT_IDLE_TIMEOUT_MS = 120_000L
        const val DEFAULT_BIND_TIMEOUT_MS = 10_000L
    }
}
