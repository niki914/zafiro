package com.niki914.zafiro.chat

import com.niki914.logging.Logger
import com.niki914.okia.Okia
import com.niki914.okia.TurnOptions
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.loop.TurnResult
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.zafiro.chat.agentic.stream.LlmStreamEventMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

internal fun Throwable.toUserErrorCode(): LlmErrorCode? {
    return when (this) {
        is LlmConfigRequiredException -> LlmErrorCode.ConfigRequired
        is IllegalStateException -> LlmErrorCode.TurnConflict
        else -> null
    }
}

internal fun Throwable.eventTypeName(): String = this::class.simpleName ?: "Throwable"

@OptIn(ExperimentalTime::class)
internal class LlmStreamPipeline {
    private companion object {
        const val LOG_TAG = "niki914_zafiro_LlmStreamPipeline"

        // WHY: per-turn misses within 1024 tokens are treated as cache-breakpoint granularity noise (matches pi).
        const val CACHE_NOISE_FLOOR_TOKENS = 1024L
    }

    private val turnActiveFlow = MutableStateFlow(false)
    val turnActive: StateFlow<Boolean> get() = turnActiveFlow

    // WHY: session-scoped segment hooks outlive a single turn, so they emit through the currently active turn channel.
    @Volatile
    var currentChannel: SendChannel<LlmStreamEvent>? = null
        private set

    suspend fun execute(
        session: Okia,
        query: String,
        images: List<ContentBlock.Image>,
        systemPrompt: String,
        channel: SendChannel<LlmStreamEvent>,
    ) {
        currentChannel = channel
        turnActiveFlow.value = true
        val startedAtMs = Clock.System.now().toEpochMilliseconds()
        var streamErrorReported = false
        var streamTerminated = false
        var firstFrameLogged = false

        suspend fun emit(event: LlmStreamEvent) {
            if (event is LlmStreamEvent.Error) streamErrorReported = true
            if (event is LlmStreamEvent.Error || event is LlmStreamEvent.Completed) {
                streamTerminated = true
            }
            channel.send(event)
        }

        try {
            Logger.i(
                LOG_TAG,
                "round started queryLength=${query.length} isUnlocked=${currentRuntimePlatformHooks().isDeviceUnlocked()}"
            )
            val result = try {
                session.send(
                    text = query,
                    images = images,
                    options = TurnOptions(systemPrompt = systemPrompt),
                ) { event ->
                    val mapped = LlmStreamEventMapper.map(event, startedAtMs)
                    if (event is TurnEvent.TurnCompleted) {
                        logCacheAccounting(event.message)
                    }
                    mapped?.let {
                        if (!firstFrameLogged && it is LlmStreamEvent.TextDelta) {
                            firstFrameLogged = true
                            Logger.i(
                                LOG_TAG,
                                "first frame elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs} " +
                                        "charsPerSecond=${it.charsPerSecond}"
                            )
                        }
                        if (it is LlmStreamEvent.Error && !streamErrorReported) {
                            Logger.e(
                                LOG_TAG,
                                "stream error stage=session_event code=${it.code} " +
                                        "errorType=${it.throwable?.eventTypeName() ?: "OkiaEvent"} " +
                                        "message=${it.message} " +
                                        "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
                            )
                        }
                        emit(it)
                    }
                }
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) {
                    throw throwable
                }
                if (!streamErrorReported) {
                    Logger.e(
                        LOG_TAG,
                        "stream error stage=send code=${throwable.toUserErrorCode()} " +
                                "errorType=${throwable.eventTypeName()} " +
                                "message=${throwable.message} " +
                                "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
                    )
                    emit(
                        LlmStreamEvent.Error(
                            message = throwable.message?.trim()?.ifEmpty { null },
                            throwable = throwable,
                            code = throwable.toUserErrorCode(),
                        )
                    )
                }
                null
            }

            if (result is TurnResult.Failed && !streamErrorReported) {
                val error = result.error
                Logger.e(
                    LOG_TAG,
                    "stream failed by TurnResult code=${error.code} " +
                            "message=${error.message} " +
                            "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
                )
                emit(
                    LlmStreamEvent.Error(
                        message = error.message.trim().ifEmpty { null },
                        throwable = error.cause,
                        code = RetryableErrorClassifier.classify(error),
                    )
                )
            }

            if (!streamTerminated && result !is TurnResult.Aborted) {
                Logger.w(
                    LOG_TAG,
                    "stream ended without terminal event, emitting guard error " +
                            "resultType=${result?.let { it::class.simpleName } ?: "null"} " +
                            "elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
                )
                emit(LlmStreamEvent.Error(message = null, code = null))
            }
            if (!streamErrorReported) {
                Logger.i(
                    LOG_TAG,
                    "round completed elapsedMs=${Clock.System.now().toEpochMilliseconds() - startedAtMs}"
                )
            }
        } finally {
            currentChannel = null
            turnActiveFlow.value = false
        }
    }

    // WHY: per-engine cache baseline; providers that never report cache activity never report misses.
    private var lastPromptTokens: Long? = null
    private var lastRequestAtMs = 0L
    private var everReportedCache = false

    private fun logCacheAccounting(message: AssistantMessage) {
        val usage = message.usage ?: return
        val promptTokens = usage.inputTokens + usage.cacheReadTokens + usage.cacheWriteTokens
        if (promptTokens <= 0) return

        val nowMs = Clock.System.now().toEpochMilliseconds()
        val cacheActive = usage.cacheReadTokens + usage.cacheWriteTokens > 0
        val prevPrompt = lastPromptTokens
        // WHY: missed is null on the first request (no baseline), 0 when within noise floor, or >0 for recomputed cached tokens.
        val missed = if (prevPrompt != null && (cacheActive || everReportedCache)) {
            (minOf(prevPrompt, promptTokens) - usage.cacheReadTokens)
                .coerceAtLeast(0L)
                .takeIf { it > CACHE_NOISE_FLOOR_TOKENS }
                ?: 0L
        } else {
            null
        }
        Logger.i(
            LOG_TAG,
            "cache prompt=$promptTokens nonCached=${usage.inputTokens} " +
                    "read=${usage.cacheReadTokens} write=${usage.cacheWriteTokens} " +
                    "output=${usage.outputTokens} " +
                    "missed=${missed?.toString() ?: "-"} " +
                    "idleMs=${if (prevPrompt != null) nowMs - lastRequestAtMs else 0}"
        )
        everReportedCache = everReportedCache || cacheActive
        lastPromptTokens = promptTokens
        lastRequestAtMs = nowMs
    }
}
