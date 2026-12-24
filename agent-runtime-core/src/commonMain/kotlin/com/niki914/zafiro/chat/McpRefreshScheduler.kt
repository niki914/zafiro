package com.niki914.zafiro.chat

import com.niki914.logging.Logger
import com.niki914.okia.Okia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// WHY: desired/success signatures stay separate so failed or partial refreshes are retried on later schedule() calls.
// WHY: OKIA refreshMcpTools has no per-server entry point, so retries always refresh all servers.
@OptIn(ExperimentalAtomicApi::class, ExperimentalTime::class)
internal class McpRefreshScheduler(private val scope: CoroutineScope) {

    private val logTag = "niki914_zafiro_McpRefreshScheduler"

    @Volatile
    private var desiredSignature: String? = null

    @Volatile
    private var successSignature: String? = null

    private val inFlight = AtomicBoolean(false)

    // WHY: force bypasses signature deduplication for session switches while still coalescing concurrent refreshes.
    fun schedule(session: Okia, signature: String, force: Boolean = false) {
        desiredSignature = signature
        if (!force && signature == successSignature) return
        if (inFlight.load()) return
        launchRefresh(session, signature)
    }

    fun reset() {
        desiredSignature = null
        successSignature = null
        inFlight.store(false)
    }

    private fun launchRefresh(session: Okia, signature: String) {
        if (!inFlight.compareAndSet(expectedValue = false, newValue = true)) return
        scope.launch {
            try {
                var attempt = 0
                var currentSession = session
                var currentSignature = signature
                while (true) {
                    val startedAtMs = Clock.System.now().toEpochMilliseconds()
                    val result = try {
                        currentSession.refreshMcpTools()
                    } catch (throwable: Throwable) {
                        if (throwable is CancellationException) throw throwable
                        attempt++
                        Logger.e(
                            logTag,
                            "mcp refresh failed attempt=$attempt " +
                                    "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs} " +
                                    "errorType=${throwable::class.simpleName} message=${throwable.message}"
                        )
                        val backoffMs = backoffMs(attempt, throwable)
                        if (backoffMs == null) break
                        delay(backoffMs)
                        null
                    }
                    if (result != null) {
                        if (result.failedServers.isEmpty()) {
                            successSignature = currentSignature
                            Logger.i(
                                logTag,
                                "mcp refresh done elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs} " +
                                        "refreshed=${result.refreshedServers.joinToString(",") { "\"$it\"" }}"
                            )
                            attempt = 0
                        } else {
                            // WHY: partial failures do not advance successSignature so failed servers are not skipped indefinitely.
                            attempt++
                            Logger.e(
                                logTag,
                                "mcp refresh partial failed attempt=$attempt " +
                                        "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs} " +
                                        "failed=${result.failedServers.joinToString(",") { "\"$it\"" }}"
                            )
                            val backoffMs = backoffMs(attempt, null)
                            if (backoffMs == null) break
                            delay(backoffMs)
                        }
                    }
                    // WHY: re-check desiredSignature after each attempt so config changes during an in-flight refresh are not lost.
                    val latestDesired = desiredSignature
                    if (latestDesired != null && latestDesired == successSignature) break
                    if (latestDesired != null) currentSignature = latestDesired
                }
            } finally {
                inFlight.store(false)
            }
        }
    }

    private fun backoffMs(attempt: Int, throwable: Throwable?): Long? {
        val message = throwable?.message.orEmpty()
        return when {
            message.contains("closed") -> null
            message.contains("active turn") -> when (attempt) {
                1 -> 500L
                2 -> 500L
                3 -> 1_000L
                else -> null
            }

            else -> when (attempt) {
                1 -> 1_000L
                2 -> 3_000L
                else -> null
            }
        }
    }
}
