package com.niki914.okia.loop

import com.niki914.okia.error.CallbackException
import com.niki914.okia.error.LLMError
import com.niki914.okia.error.LLMErrorCode
import com.niki914.okia.error.RequestAuthException
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.HttpRequestHolder
import com.niki914.okia.hooks.InputHolder
import com.niki914.okia.hooks.SegmentBoundaryHolder
import com.niki914.okia.hooks.SerializationHolder
import com.niki914.okia.hooks.ToolCallHolder
import com.niki914.okia.hooks.ToolResultHolder
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.message.Usage
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolExecutor
import com.niki914.okia.tooling.ToolExposure
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.SseLine
import com.niki914.okia.transport.StreamResponse
import com.niki914.okia.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

internal class RealAgentLoop : AgentLoop {

    override suspend fun run(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit
    ): TurnResult {
        onEvent(TurnEvent.TurnStarted(request.input))

        // WHY: beforeInput rewrites the request history projection only; TurnStarted still carries the original input and the tree is unchanged.
        val inputHolder = InputHolder(request.input)
        hookStep(request, onEvent, "beforeInput") { it.beforeInput(inputHolder) }?.let { return it }
        val baseHistory = if (inputHolder.text != request.input) {
            replaceLastUserText(request.history, inputHolder.text)
        } else {
            request.history
        }
        hookStep(request, onEvent, "afterInput") { it.afterInput(inputHolder) }?.let { return it }

        val history = baseHistory.toMutableList()

        while (true) {
            val assistant = when (val outcome = runSegment(request, onEvent, history)) {
                is SegmentOutcome.Finished -> return outcome.result
                is SegmentOutcome.Success -> outcome.assistant
            }

            request.onCommit(listOf(Message.Assistant(assistant)))
            history += Message.Assistant(assistant)

            // WHY: truncated (Length) tool calls are never executed; paired Failure outcomes still commit so history stays protocol-valid and UI does not hang.
            val toolCalls = assistant.content.filterIsInstance<ContentBlock.ToolCall>()
            if (assistant.stopReason == StopReason.Length && toolCalls.isNotEmpty()) {
                failUnexecutedToolCalls(request, onEvent, assistant, toolCalls)
            } else if (toolCalls.isNotEmpty()) {
                when (val toolOutcome = executeTools(request, onEvent, assistant, toolCalls)) {
                    is ToolExecutionOutcome.Failure -> return toolOutcome.result
                    is ToolExecutionOutcome.Success -> {
                        history += toolOutcome.messages
                    }
                }
                val boundary = SegmentBoundaryHolder(history.toList(), assistant)
                hookStep(request, onEvent, "beforeNextSegment") {
                    it.beforeNextSegment(boundary)
                }?.let { return it }
                if (boundary.appendedMessages.isNotEmpty()) {
                    request.onCommit(boundary.appendedMessages)
                    history += boundary.appendedMessages
                }
                continue
            }

            val reason = when (assistant.stopReason) {
                StopReason.Length -> CompletionReason.Length
                else -> CompletionReason.Stop
            }
            onEvent(TurnEvent.TurnCompleted(assistant))
            return TurnResult.Completed(reason)
        }
    }

    private suspend fun failUnexecutedToolCalls(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        assistant: AssistantMessage,
        toolCalls: List<ContentBlock.ToolCall>,
    ) {
        val plans = toolCalls.map { call ->
            val message = truncatedToolCallMessage(call.name)
            Plan(
                toolCall = call,
                holder = null,
                executor = null,
                context = null,
                outcome = ToolCallOutcome.Failure(message = message, content = message),
            )
        }
        commitToolOutcomes(request, onEvent, assistant, plans, executedOutcomes = emptyMap())
    }

