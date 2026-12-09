// githooks:ignore-file file-token-limit
package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.logging.Logger
import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.agentic.buildin.RawJsonBuiltinTool
import com.niki914.zafiro.chat.agentic.shell.SessionCommandState
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
import com.niki914.zafiro.chat.agentic.shell.TerminalCloseOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalInteractiveReadOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalInteractiveWriteOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalReadMode
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import com.niki914.zafiro.chat.agentic.shell.TerminalToolResponse
import com.niki914.zafiro.util.ToolOutputTruncator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID

abstract class BaseSessionBuiltin(
    protected val preflight: ToolExecutionPreflight = ToolExecutionPreflight(),
) : BuiltinTool(), RawJsonBuiltinTool {

    val sessionRegistry: SessionRegistry get() = SessionRegistry

    // WHY: registry only records opened sessions; addressing must re-check pool liveness unless overridden by test fakes.
    protected open fun isSessionAlive(sessionId: String): Boolean =
        TerminalSessionPool.isSessionAlive(sessionId)

    // WHY: \u0003 is a real signal only on PTY sessions (SSH); on pipe-backed local shells it is an input byte that corrupts the next command.
    protected open val supportsCtrlCAbort: Boolean get() = false

    // WHY: isolates alias namespaces per tool so local shell and SSH cannot resolve each other's sessions.
    protected open val sessionScope: String get() = SessionRegistry.SCOPE_LOCAL

    protected val abandonHint: String
        get() = if (supportsCtrlCAbort) {
            "abandon it with action=\"write\" and text \"\\u0003\" (Ctrl-C) — that frees this session for the next command; " +
                    "if you only need a shell right now, leave this session alone and run your next command in a new session with a different alias."
        } else {
            "close the session with action='close' and start a new one with a different alias."
        }

    internal var exportDirOverride: File? = null

    override val defaultEnabled: Boolean = true

    override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult {
        return BuiltinToolResult.failure(
            code = "RAW_JSON_ONLY",
            message = "$name accepts raw JSON requests only.",
            hint = """Example: {"command":"pwd"} or {"action":"list"}""",
        )
    }

    override suspend fun invokeRawJson(request: BuiltinToolRequest): String {
        return try {
            val args = parseArguments(request.argumentsJson)
            dispatchRequest(args)
        } catch (error: CancellationException) {
            throw error
        } catch (error: SerializationException) {
            TerminalToolResponse.invalidRequest(error.message ?: "Invalid JSON arguments.")
        } catch (error: IllegalArgumentException) {
            TerminalToolResponse.invalidRequest(error.message ?: "Invalid request.")
        } catch (error: Throwable) {
            Logger.e(LOG_TAG, "Unexpected error in $name", error)
            TerminalToolResponse.internalError(error)
        }
    }

    protected abstract fun parseArguments(argumentsJson: String): BaseSessionArgs

    protected open suspend fun dispatchRequest(args: BaseSessionArgs): String {
        return when {
            args.action != null -> handleAction(args)
            args.command != null -> handleCommand(args)
            else -> TerminalToolResponse.invalidRequest(
                "Either 'command' or 'action' is required."
            )
        }
    }

    protected open suspend fun onDefaultSession(): String? = null

    sealed interface SessionTarget {
        data class Resolved(val sessionId: String) : SessionTarget
        data class Error(val responseJson: String) : SessionTarget
    }

    protected open suspend fun resolveTargetSessionId(explicitTarget: String?): String? {
        val trimmed = explicitTarget?.trim()?.takeIf(String::isNotBlank)
        if (trimmed != null) {
            return sessionRegistry.resolveSessionId(trimmed, sessionScope) ?: trimmed
        }
        return onDefaultSession()
    }

    protected open suspend fun resolveTargetSessionId(args: BaseSessionArgs): String? {
        val target = args.session ?: args.alias
        return resolveTargetSessionId(target)
    }

    protected open suspend fun resolveSessionTarget(args: BaseSessionArgs): SessionTarget {
        val target = args.session ?: args.alias
        val resolved = resolveTargetSessionId(target)
        return if (resolved != null) {
            SessionTarget.Resolved(resolved)
        } else {
            val errorMsg = if (args.action != null) {
                "Field 'session' is required for action='${args.action.name.lowercase()}'."
            } else {
                "Field 'session' is required (or specify connection parameters)."
            }
            SessionTarget.Error(TerminalToolResponse.invalidRequest(errorMsg))
        }
    }

    protected open suspend fun handleCommand(args: BaseSessionArgs): String {
        val sessionId = when (val target = resolveSessionTarget(args)) {
            is SessionTarget.Resolved -> target.sessionId
            is SessionTarget.Error -> return target.responseJson
        }
        val command = args.command?.takeIf(String::isNotBlank)
            ?: return TerminalToolResponse.invalidRequest("Field 'command' must not be blank.")
        val decision = preflight.evaluate(
            command,
            toolName = name,
            identity = actualSessionIdentity(sessionId),
        )
        if (!decision.allowed) {
            return TerminalToolResponse.policyBlocked(decision)
        }
        preflightPathAccess(command, args)
        val timeoutSec = (args.timeout ?: DEFAULT_TIMEOUT_SEC).coerceAtLeast(1)

        return executeSentinelCommand(
            sessionId = sessionId,
            command = command,
            timeoutSec = timeoutSec,
            background = args.background,
        )
    }

    // WHY: security preflight must use the session's immutable creation-time identity rather than request args.
    protected fun actualSessionIdentity(sessionId: String): String? =
        sessionRegistry.findById(sessionId)?.metadata?.get(SessionRegistry.META_IDENTITY)

    // WHY: only local shells check sandbox path permissions; remote SSH commands run on another host.
    protected open suspend fun preflightPathAccess(command: String, args: BaseSessionArgs) = Unit

    protected open suspend fun executeSentinelCommand(
        sessionId: String,
        command: String,
        timeoutSec: Long,
        background: Boolean,
    ): String {
        val meta = sessionRegistry.findById(sessionId)
        // WHY: queuing a second command in the same PTY interleaves and corrupts output from the active command.
        if (meta?.activeCommand?.status == "running") {
            return TerminalToolResponse.sessionBusyWithPendingCommand(sessionId, abandonHint)
        }
        val token = randomToken()
        val payload = SessionSentinel.buildPayload(command, token)

        val initialOffset = readRawOutput(sessionId)?.length ?: 0

        val commandState = SessionCommandState(
            command = command,
            token = token,
            startTimeMs = System.currentTimeMillis(),
            initialOffset = initialOffset,
            status = "running",
        )
        sessionRegistry.updateCommandState(sessionId, commandState)

        val sent = sendInput(sessionId, payload)
        if (!sent) {
            commandState.status = "failed"
            return TerminalToolResponse.commandError(
                code = "SEND_FAILED",
                message = "Failed to send command to session '$sessionId'.",
            )
        }

        if (background) {
            return formatBackgroundAccepted(
                sessionId = sessionId,
                alias = meta?.alias,
            )
        }

        val parsed = awaitSentinel(
            sessionId,
            token,
            timeoutMs = timeoutSec * 1000L,
            initialOffset = initialOffset
        )
        return if (parsed != null) {
            commandState.status = if (parsed.exitCode == 0) "exited" else "failed"
            commandState.exitCode = parsed.exitCode
            commandState.cleanOutput = parsed.cleanOutput
            commandState.endTimestampMs = System.currentTimeMillis()
            commandState.outputDelivered = true
            formatCommandResult(
                sessionId = sessionId,
                alias = meta?.alias,
                output = parsed.cleanOutput,
                exitCode = parsed.exitCode,
            )
        } else if (!isSessionAlive(sessionId)) {
            // WHY: a dead session accepts writes without ever returning a sentinel; clear in-flight state immediately instead of waiting for timeout.
            commandState.status = "failed"
            sessionRegistry.updateCommandState(sessionId, null)
            TerminalToolResponse.sessionGone(sessionId)
        } else {
            commandState.status = "running"
            commandState.timedOut = true
            val rawFull = readRawOutput(sessionId)
            val partialOutput = if (rawFull != null && rawFull.length >= initialOffset) {
                rawFull.substring(initialOffset)
            } else rawFull.orEmpty()
            formatCommandTimedOut(
                sessionId = sessionId,
                alias = meta?.alias,
                output = partialOutput,
                timeoutSec = timeoutSec,
            )
        }
    }

    protected open suspend fun awaitSentinel(
        sessionId: String,
        token: String,
        timeoutMs: Long,
        initialOffset: Int = 0,
    ): SessionSentinel.Parsed? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val echoCommand = sessionRegistry.getCommandState(sessionId)?.command
        var lastLength = -1
        var deadQuietTicks = 0
        while (System.currentTimeMillis() < deadline) {
            val rawFull = readRawOutput(sessionId)
            if (rawFull != null) {
                val parsed = SessionSentinel.parseOutput(
                    rawFull.windowFrom(initialOffset),
                    token,
                    echoCommand = echoCommand,
                )
                if (parsed != null) return parsed
            }
            // WHY: an exiting command may still have its sentinel marker in flight; wait for DEAD_QUIET_TICKS of unchanged buffer before declaring the session dead.
            if (!isSessionAlive(sessionId)) {
                val length = rawFull?.length ?: -1
                deadQuietTicks = if (length == lastLength) deadQuietTicks + 1 else 0
                lastLength = length
                if (deadQuietTicks >= DEAD_QUIET_TICKS) return null
            }
            delay(POLL_INTERVAL_MS)
        }
        return lastParse(sessionId, token, initialOffset, echoCommand)
    }

    private suspend fun lastParse(
        sessionId: String,
        token: String,
        initialOffset: Int,
        echoCommand: String?,
    ): SessionSentinel.Parsed? {
        return readRawOutput(sessionId)?.let {
            SessionSentinel.parseOutput(
                it.windowFrom(initialOffset),
                token,
                echoCommand = echoCommand,
            )
        }
    }

    protected open suspend fun sendInput(sessionId: String, text: String): Boolean {
        return when (TerminalSessionPool.writeInteractive(sessionId, text)) {
            is TerminalInteractiveWriteOutcome.Accepted -> true
            else -> false
        }
    }

    protected open suspend fun readRawOutput(sessionId: String): String? {
        val outcome = TerminalSessionPool.readInteractive(
            session = sessionId,
            mode = TerminalReadMode.SNAPSHOT,
            maxBytes = Int.MAX_VALUE,
        )
        // WHY: keep raw NULs intact here because initialOffset, lastReadOffset, and sentinel parsing rely on raw indices; strip NULs only at receipt output.
        return if (outcome is TerminalInteractiveReadOutcome.Success) {
            outcome.text
        } else null
    }

    protected fun sanitizeTerminalText(text: String): String {
        if (text.isEmpty()) return text
        val withoutNul = if ('\u0000' in text) text.filter { it != '\u0000' } else text
        // WHY: interactive read bypasses parseOutput, so sentinel plumbing lines must be filtered here.
        val needsPlumbingFilter = "__sess_status" in withoutNul || "\$__t" in withoutNul ||
                SessionSentinel.MARKER_PREFIX in withoutNul
        if (!needsPlumbingFilter) return withoutNul
        return withoutNul.split('\n')
            .filterNot(::isSentinelPlumbingLine)
            .joinToString("\n")
    }

    private fun isSentinelPlumbingLine(line: String): Boolean {
        if ("__sess_status" in line || "\$__t" in line) return true
        return SessionSentinel.MARKER_PREFIX in line
    }

    protected fun prepareReceiptOutput(text: String): String {
        val sanitized = sanitizeTerminalText(text)
        if (sanitized.isEmpty()) return sanitized
        return ToolOutputTruncator.filterForAgent(
            fullContent = sanitized,
            exportDir = exportDirOverride ?: ToolOutputTruncator.defaultExportDir(),
        )
    }

    protected fun String.windowFrom(offset: Int): String =
        if (length >= offset) substring(offset) else this

    protected open suspend fun handleAction(args: BaseSessionArgs): String {
        return when (args.action) {
            SessionAction.CONNECT -> TerminalToolResponse.invalidRequest("Action 'connect' is not supported by $name.")
            SessionAction.LIST -> handleList()
            SessionAction.READ -> handleRead(args)
            SessionAction.SUBMIT -> handleSubmit(args)
            SessionAction.WRITE -> handleWrite(args)
            SessionAction.CLOSE -> handleClose(args)
            null -> TerminalToolResponse.invalidRequest("Field 'action' is required.")
        }
    }

    protected open fun handleList(): String {
        // WHY: filter to current scope and live sessions to prevent cross-tool handle leaks or stale session errors.
        val sessions = sessionRegistry.all()
            .filter { it.scope == sessionScope && isSessionAlive(it.sessionId) }
        val items = sessions.map { entry ->
            val payload = linkedMapOf<String, JsonElement>(
                "session_id" to JsonPrimitive(entry.sessionId),
                "created_at" to JsonPrimitive(entry.createdAt),
            )
            entry.alias?.let { payload["alias"] = JsonPrimitive(it) }
            if (entry.metadata.isNotEmpty()) {
                payload["metadata"] =
                    JsonObject(entry.metadata.mapValues { JsonPrimitive(it.value) })
            }
            JsonObject(payload)
        }
        return JsonObject(
            mapOf(
                "action" to JsonPrimitive("list"),
                "total" to JsonPrimitive(sessions.size),
                "sessions" to JsonArray(items),
            )
        ).toString()
    }

    protected open suspend fun handleRead(args: BaseSessionArgs): String {
        val sessionId = when (val target = resolveSessionTarget(args)) {
            is SessionTarget.Resolved -> target.sessionId
            is SessionTarget.Error -> return target.responseJson
        }
        val meta = sessionRegistry.findById(sessionId)
        val activeCommand = meta?.activeCommand

        if (activeCommand != null) {
            val rawFull = readRawOutput(sessionId).orEmpty()

            if (activeCommand.status == "running" && rawFull.isNotEmpty()) {
                val parsed = SessionSentinel.parseOutput(
                    rawFull.windowFrom(activeCommand.initialOffset),
                    activeCommand.token,
                    echoCommand = activeCommand.command,
                )
                if (parsed != null) {
                    activeCommand.status = if (parsed.exitCode == 0) "exited" else "failed"
                    activeCommand.exitCode = parsed.exitCode
                    activeCommand.cleanOutput = parsed.cleanOutput
                    activeCommand.endTimestampMs = System.currentTimeMillis()
                }
            }
            val elapsed = (
                    (activeCommand.endTimestampMs
                        ?: System.currentTimeMillis()) - activeCommand.startTimeMs
                    ) / 1000L
            return if (activeCommand.status != "running") {
                val alreadyRead = activeCommand.outputDelivered
                activeCommand.outputDelivered = true
                formatReadResult(
                    sessionId = sessionId,
                    status = activeCommand.status,
                    output = if (alreadyRead) "" else activeCommand.cleanOutput,
                    exitCode = activeCommand.exitCode,
                    elapsedSeconds = elapsed,
                    extra = if (alreadyRead) mapOf("already_read" to JsonPrimitive(true)) else emptyMap(),
                )
            } else {
                // WHY: clamp lower bound to rawFull.length because buffer recreation can shrink rawFull below initialOffset and invert coerceIn bounds.
                val start = activeCommand.lastReadOffset.coerceIn(
                    minOf(activeCommand.initialOffset, rawFull.length),
                    rawFull.length,
                )
                activeCommand.lastReadOffset = rawFull.length
                formatReadResult(
                    sessionId = sessionId,
                    status = "running",
                    output = rawFull.substring(start),
                    exitCode = null,
                    elapsedSeconds = elapsed,
                )
            }
        }

        return when (
            val interactiveOutcome = TerminalSessionPool.readInteractive(
                session = sessionId,
                mode = TerminalReadMode.DELTA,
                maxBytes = Int.MAX_VALUE,
            )
        ) {
            is TerminalInteractiveReadOutcome.Success -> formatReadResult(
                sessionId = sessionId,
                status = "running",
                output = interactiveOutcome.text,
                exitCode = null,
                elapsedSeconds = 0L,
            )

            is TerminalInteractiveReadOutcome.SessionNotFound -> TerminalToolResponse.sessionNotFound(
                interactiveOutcome.session
            )

            is TerminalInteractiveReadOutcome.NotInteractive -> TerminalToolResponse.invalidRequest(
                "Session '$sessionId' is not an interactive terminal."
            )
        }
    }

    protected open suspend fun handleSubmit(args: BaseSessionArgs): String {
        val sessionId = when (val target = resolveSessionTarget(args)) {
            is SessionTarget.Resolved -> target.sessionId
            is SessionTarget.Error -> return target.responseJson
        }
        val text = args.text
            ?: return TerminalToolResponse.invalidRequest("Field 'text' is required for submit.")
        // WHY: submit appends a newline and executes immediately, so it requires the same preflight checks as command.
        val decision = preflight.evaluate(
            text,
            toolName = name,
            identity = actualSessionIdentity(sessionId),
        )
        if (!decision.allowed) {
            return TerminalToolResponse.policyBlocked(decision)
        }
        preflightPathAccess(text, args)
        val meta = sessionRegistry.findById(sessionId)
        if (meta?.activeCommand?.status != "running") {
            sessionRegistry.updateCommandState(sessionId, null)
        }
        return writeInteractivePayload(sessionId, "$text\n")
    }

    protected open suspend fun handleWrite(args: BaseSessionArgs): String {
        val sessionId = when (val target = resolveSessionTarget(args)) {
            is SessionTarget.Resolved -> target.sessionId
            is SessionTarget.Error -> return target.responseJson
        }
        val text = args.text
            ?: return TerminalToolResponse.invalidRequest("Field 'text' is required for write.")
        // WHY: multiline writes execute shell commands and need preflight checks, whereas single-line fragments and Ctrl-C are exempt.
        if (ABORT_SEQUENCE !in text && '\n' in text) {
            val decision = preflight.evaluate(
                text,
                toolName = name,
                identity = actualSessionIdentity(sessionId),
            )
            if (!decision.allowed) {
                return TerminalToolResponse.policyBlocked(decision)
            }
            preflightPathAccess(text, args)
        }
        val pending = sessionRegistry.findById(sessionId)?.activeCommand
        if (pending == null || pending.status != "running") {
            sessionRegistry.updateCommandState(sessionId, null)
        } else if (ABORT_SEQUENCE in text) {
            // WHY: without a PTY, \u0003 cannot interrupt a process and instead corrupts the next command line.
            if (!supportsCtrlCAbort) {
                return TerminalToolResponse.invalidRequest(
                    "Session '$sessionId' has no PTY: \"\\u0003\" is not an interrupt here. " +
                            "Close it with action='close' and start a new session with a different alias."
                )
            }
            // WHY: Ctrl-C on a PTY flushes the queued sentinel marker (when NOFLSH is unset), so clear activeCommand to unblock subsequent commands.
            sessionRegistry.updateCommandState(sessionId, null)
        }
        return writeInteractivePayload(sessionId, text)
    }

    protected open suspend fun handleClose(args: BaseSessionArgs): String {
        val sessionId = when (val target = resolveSessionTarget(args)) {
            is SessionTarget.Resolved -> target.sessionId
            is SessionTarget.Error -> return target.responseJson
        }
        sessionRegistry.unregister(sessionId)
        return when (val outcome = TerminalSessionPool.close(sessionId)) {
            TerminalCloseOutcome.Closed -> JsonObject(
                mapOf(
                    "session_id" to JsonPrimitive(sessionId),
                    "closed" to JsonPrimitive(true),
                )
            ).toString()

            is TerminalCloseOutcome.UnexpectedError -> TerminalToolResponse.internalError(outcome.throwable)
        }
    }

    private suspend fun writeInteractivePayload(sessionId: String, payload: String): String {
        return when (val outcome = TerminalSessionPool.writeInteractive(sessionId, payload)) {
            is TerminalInteractiveWriteOutcome.Accepted -> formatWriteResult(
                sessionId = sessionId,
                bytesWritten = outcome.bytesWritten,
            )

            is TerminalInteractiveWriteOutcome.SessionNotFound -> TerminalToolResponse.sessionNotFound(
                outcome.session
            )

            is TerminalInteractiveWriteOutcome.NotInteractive -> TerminalToolResponse.invalidRequest(
                "Session '${outcome.session}' is not an interactive terminal."
            )

            is TerminalInteractiveWriteOutcome.Busy -> TerminalToolResponse.sessionBusy(
                outcome.session,
                asyncId = null,
            )

            is TerminalInteractiveWriteOutcome.UnexpectedError -> TerminalToolResponse.internalError(
                outcome.throwable
            )
        }
    }

    protected fun formatReadResult(
        sessionId: String,
        status: String,
        output: String,
        exitCode: Int?,
        elapsedSeconds: Long,
        extra: Map<String, JsonElement> = emptyMap(),
    ): String {
        val meta = sessionRegistry.findById(sessionId)
        val payload = linkedMapOf<String, JsonElement>(
            "session_id" to JsonPrimitive(sessionId),
            "status" to JsonPrimitive(status),
            "output" to JsonPrimitive(prepareReceiptOutput(output)),
            "elapsed_seconds" to JsonPrimitive(elapsedSeconds),
        )
        meta?.alias?.let { payload["alias"] = JsonPrimitive(it) }
        meta?.metadata?.get("identity")?.let { payload["identity"] = JsonPrimitive(it) }
        exitCode?.let { payload["exit_code"] = JsonPrimitive(it) }
        payload.putAll(extra)
        return JsonObject(payload).toString()
    }

    protected fun formatWriteResult(sessionId: String, bytesWritten: Int): String {
        val meta = sessionRegistry.findById(sessionId)
        val payload = linkedMapOf<String, JsonElement>(
            "session_id" to JsonPrimitive(sessionId),
            "bytes_written" to JsonPrimitive(bytesWritten),
        )
        meta?.alias?.let { payload["alias"] = JsonPrimitive(it) }
        meta?.metadata?.get("identity")?.let { payload["identity"] = JsonPrimitive(it) }
        return JsonObject(payload).toString()
    }

    protected fun formatCommandResult(
        sessionId: String,
        alias: String?,
        output: String,
        exitCode: Int,
        extra: Map<String, JsonElement> = emptyMap(),
    ): String {
        val meta = sessionRegistry.findById(sessionId)
        val payload = linkedMapOf<String, JsonElement>(
            "session_id" to JsonPrimitive(sessionId),
            "output" to JsonPrimitive(prepareReceiptOutput(output)),
            "exit_code" to JsonPrimitive(exitCode),
            "status" to JsonPrimitive(if (exitCode == 0) "exited" else "failed"),
        )
        alias?.let { payload["alias"] = JsonPrimitive(it) }
        meta?.metadata?.get("identity")?.let { payload["identity"] = JsonPrimitive(it) }
        payload.putAll(extra)
        return JsonObject(payload).toString()
    }

    protected fun formatBackgroundAccepted(
        sessionId: String,
        alias: String?,
    ): String {
        val meta = sessionRegistry.findById(sessionId)
        val payload = linkedMapOf<String, JsonElement>(
            "session_id" to JsonPrimitive(sessionId),
            "background" to JsonPrimitive(true),
            "status" to JsonPrimitive("running"),
            "output" to JsonPrimitive(
                "Background command started. It runs with status='running'; collect its output later " +
                        "with action='read' instead of polling in a tight loop. If it is stuck, $abandonHint " +
                        "A session with a command still in flight rejects new commands."
            ),
        )
        alias?.let { payload["alias"] = JsonPrimitive(it) }
        meta?.metadata?.get("identity")?.let { payload["identity"] = JsonPrimitive(it) }
        return JsonObject(payload).toString()
    }

    protected fun formatCommandTimedOut(
        sessionId: String,
        alias: String?,
        output: String,
        timeoutSec: Long,
    ): String {
        val meta = sessionRegistry.findById(sessionId)
        val payload = linkedMapOf<String, JsonElement>(
            "session_id" to JsonPrimitive(sessionId),
            "status" to JsonPrimitive("running"),
            "timed_out" to JsonPrimitive(true),
            "output" to JsonPrimitive(prepareReceiptOutput(output)),
            "message" to JsonPrimitive(
                "Command did not finish within ${timeoutSec}s. It keeps running in the background with " +
                        "status='running'; collect its output later with action='read' instead of polling in a tight loop. " +
                        "If it is stuck, $abandonHint"
            ),
        )
        alias?.let { payload["alias"] = JsonPrimitive(it) }
        meta?.metadata?.get("identity")?.let { payload["identity"] = JsonPrimitive(it) }
        return JsonObject(payload).toString()
    }

    private fun randomToken(): String {
        return UUID.randomUUID().toString().replace("-", "").take(8)
    }

    object SessionSentinel {
        const val MARKER_PREFIX = "__SESSION_EXIT_"
        const val MARKER_SUFFIX = "__"

        fun buildPayload(command: String, token: String): String {
            val normalizedCommand = if (command.endsWith('\n')) command else "$command\n"
            return buildString {
                append(normalizedCommand)
                // WHY: assembling the marker via $__t and token in shell prevents tty echo of the input from forging a real sentinel.
                append("__sess_status=$?; __t=\"")
                append(MARKER_PREFIX)
                append("\"; printf '\\n%s%s:%s__\\n' \"\$__t\" \"")
                append(token)
                append("\" \"\$__sess_status\"\n")
            }
        }

        data class Parsed(
            val exitCode: Int,
            val cleanOutput: String,
        )

        fun parseOutput(rawOutput: String, token: String, echoCommand: String? = null): Parsed? {
            val tokenPrefix = "$MARKER_PREFIX$token:"
            val prefixIndex = rawOutput.lastIndexOf(tokenPrefix)
            if (prefixIndex < 0) return null
            val suffixIndex = rawOutput.indexOf(MARKER_SUFFIX, prefixIndex + tokenPrefix.length)
            if (suffixIndex < 0) return null

            val exitCodeStr = rawOutput.substring(prefixIndex + tokenPrefix.length, suffixIndex)
            val exitCode = exitCodeStr.trim().toIntOrNull() ?: return null

            val cleanBefore = stripEcho(
                rawOutput.substring(0, prefixIndex).trimEnd('\r', '\n'),
                token,
                echoCommand,
            )

            val cleanAfter =
                rawOutput.substring(suffixIndex + MARKER_SUFFIX.length).trimStart('\r', '\n')
            val clean = when {
                cleanBefore.isEmpty() -> cleanAfter
                cleanAfter.isEmpty() -> cleanBefore
                else -> "$cleanBefore\n$cleanAfter"
            }

            return Parsed(exitCode = exitCode, cleanOutput = clean)
        }

        // WHY: strip only leading command echo and trailing sentinel fragments while preserving bare prompt lines as liveness signals.
        private fun stripEcho(cleanBefore: String, token: String, echoCommand: String?): String {
            val lines = cleanBefore.split('\n').toMutableList()
            if (echoCommand != null && '\n' !in echoCommand) {
                val cmd = echoCommand.trim()
                val first = lines.firstOrNull()?.trimEnd('\r').orEmpty()
                val prompt = if (first.endsWith(cmd)) first.dropLast(cmd.length) else null
                // WHY: require a prompt prefix before stripping echo so local non-echoing shells do not lose real output lines ending with the command name.
                if (prompt != null && prompt.length <= 24 && prompt.any { it in "~\$#>%" }) {
                    lines.removeAt(0)
                }
            }
            fun isEchoFragment(line: String): Boolean {
                val l = line.trim()
                if (l.isEmpty()) return false
                if ("\$__sess_status" in l || "\$__t" in l) return true
                if (token in l && !l.contains("$MARKER_PREFIX$token:")) return true
                val junk = l.filter { it !in " ~\$#>" }
                return junk.isNotEmpty() && junk.all { it in "\"'%:" } && junk.any { it in "\"'%" }
            }
            while (lines.isNotEmpty() && isEchoFragment(lines.first())) lines.removeAt(0)
            while (lines.isNotEmpty() && isEchoFragment(lines.last())) lines.removeAt(lines.lastIndex)
            return lines.joinToString("\n").trimEnd('\r', '\n')
        }
    }

    companion object {
        private const val LOG_TAG = "niki914_zafiro_BaseSessionBuiltin"
        private const val DEFAULT_TIMEOUT_SEC = 30L
        private const val POLL_INTERVAL_MS = 50L

        private const val DEAD_QUIET_TICKS = 2
        private const val ABORT_SEQUENCE = '\u0003'
    }
}

enum class SessionAction {
    CONNECT,
    LIST,
    READ,
    SUBMIT,
    WRITE,
    CLOSE;

    companion object {
        fun fromWireName(raw: String): SessionAction? {
            return when (raw.trim().lowercase()) {
                "connect" -> CONNECT
                "list" -> LIST
                "read" -> READ
                "submit" -> SUBMIT
                "write" -> WRITE
                "close" -> CLOSE
                else -> null
            }
        }
    }
}

open class BaseSessionArgs(
    val command: String? = null,
    val session: String? = null,
    val alias: String? = null,
    val action: SessionAction? = null,
    val text: String? = null,
    val timeout: Long? = null,
    val background: Boolean = false,
) {
    // WHY: only used when opening a new local shell session; preflight must read actualSessionIdentity instead.
    open val identity: String? get() = null
}
