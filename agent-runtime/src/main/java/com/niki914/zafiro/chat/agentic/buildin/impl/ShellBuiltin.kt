package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
import com.niki914.zafiro.chat.agentic.shell.SessionMeta
import com.niki914.zafiro.chat.agentic.shell.TerminalOpenOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import com.niki914.zafiro.chat.agentic.shell.TerminalToolResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

open class ShellBuiltin(
    preflight: ToolExecutionPreflight = ToolExecutionPreflight(),
) : BaseSessionBuiltin(preflight) {

    override val name: String = "shell"

    override val description: String =
        "Execute commands in a local Android shell environment with persistent session state. " +
                "Working directory, exported environment variables, and shell history persist between calls.\n\n" +
                "Default session: If 'session' and 'alias' are omitted, commands automatically run in a shared default session (alias='default').\n" +
                "Custom session: Provide 'alias' to create or target an isolated session (e.g. alias='build_worker').\n" +
                "Execution mode: By default, commands run synchronously and return upon completion. If execution exceeds 'timeout' seconds, it degrades to background execution (status='running', timed_out=true); use action='read' to poll output later.\n" +
                "Identity: Choose 'user' (default local shell), 'root' (via su), or 'shizuku'. The identity is fixed when a session is created; passing it for an existing session reuses that session only if the identity matches, otherwise the call fails.\n\n" +
                "IMPORTANT RULES:\n" +
                "1. Never run blocking interactive commands without non-interactive flags (e.g. do not run top, vim, nano, or unmetered ping).\n" +
                "2. For long-running tasks, prefer setting a larger 'timeout' upfront (e.g. timeout=60). A command that exceeds 'timeout' keeps running in the background; collect its output later with action='read' instead of polling in a tight loop.\n" +
                "3. A session with a command still in flight rejects new commands. The local shell has no PTY, so Ctrl-C (\\u0003) is NOT a real interrupt here; if a command is stuck, close the session with action='close' and start a new one with a different alias.\n" +
                "4. To send interactive input to a running session, use action='write' or action='submit'."

    override val inputSchemaJson: String get() = SHELL_SCHEMA

    override fun parseArguments(argumentsJson: String): ShellArgs {
        val obj = Json.parseToJsonElement(argumentsJson).jsonObject
        val action = obj["action"]?.jsonPrimitive?.content?.let { SessionAction.fromWireName(it) }
        val session = obj["session"]?.jsonPrimitive?.content?.trim()?.takeIf(String::isNotBlank)
        val alias = obj["alias"]?.jsonPrimitive?.content?.trim()?.takeIf(String::isNotBlank)
        val command = obj["command"]?.jsonPrimitive?.content
        val identity =
            obj["identity"]?.jsonPrimitive?.content?.trim()?.lowercase()?.takeIf(String::isNotBlank)
        val workdir = obj["workdir"]?.jsonPrimitive?.content?.trim()?.takeIf(String::isNotBlank)
        val text = obj["text"]?.jsonPrimitive?.content
        val background = obj["background"]?.jsonPrimitive?.booleanOrNull ?: false
        val timeout = obj["timeout"]?.jsonPrimitive?.longOrNull
        return ShellArgs(
            command = command,
            session = session,
            alias = alias,
            identity = identity,
            workdir = workdir,
            action = action,
            text = text,
            background = background,
            timeout = timeout,
        )
    }

    override suspend fun preflightPathAccess(command: String, args: BaseSessionArgs) {
        preflight.ensurePathAccess(command + " " + (args as? ShellArgs)?.workdir.orEmpty())
    }

    override suspend fun resolveSessionTarget(args: BaseSessionArgs): SessionTarget {
        val shellArgs = args as? ShellArgs
        val explicitSession = args.session
        if (explicitSession != null) {
            // WHY: TerminalSessionPool is process-wide; restrict lookup to sessionScope so SSH sessions are never routed to local shell.
            val resolved = sessionRegistry.resolveSessionId(explicitSession, sessionScope)
                ?: return SessionTarget.Error(
                    TerminalToolResponse.invalidRequest("Session '$explicitSession' not found.")
                )
            if (!isSessionAlive(resolved)) {
                sessionRegistry.unregister(resolved)
                TerminalSessionPool.close(resolved)
                return SessionTarget.Error(TerminalToolResponse.sessionGone(explicitSession))
            }
            identityMismatchOrNull(
                sessionRegistry.findById(resolved),
                explicitSession,
                shellArgs?.identity,
            )?.let { return it }
            return SessionTarget.Resolved(resolved)
        }

        val identity = shellArgs?.identity ?: DEFAULT_IDENTITY
        val explicitAlias = args.alias
        if (explicitAlias != null) {
            val existing = sessionRegistry.findByAlias(explicitAlias, sessionScope)
            if (existing != null) {
                if (isSessionAlive(existing.sessionId)) {
                    identityMismatchOrNull(existing, explicitAlias, shellArgs?.identity)?.let { return it }
                    return SessionTarget.Resolved(existing.sessionId)
                }
                // WHY: stale registry entry for a reclaimed session; release alias and reopen locally.
                sessionRegistry.unregister(existing.sessionId)
                TerminalSessionPool.close(existing.sessionId)
            }

            val workdir = shellArgs?.workdir
            return when (val outcome = openLocalSession(identity = identity, workdir = workdir)) {
                is TerminalOpenOutcome.Success -> {
                    sessionRegistry.register(
                        sessionId = outcome.session,
                        alias = explicitAlias,
                        metadata = mapOf(SessionRegistry.META_IDENTITY to identity),
                    )
                    SessionTarget.Resolved(outcome.session)
                }

                is TerminalOpenOutcome.Failure -> {
                    SessionTarget.Error(
                        TerminalToolResponse.invalidRequest(
                            outcome.failure.message
                                ?: "Failed to open shell session for alias '$explicitAlias'."
                        )
                    )
                }

                is TerminalOpenOutcome.InvalidRequest -> {
                    SessionTarget.Error(TerminalToolResponse.invalidRequest(outcome.message))
                }
            }
        }

        return openDefaultSession(identity)
    }

    // WHY: session identity is immutable after creation; reject conflicting declared identities instead of silently reusing.
    private fun identityMismatchOrNull(
        meta: SessionMeta?,
        label: String,
        declared: String?,
    ): SessionTarget.Error? {
        val actual = meta?.metadata?.get(SessionRegistry.META_IDENTITY)
        return if (actual != null && declared != null && declared != actual) {
            SessionTarget.Error(TerminalToolResponse.identityMismatch(label, actual, declared))
        } else {
            null
        }
    }

    // WHY: each identity gets its own default alias so requesting root/shizuku never silently reuses a user session.
    private suspend fun openDefaultSession(identity: String): SessionTarget {
        val alias = defaultAliasFor(identity)
        val existing = sessionRegistry.findByAlias(alias, sessionScope)
        if (existing != null) {
            if (isSessionAlive(existing.sessionId)) {
                return SessionTarget.Resolved(existing.sessionId)
            }
            sessionRegistry.unregister(existing.sessionId)
            TerminalSessionPool.close(existing.sessionId)
        }

        return when (val outcome = openLocalSession(identity = identity, workdir = null)) {
            is TerminalOpenOutcome.Success -> {
                sessionRegistry.register(
                    sessionId = outcome.session,
                    alias = alias,
                    metadata = mapOf(SessionRegistry.META_IDENTITY to identity),
                )
                SessionTarget.Resolved(outcome.session)
            }

            is TerminalOpenOutcome.Failure -> SessionTarget.Error(
                TerminalToolResponse.invalidRequest(
                    outcome.failure.message ?: "Failed to open $identity shell session."
                )
            )

            is TerminalOpenOutcome.InvalidRequest ->
                SessionTarget.Error(TerminalToolResponse.invalidRequest(outcome.message))
        }
    }

    protected open suspend fun openLocalSession(
        identity: String,
        workdir: String?
    ): TerminalOpenOutcome {
        return TerminalSessionPool.open(
            identity = identity,
            cwd = workdir,
            collectOutput = true,
        )
    }

    companion object {
        private const val LOG_TAG = "niki914_zafiro_ShellBuiltin"
        const val DEFAULT_ALIAS = "default"
        const val DEFAULT_IDENTITY = "user"
        private const val DEFAULT_TIMEOUT_SEC = 30L

        private fun defaultAliasFor(identity: String): String =
            if (identity == DEFAULT_IDENTITY) DEFAULT_ALIAS else identity

        private val SHELL_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "command": {
                  "type": "string",
                  "description": "Shell command to execute. Output and environment persist in the session."
                },
                "ui_intent": {
                  "type": "string"
                },
                "session": {
                  "type": "string",
                  "description": "Session ID or alias to target. If omitted along with alias, reuses the persistent default session (alias='default')."
                },
                "alias": {
                  "type": "string",
                  "description": "Human-friendly alias for session naming and isolation (e.g. 'dev', 'compiler'). Creates a new session if it does not exist."
                },
                "identity": {
                  "type": "string",
                  "enum": ["user", "root", "shizuku"],
                  "description": "Identity for a session this call creates (default 'user'). It is fixed at session creation: passing it for an existing session only reuses that session if the identity matches, otherwise the call fails. When 'session'/'alias' are omitted, the default session is chosen by identity (user, root and shizuku each keep their own)."
                },
                "workdir": {
                  "type": "string",
                  "description": "Working directory for session initialization (absolute path)."
                },
                "timeout": {
                  "type": "integer",
                  "minimum": 1,
                  "description": "Max seconds to wait synchronously before degrading to background (default 30). Set larger (e.g. 60 or 120) for known longer operations."
                },
                "background": {
                  "type": "boolean",
                  "description": "Run the command in background immediately and return status='running'. Avoid tight polling; use action='read' to collect output when the task should be done."
                },
                "action": {
                  "type": "string",
                  "enum": ["list", "read", "submit", "write", "close"],
                  "description": "Session action: 'read', 'submit', 'write', 'close', 'list'."
                },
                "text": {
                  "type": "string",
                  "description": "Text to send for 'submit' or 'write' actions."
                }
              },
              "required": []
            }
        """.trimIndent()
    }
}

class ShellArgs(
    command: String? = null,
    session: String? = null,
    alias: String? = null,
    override val identity: String? = null,
    val workdir: String? = null,
    action: SessionAction? = null,
    text: String? = null,
    timeout: Long? = null,
    background: Boolean = false,
) : BaseSessionArgs(
    command = command,
    session = session,
    alias = alias,
    action = action,
    text = text,
    timeout = timeout,
    background = background,
)