    // WHY: turn-level retries rebuild the request from unchanged history and discard partial state; nothing is committed until stream completion.
    private suspend fun runSegment(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        history: List<Message>
    ): SegmentOutcome {
        val turnPolicy = request.options.turnRetryPolicy
        val turnMax = turnPolicy?.maxAttempts ?: 0
        var turnAttempt = 0

        while (true) {
            val state = StreamState(request.repetitionConfig)
            val segment = turnAttempt + 1
            val segmentStartedAtMs = System.currentTimeMillis()

            val httpRequest = runCatchingCancellable {
                // WHY: snapshot tools from toolRegistry on every segment attempt so external MCP/config updates take effect between segments.
                val serializationHolder = SerializationHolder(
                    request.snapshot.copy(
                        tools = request.toolRegistry.snapshot()
                            .map { it.descriptor }
                            .filter { it.exposure != ToolExposure.Collapsed }),
                    history
                )
                hookStep(request, onEvent, "beforeSerialization") {
                    it.beforeSerialization(serializationHolder)
                }?.let { return SegmentOutcome.Finished(it) }
                // WHY: copy mutable history via toList() so protocolMapper and hooks cannot observe later loop mutations.
                val built = request.protocolMapper.buildRequest(
                    serializationHolder.snapshot,
                    serializationHolder.history.toList()
                )
                hookStep(request, onEvent, "afterSerialization") {
                    it.afterSerialization(serializationHolder, built)
                }?.let { return SegmentOutcome.Finished(it) }
                built
            }.getOrElse { e ->
                return SegmentOutcome.Finished(
                    fail(
                        request,
                        onEvent,
                        state,
                        if (e is RequestAuthException) {
                            LLMError(LLMErrorCode.Auth, e.userMessage, e)
                        } else LLMError(LLMErrorCode.Parse, "request build failed", e)
                    )
                )
            }

            when (val send = sendWithTransportRetry(request, onEvent, httpRequest, segment)) {
                is SendResult.Failed -> {
                    if (send.finalized) {
                        return SegmentOutcome.Finished(TurnResult.Failed(send.error))
                    }
                    if (send.error.code.isRetryable && turnAttempt < turnMax) {
                        turnAttempt++
                        val delay = turnPolicy!!.delayMs(turnAttempt)
                        onEvent(
                            TurnEvent.RetryScheduled(
                                turnAttempt, turnMax, delay, "segment ${send.error.code.name}"
                            )
                        )
                        delay(delay)
                        continue
                    }
                    return SegmentOutcome.Finished(
                        fail(
                            request,
                            onEvent,
                            state,
                            exhaustedError(send.error, turnPolicy != null)
                        )
                    )
                }

                is SendResult.Ok -> {
                    try {
                        val assistant = collectEvents(request, onEvent, send.response.lines, state)
                        request.requestLogger?.completed(
                            segment,
                            send.attempt,
                            System.currentTimeMillis() - segmentStartedAtMs,
                            assistant.stopReason?.name,
                            false
                        )
                        return SegmentOutcome.Success(assistant)
                    } catch (e: StreamTerminated) {
                        request.requestLogger?.completed(
                            segment,
                            send.attempt,
                            System.currentTimeMillis() - segmentStartedAtMs,
                            null,
                            true
                        )
                        if (e.error.code.isRetryable && turnAttempt < turnMax) {
                            turnAttempt++
                            val delay = turnPolicy!!.delayMs(turnAttempt)
                            onEvent(
                                TurnEvent.RetryScheduled(
                                    turnAttempt, turnMax, delay, "stream ${e.error.code.name}"
                                )
                            )
                            delay(delay)
                            continue
                        }
                        return SegmentOutcome.Finished(
                            fail(
                                request,
                                onEvent,
                                state,
                                exhaustedError(e.error, turnPolicy != null)
                            )
                        )
                    } catch (e: StreamIdleTimedOut) {
                        // WHY: IdleTimeout already committed partial output and emitted TurnIdleTimeout; do not retry.
                        request.requestLogger?.completed(
                            segment,
                            send.attempt,
                            System.currentTimeMillis() - segmentStartedAtMs,
                            null,
                            true
                        )
                        return SegmentOutcome.Finished(TurnResult.IdleTimeout)
                    } catch (e: CancellationException) {
                        withContext(NonCancellable) { commitPartial(request, state) }
                        throw e
                    }
                }
            }
        }
    }

    private suspend fun sendWithTransportRetry(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        httpRequest: HttpRequest,
        segment: Int
    ): SendResult {
        val policy = request.retryPolicy
        val max = policy.maxAttempts
        var attempt = 0
        while (true) {
            val sendStartedAtMs = System.currentTimeMillis()
            val sendAttempt = attempt + 1
            request.requestLogger?.started(segment, sendAttempt)
            // WHY: close out requestLogger on early exit so logs do not show a hanging started entry.
            fun logSendEnd(stopReason: String?, failed: Boolean) {
                request.requestLogger?.completed(
                    segment, sendAttempt, System.currentTimeMillis() - sendStartedAtMs,
                    stopReason, failed
                )
            }
            val failure = runCatchingCancellable {
                val requestHolder = HttpRequestHolder(httpRequest)
                hookStep(
                    request,
                    onEvent,
                    "beforeRequest"
                ) { it.beforeRequest(requestHolder) }?.let {
                    logSendEnd("hook failed", true)
                    return SendResult.Failed(
                        LLMError(LLMErrorCode.HookFailed, "beforeRequest hook failed"),
                        finalized = true
                    )
                }
                val sent = requestHolder.request
                val resp = request.httpEngine.stream(sent)
                hookStep(request, onEvent, "afterRequest") { it.afterRequest(sent) }?.let {
                    logSendEnd("hook failed", true)
                    return SendResult.Failed(
                        LLMError(LLMErrorCode.HookFailed, "afterRequest hook failed"),
                        finalized = true
                    )
                }
                when (resp) {
                    is StreamResponse.Error -> LLMError(
                        code = classifyStatus(resp.statusCode),
                        message = resp.body.take(MAX_ERROR_BODY_CHARS)
                            .ifBlank { "HTTP ${resp.statusCode}" },
                        statusCode = resp.statusCode,
                        retryDelayMs = parseRetryAfter(resp.headers)
                    )

                    is StreamResponse.Ok -> {
                        val contentType = resp.headers.entries
                            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                        if (contentType?.startsWith("text/html", ignoreCase = true) == true) {
                            // WHY: reject text/html responses (e.g. WAF/block pages) before SSE parsing.
                            LLMError(
                                LLMErrorCode.Parse, "unsupported content type: $contentType",
                                null, resp.statusCode
                            )
                        } else {
                            return SendResult.Ok(resp, attempt + 1)
                        }
                    }
                }
            }.getOrElse { e ->
                // WHY: IllegalArgumentException from URL/header construction is deterministic; retrying masks the root cause.
                if (e is IllegalArgumentException) {
                    LLMError(LLMErrorCode.Parse, e.message ?: "invalid request", e)
                } else {
                    LLMError(LLMErrorCode.Transport, "stream failed", e)
                }
            }

            if (failure.code.isRetryable && attempt < max) {
                attempt++
                logSendEnd("retry ${failure.code.name}", true)
                val delay = failure.retryDelayMs ?: policy.delayMs(attempt)
                val reason = failure.statusCode?.let { "HTTP $it" } ?: "stream failed"
                onEvent(TurnEvent.RetryScheduled(attempt, max, delay, reason))
                delay(delay)
                continue
            }
            logSendEnd(failure.code.name, true)
            return SendResult.Failed(failure)
        }
    }

    private suspend fun collectEvents(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        lines: Flow<SseLine>,
        state: StreamState
    ): AssistantMessage {
        val timeoutMs = request.idleTimeoutSeconds?.takeIf { it > 0 }?.times(1000)
        return try {
            if (timeoutMs == null) {
                request.protocolMapper.parseStream(lines).collect { event ->
                    handleProtocolEvent(request, onEvent, event, state)
                }
            } else {
                collectWithIdle(request, onEvent, lines, state, timeoutMs)
            }
            throw StreamTerminated(
                LLMError(LLMErrorCode.Parse, "stream ended without Completed")
            )
        } catch (e: StreamCompleted) {
            e.assistant
        } catch (e: StreamTerminated) {
            throw e
        } catch (e: StreamIdleTimedOut) {
            // WHY: rethrow StreamIdleTimedOut before generic catch so it is not classified as Transport.
            throw e
        } catch (e: StreamRepetition) {
            // WHY: classify StreamRepetition as non-retryable Repetition before generic catch.
            throw StreamTerminated(
                LLMError(LLMErrorCode.Repetition, "repetition detected in stream")
            )
        } catch (e: CallbackException) {
            // WHY: classify CallbackException as non-retryable HookFailed so caller errors do not trigger LLM retries.
            throw StreamTerminated(
                LLMError(LLMErrorCode.HookFailed, "onEvent callback failed", e.cause)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // githooks:ignore bare-catch
            // WHY: treat mid-stream exceptions as retryable Transport errors for segment-level retry.
            throw StreamTerminated(
                LLMError(LLMErrorCode.Transport, "stream interrupted", e)
            )
        }
    }

    // WHY: idle timer resets only on ProtocolEvent; SSE keep-alive lines do not reset it.
    private suspend fun collectWithIdle(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        lines: Flow<SseLine>,
        state: StreamState,
        timeoutMs: Long
    ): Unit = coroutineScope {
        val channel = Channel<ProtocolEvent>(Channel.UNLIMITED)
        val producer = launch {
            try {
                request.protocolMapper.parseStream(lines).collect { channel.send(it) }
            } finally {
                channel.close()
            }
        }
        while (true) {
            when (val signal = select<StreamSignal> {
                channel.onReceiveCatching { result ->
                    if (result.isSuccess) StreamSignal.Event(result.getOrThrow()) else StreamSignal.Closed
                }
                onTimeout(timeoutMs) { StreamSignal.Idle }
            }) {
                is StreamSignal.Event -> handleProtocolEvent(request, onEvent, signal.event, state)
                is StreamSignal.Closed -> throw StreamTerminated(
                    LLMError(LLMErrorCode.Parse, "stream ended without Completed")
                )

                is StreamSignal.Idle -> {
                    // WHY: commit partial output on idle timeout so streamed content is preserved in history.
                    val partial = state.partialMessage()
                    if (state.hasAnyContent()) {
                        request.onCommit(listOf(Message.Assistant(partial)))
                    }
                    onEvent(TurnEvent.TurnIdleTimeout(partial))
                    throw StreamIdleTimedOut
                }
            }
        }
    }

    private suspend fun handleProtocolEvent(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        event: ProtocolEvent,
        state: StreamState
    ) {
        when (event) {
            is ProtocolEvent.TextDelta -> {
                flushThinking(state, onEvent)
                val isFirstChunk = !state.textStarted
                if (isFirstChunk) {
                    state.textStarted = true
                    state.textRepetition.reset()
                }
                state.text.append(event.text)
                if (state.textRepetition.feed(event.text)) throw StreamRepetition
                onEvent(
                    if (isFirstChunk) {
                        TurnEvent.TextStarted(state.blocks.size, state.partialMessage())
                    } else {
                        TurnEvent.TextDelta(
                            state.blocks.size,
                            event.text,
                            state.partialMessage()
                        )
                    }
                )
            }

            is ProtocolEvent.ThinkingDelta -> {
                flushText(state, onEvent)
                val isFirstChunk = !state.thinkingStarted
                if (isFirstChunk) {
                    state.thinkingStarted = true
                    state.thinkingRepetition.reset()
                }
                state.thinking.append(event.text)
                if (state.thinkingRepetition.feed(event.text)) throw StreamRepetition
                onEvent(
                    if (isFirstChunk) {
                        TurnEvent.ThinkingStarted(state.blocks.size, state.partialMessage())
                    } else {
                        TurnEvent.ThinkingDelta(
                            state.blocks.size,
                            event.text,
                            state.partialMessage()
                        )
                    }
                )
            }

            is ProtocolEvent.ThinkingSignature -> {
                state.reasoningSignature = event.signature
                // WHY: attach block-level signature only when a block is active; blockless redacted_thinking keeps message-level signature only.
                if (state.thinkingStarted || state.textStarted) {
                    state.pendingBlockSignature = event.signature
                }
            }
            // WHY: opaque thinking payloads still produce a Thinking block even when no thinking text is emitted.
            is ProtocolEvent.ThinkingOpaquePayload -> state.pendingThinkingPayloads += event.payload
            is ProtocolEvent.ToolCallStarted -> {
                state.pendingToolCalls += PendingToolCall(event.callId, event.toolName)
                onEvent(
                    TurnEvent.ToolCallStarted(
                        toolCallIndex(state, state.pendingToolCalls.lastIndex),
                        state.partialMessage(),
                        callId = event.callId,
                        toolName = event.toolName,
                    )
                )
            }

            is ProtocolEvent.ToolCallDelta -> {
                // WHY: non-streaming or compact responses may emit Delta/Ready without a prior Started event.
                val pending = findPending(state, event.callId)
                    ?: PendingToolCall(
                        event.callId,
                        event.toolName
                    ).also { state.pendingToolCalls += it }
                if (pending.id.isEmpty()) pending.id = event.callId
                if (pending.name.isEmpty()) pending.name = event.toolName
                pending.arguments.append(event.delta)
                onEvent(
                    TurnEvent.ToolCallDelta(
                        toolCallIndex(state, state.pendingToolCalls.indexOf(pending)),
                        event.delta,
                        state.partialMessage()
                    )
                )
            }

            is ProtocolEvent.ToolCallReady -> {
                val pending = findPending(state, event.callId)
                    ?: PendingToolCall(
                        event.callId,
                        event.toolName
                    ).also { state.pendingToolCalls += it }
                val call = ContentBlock.ToolCall(
                    id = pending.id.ifEmpty { event.callId },
                    name = pending.name.ifEmpty { event.toolName },
                    // WHY: prefer Ready argumentsJson and fall back to accumulated deltas when Ready omits arguments.
                    argumentsJson = event.argumentsJson.ifEmpty { pending.arguments.toString() },
                    signature = event.signature
                )
                state.pendingToolCalls.remove(pending)
                // WHY: flush active thinking/text before appending ToolCall so interleaved block order and indices remain stable.
                flushBlocks(state, onEvent)
                state.blocks += call
                onEvent(
                    TurnEvent.ToolCallReady(
                        state.blocks.lastIndex,
                        call,
                        state.partialMessage()
                    )
                )
            }

            is ProtocolEvent.Completed -> {
                state.usage = event.usage
                state.responseModel = event.responseModel
                state.stopReason = event.stopReason
                when (event.stopReason) {
                    null, StopReason.Stop, StopReason.Length, StopReason.ToolUse -> {
                        flushBlocks(state, onEvent)
                        throw StreamCompleted(buildFinalAssistant(state))
                    }

                    else -> throw StreamTerminated(
                        LLMError(
                            LLMErrorCode.Parse,
                            "abnormal completion stopReason: ${event.stopReason}"
                        )
                    )
                }
            }

            is ProtocolEvent.Error -> throw StreamTerminated(
                LLMError(
                    if (event.retryable) LLMErrorCode.Transport else LLMErrorCode.Parse,
                    formatStreamErrorMessage(event.cause),
                    event.cause
                )
            )
        }
    }

    private suspend fun executeTools(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        assistant: AssistantMessage,
        toolCalls: List<ContentBlock.ToolCall>
    ): ToolExecutionOutcome {

        val plans = mutableListOf<Plan>()
        for (call in toolCalls) {
            val registered = request.toolRegistry.find(call.name)
            if (registered == null) {
                // WHY: unknown tool returns a Failure outcome to the model for self-correction instead of failing the turn.
                val message = "Unknown tool '${call.name}'"
                plans += Plan(
                    toolCall = call,
                    holder = null,
                    executor = null,
                    context = null,
                    outcome = ToolCallOutcome.Failure(message = message, content = message)
                )
                continue
            }
            val holder =
                ToolCallHolder(call.id, call.name, call.argumentsJson, registered.descriptor)
            val hookFailed = runCatchingCancellable {
                for (hook in request.hooks) {
                    hook.beforeToolCall(holder)
                    if (holder.outcome != null) break
                }
                null
            }.getOrElse { e ->
                ToolCallOutcome.Failure("beforeToolCall hook failed: ${e.message}")
            }
            when {
                hookFailed != null -> plans += Plan(call, holder, null, null, hookFailed)
                holder.outcome != null -> plans += Plan(call, holder, null, null, holder.outcome)
                else -> plans += Plan(
                    call, holder, registered.executor,
                    ToolCallContext(
                        call.id,
                        call.name,
                        registered.descriptor,
                        holder.argumentsJson
                    ),
                    null
                )
            }
        }

        // WHY: executor exceptions violate the non-throwing contract and fail the turn as ToolExecutionFailed.
        val executedOutcomes: Map<Int, ToolCallOutcome> = try {
            val executable = plans.mapIndexedNotNull { index, plan ->
                if (plan.outcome == null) index to plan else null
            }
            if (executable.isEmpty()) {
                emptyMap()
            } else {
                for ((_, plan) in executable) {
                    onEvent(
                        TurnEvent.ToolRunning(
                            assistant.content.indexOf(plan.toolCall),
                            plan.toolCall,
                            assistant
                        )
                    )
                }
                coroutineScope {
                    executable.map { (index, plan) ->
                        async {
                            index to runCatchingCancellable {
                                plan.executor!!.execute(plan.context!!)
                            }.getOrElse { e ->
                                throw ToolExecutionException(plan.toolCall, e)
                            }
                        }
                    }.awaitAll()
                }.toMap()
            }
        } catch (e: ToolExecutionException) {
            return ToolExecutionOutcome.Failure(
                failTurn(
                    onEvent, assistant,
                    LLMError(
                        LLMErrorCode.ToolExecutionFailed,
                        "tool ${e.toolCall.name} execution failed",
                        e.failure
                    )
                )
            )
        } catch (e: CancellationException) {
            // WHY: on cancellation, derive tool outcomes from executor.onInterrupt inside NonCancellable rather than trusting execute() return values, keeping history paired.
            withContext(NonCancellable) {
                val interrupted = mutableMapOf<Int, ToolCallOutcome>()
                for ((index, plan) in plans.withIndex()) {
                    if (plan.outcome == null) {
                        interrupted[index] = plan.executor!!.onInterrupt(plan.context!!)
                    }
                }
                commitToolOutcomes(request, onEvent, assistant, plans, interrupted)
            }
            throw e
        }

        // WHY: pre-populated outcomes (blocked/hook-failed/unknown) skip afterToolCall.
        val resultMessages =
            commitToolOutcomes(request, onEvent, assistant, plans, executedOutcomes)
        return ToolExecutionOutcome.Success(resultMessages)
    }

    private suspend fun commitToolOutcomes(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        assistant: AssistantMessage,
        plans: List<Plan>,
        executedOutcomes: Map<Int, ToolCallOutcome>,
    ): List<Message> {
        val resultMessages = mutableListOf<Message>()
        for ((index, plan) in plans.withIndex()) {
            var outcome = executedOutcomes[index] ?: plan.outcome!!
            if (plan.outcome == null) {
                val holder = requireNotNull(plan.holder)
                val resultHolder = ToolResultHolder(outcome)
                runCatchingCancellable {
                    for (hook in request.hooks) hook.afterToolCall(holder, resultHolder)
                }.onFailure { e ->
                    resultHolder.write(
                        ToolCallOutcome.Failure("afterToolCall hook failed: ${e.message}"), "okia"
                    )
                }
                outcome = resultHolder.outcome
            }
            resultMessages += request.protocolMapper.encodeToolResult(plan.toolCall, outcome)
            onEvent(toolOutcomeEvent(assistant, plan.toolCall, outcome))
        }
        request.onCommit(resultMessages)
        return resultMessages
    }

    private sealed interface ToolExecutionOutcome {
        data class Success(val messages: List<Message>) : ToolExecutionOutcome
        data class Failure(val result: TurnResult) : ToolExecutionOutcome
    }

    private fun toolOutcomeEvent(
        assistant: AssistantMessage,
        toolCall: ContentBlock.ToolCall,
        outcome: ToolCallOutcome
    ): TurnEvent {
        val index = assistant.content.indexOf(toolCall)
        return when (outcome) {
            is ToolCallOutcome.Success -> TurnEvent.ToolSucceeded(
                index,
                toolCall,
                outcome,
                assistant
            )

            is ToolCallOutcome.Failure -> TurnEvent.ToolFailed(index, toolCall, outcome, assistant)
            is ToolCallOutcome.Intercepted ->
                if (outcome.isError) TurnEvent.ToolFailed(index, toolCall, outcome, assistant)
                else TurnEvent.ToolSucceeded(index, toolCall, outcome, assistant)

            is ToolCallOutcome.Interrupted -> TurnEvent.ToolFailed(
                index,
                toolCall,
                outcome,
                assistant
            )

            is ToolCallOutcome.Unknown -> TurnEvent.ToolFailed(index, toolCall, outcome, assistant)
        }
    }

    private suspend fun fail(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        state: StreamState,
        error: LLMError
    ): TurnResult {
        commitPartial(request, state)
        onEvent(TurnEvent.TurnFailed(state.partialMessage(), error))
        return TurnResult.Failed(error)
    }

    private suspend fun failTurn(
        onEvent: suspend (TurnEvent) -> Unit,
        message: AssistantMessage,
        error: LLMError
    ): TurnResult {
        onEvent(TurnEvent.TurnFailed(message, error))
        return TurnResult.Failed(error)
    }

    private suspend fun commitPartial(request: LoopRequest, state: StreamState) {
        if (state.hasAnyContent()) {
            request.onCommit(listOf(Message.Assistant(state.partialMessage())))
        }
    }

    // WHY: model-phase hook exceptions fail the turn rather than auto-recovering, while CancellationException propagates.
    private suspend fun hookStep(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit,
        phase: String,
        block: suspend (Hooks) -> Unit
    ): TurnResult? = runCatchingCancellable {
        for (hook in request.hooks) {
            block(hook)
        }
        null
    }.getOrElse { e ->
        fail(
            request,
            onEvent,
            StreamState(),
            LLMError(LLMErrorCode.HookFailed, "$phase hook failed", e)
        )
    }

    private fun replaceLastUserText(history: List<Message>, newText: String): List<Message> {
        val index = history.indexOfLast { it is Message.User }
        if (index < 0) return history
        val user = history[index] as Message.User
        val textIndex = user.content.indexOfFirst { it is ContentBlock.Text }
        if (textIndex < 0) return history
        val content = user.content.toMutableList().apply {
            this[textIndex] = ContentBlock.Text(newText)
        }
        return history.toMutableList().apply { this[index] = user.copy(content = content) }
    }

    private fun buildFinalAssistant(state: StreamState): AssistantMessage = AssistantMessage(
        content = state.blocks.toList(),
        stopReason = state.stopReason ?: StopReason.Stop,
        usage = state.usage,
        responseModel = state.responseModel,
        reasoningSignature = state.reasoningSignature
    )

    private fun classifyStatus(status: Int): LLMErrorCode = when (status) {
        401, 403 -> LLMErrorCode.Auth
        402 -> LLMErrorCode.Quota
        429 -> LLMErrorCode.RateLimit
        503 -> LLMErrorCode.Overloaded
        408, 409 -> LLMErrorCode.Transport
        in 500..599 -> LLMErrorCode.Transport
        else -> LLMErrorCode.Parse
    }

    // WHY: only numeric retry-after-ms and retry-after headers are parsed; HTTP-date falls back to exponential backoff.
    private fun parseRetryAfter(headers: Map<String, String>): Long? {
        headers.entries.firstOrNull { it.key.equals("retry-after-ms", ignoreCase = true) }
            ?.value?.toLongOrNull()?.let { return it }
        headers.entries.firstOrNull { it.key.equals("retry-after", ignoreCase = true) }
            ?.value?.toDoubleOrNull()?.let { return (it * 1000).toLong() }
        return null
    }

    // WHY: wrap retryable errors as RetryExhausted only when turnRetryPolicy is configured; otherwise return the raw error.
    private fun exhaustedError(error: LLMError, turnConfigured: Boolean): LLMError =
        if (error.code.isRetryable && turnConfigured) {
            LLMError(
                LLMErrorCode.RetryExhausted,
                "retry exhausted (${error.code.name})",
                null,
                error.statusCode,
                error.retryDelayMs
            )
        } else {
            error
        }

    private suspend fun flushText(state: StreamState, onEvent: suspend (TurnEvent) -> Unit) {
        if (!state.textStarted) return
        val content = state.text.toString()
        val index = state.blocks.size
        state.blocks += ContentBlock.Text(content, signature = state.pendingBlockSignature)
        state.pendingBlockSignature = null
        state.textStarted = false
        state.text.clear()
        onEvent(TurnEvent.TextEnded(index, content, state.partialMessage()))
    }

    private suspend fun flushThinking(state: StreamState, onEvent: suspend (TurnEvent) -> Unit) {
        val hasText = state.thinkingStarted
        val hasPayload = state.pendingThinkingPayloads.isNotEmpty()
        if (!hasText && !hasPayload) return
        val content = state.thinking.toString()
        val index = state.blocks.size
        state.blocks += ContentBlock.Thinking(
            text = content,
            signature = state.pendingBlockSignature,
            // WHY: each reasoning phase carries at most one opaque envelope passed through from the parser.
            opaquePayload = state.pendingThinkingPayloads.firstOrNull()
        )
        state.pendingBlockSignature = null
        state.pendingThinkingPayloads.clear()
        state.thinkingStarted = false
        state.thinking.clear()
        // WHY: payload-only thinking blocks emit no ThinkingStarted, so omit ThinkingEnded.
        if (hasText) onEvent(TurnEvent.ThinkingEnded(index, content, state.partialMessage()))
    }

    private suspend fun flushBlocks(state: StreamState, onEvent: suspend (TurnEvent) -> Unit) {
        flushThinking(state, onEvent)
        flushText(state, onEvent)
    }

    // WHY: fall back to the first pending call with an empty id when incremental deltas arrive before callId.
    private fun findPending(state: StreamState, callId: String): PendingToolCall? {
        if (callId.isNotEmpty()) {
            state.pendingToolCalls.firstOrNull { it.id == callId }?.let { return it }
        }
        return state.pendingToolCalls.firstOrNull { it.id.isEmpty() }
    }

    // WHY: pending calls are not in blocks until Ready, so estimate their index after committed blocks.
    private fun toolCallIndex(state: StreamState, pendingIndex: Int): Int =
        state.blocks.size + pendingIndex
}

private sealed interface SegmentOutcome {
    data class Success(val assistant: AssistantMessage) : SegmentOutcome
    data class Finished(val result: TurnResult) : SegmentOutcome
}

private sealed interface SendResult {
    data class Ok(val response: StreamResponse.Ok, val attempt: Int) : SendResult
    data class Failed(val error: LLMError, val finalized: Boolean = false) : SendResult
}

private sealed interface StreamSignal {
    data class Event(val event: ProtocolEvent) : StreamSignal
    object Closed : StreamSignal
    object Idle : StreamSignal
}

private class StreamState(repetitionConfig: RepetitionConfig? = null) {
    val blocks = mutableListOf<ContentBlock>()
    val text = StringBuilder()
    var textStarted = false
    val thinking = StringBuilder()
    var thinkingStarted = false
    val textRepetition = repetitionConfig?.let { RepetitionDetector(it) } ?: RepetitionDetector()
    val thinkingRepetition = repetitionConfig?.let { RepetitionDetector(it) } ?: RepetitionDetector()
    val pendingToolCalls = mutableListOf<PendingToolCall>()
    var usage: Usage? = null
    var responseModel: String? = null
    var stopReason: StopReason? = null
    var reasoningSignature: String? = null

    var pendingBlockSignature: String? = null

    val pendingThinkingPayloads = mutableListOf<String>()

    fun partialContent(): List<ContentBlock> = buildList {
        addAll(blocks)
        if (textStarted) add(ContentBlock.Text(text.toString()))
        if (thinkingStarted) add(ContentBlock.Thinking(thinking.toString()))
    }

    fun partialMessage(): AssistantMessage = AssistantMessage(
        content = partialContent(),
        stopReason = stopReason ?: StopReason.Pending,
        usage = usage,
        responseModel = responseModel,
        reasoningSignature = reasoningSignature
    )

    fun hasAnyContent(): Boolean =
        blocks.isNotEmpty() || textStarted || thinkingStarted
}

private class PendingToolCall(
    var id: String,
    var name: String,
    val arguments: StringBuilder = StringBuilder()
)

private class StreamCompleted(val assistant: AssistantMessage) : Exception()

// WHY: internal sentinel (not CancellationException) so collect cancellation unsubscribes upstream infinite flows.
private class StreamTerminated(val error: LLMError) : Exception()

private object StreamIdleTimedOut : Exception()

private object StreamRepetition : Exception()

private class ToolExecutionException(val toolCall: ContentBlock.ToolCall, val failure: Throwable) :
    Exception()

private data class Plan(
    val toolCall: ContentBlock.ToolCall,
    val holder: ToolCallHolder?,
    val executor: ToolExecutor?,
    val context: ToolCallContext?,
    var outcome: ToolCallOutcome?
)

private const val MAX_ERROR_BODY_CHARS = 2000

// WHY: unlocalized English text because it is fed back into the model's conversation history.
private fun truncatedToolCallMessage(name: String): String =
    "Tool call \"$name\" was not executed: the response hit the output limit, " +
            "so its arguments may be truncated."

private fun formatStreamErrorMessage(cause: Throwable): String {
    val message = cause.message?.trim()
    val isKnownProtocolIssue = when (cause) {
        is SerializationException -> !message.isNullOrBlank()
        is IllegalStateException -> !message.isNullOrBlank() && (
            message.contains("stream ended without") ||
                message.contains("unsupported finish_reason") ||
                message.contains("stream error") ||
                message.contains("response.failed") ||
                message.contains("chunk is not a json object") ||
                message.contains("Completed")
        )
        else -> false
    }

    if (isKnownProtocolIssue && !message.isNullOrBlank()) {
        val detail = when {
            message.contains("server disconnected prematurely") -> message
            message.contains("stream ended without finish_reason") ||
                message.contains("stream ended without message_stop") ||
                message.contains("stream ended without response.completed") ->
                "$message (server disconnected prematurely)"
            else -> message
        }
        return "stream parse error: $detail"
    }

    val stackTrace = cause.stackTraceToString().trim()
    return if (!message.isNullOrBlank()) {
        "stream parse error: $message\n$stackTrace"
    } else {
        "stream parse error:\n$stackTrace"
    }
}
