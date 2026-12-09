// githooks:ignore-file file-token-limit
package com.niki914.zafiro.chat

import com.niki914.libterm.SshAuth
import com.niki914.libterm.SshOpenOptions
import com.niki914.libterm.TerminalFailure
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.impl.BaseSessionBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.SshBuiltin
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
import com.niki914.zafiro.chat.agentic.shell.TerminalOpenOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import com.niki914.zafiro.chat.util.SilentLoggerRule
import com.niki914.zafiro.settings.RuntimeEnvironment
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SshBuiltinTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @Before
    fun setUp() {
        // WHY: BaseSessionBuiltin runs execution-rule preflight on every invocation, which requires the settings gateway.
        installRuntimeSettingsGatewayForTest()
    }

    @After
    fun tearDown() {
        runBlocking {
            TerminalSessionPool.closeAll()
        }
        SessionRegistry.clear()
        RuntimeEnvironment.clearForTest()
    }

    private class TestSshBuiltin : SshBuiltin() {
        private val sessionCounter = AtomicInteger(1)
        val sessionBuffers = ConcurrentHashMap<String, StringBuilder>()
        val openedOptions = mutableListOf<SshOpenOptions>()

        var sessionsAlive = true

        override fun isSessionAlive(sessionId: String): Boolean = sessionsAlive

        override suspend fun openSshSession(
            options: SshOpenOptions,
            cwd: String?
        ): TerminalOpenOutcome {
            openedOptions.add(options)
            val auth = options.auth
            if (auth is SshAuth.Password && auth.value == "bad_pass") {
                return TerminalOpenOutcome.Failure(
                    failure = TerminalFailure.SshAuthenticationFailed(message = "Authentication rejected for user ${options.username}"),
                    elapsedSeconds = 1L,
                )
            }
            val handle = "ssh_session_${sessionCounter.getAndIncrement()}"
            return TerminalOpenOutcome.Success(
                session = handle,
                identity = "ssh",
            )
        }

        override suspend fun sendInput(sessionId: String, text: String): Boolean {
            // WHY: BaseSessionBuiltin wraps commands with sentinel token at "$__t" "<token>".
            val token = text.substringAfter("\"\$__t\" \"", "").substringBefore("\"")
            if (token.isNotEmpty()) {
                val output = "remote_output_of_$sessionId"
                appendOutput(
                    sessionId,
                    "$output\n${BaseSessionBuiltin.SessionSentinel.MARKER_PREFIX}$token:0${BaseSessionBuiltin.SessionSentinel.MARKER_SUFFIX}\n"
                )
            }
            return true
        }

        override suspend fun readRawOutput(sessionId: String): String? {
            return sessionBuffers[sessionId]?.toString()
        }

        fun appendOutput(sessionId: String, text: String) {
            sessionBuffers.getOrPut(sessionId) { StringBuilder() }.append(text)
        }
    }

    @Test
    fun missingCredentials_rejectedWhenConnectingNewSession() = runTest {
        val tool = TestSshBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"command":"ls -la"}"""
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject
        val error = json["error"]?.jsonObject
        assertNotNull(error)
        assertEquals("INVALID_REQUEST", error?.get("code")?.jsonPrimitive?.content)
    }

    @Test
    fun connectSuccess_registersAliasAndAttestsReceipt() = runTest {
        val tool = TestSshBuiltin()

        val connectResp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{
                    "host":"192.168.1.100",
                    "username":"ubuntu",
                    "password":"secret",
                    "alias":"prod_server"
                }"""
            )
        )
        val connectJson = Json.parseToJsonElement(connectResp).jsonObject
        assertEquals("connected", connectJson["status"]?.jsonPrimitive?.content)
        assertEquals("prod_server", connectJson["alias"]?.jsonPrimitive?.content)
        assertEquals("ssh", connectJson["identity"]?.jsonPrimitive?.content)
        val sessionId = connectJson["session_id"]!!.jsonPrimitive.content

        val cmdResp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"alias":"prod_server","command":"uname -a"}"""
            )
        )
        val cmdJson = Json.parseToJsonElement(cmdResp).jsonObject
        assertEquals("exited", cmdJson["status"]?.jsonPrimitive?.content)
        assertEquals(sessionId, cmdJson["session_id"]?.jsonPrimitive?.content)
        assertEquals("prod_server", cmdJson["alias"]?.jsonPrimitive?.content)
    }

    @Test
    fun actionConnect_establishesSessionWithCredentials() = runTest {
        val tool = TestSshBuiltin()

        val connectResp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{
                    "action":"connect",
                    "host":"192.168.1.100",
                    "username":"ubuntu",
                    "password":"secret",
                    "alias":"prod_node"
                }"""
            )
        )
        val connectJson = Json.parseToJsonElement(connectResp).jsonObject
        assertEquals("connected", connectJson["status"]?.jsonPrimitive?.content)
        assertEquals("prod_node", connectJson["alias"]?.jsonPrimitive?.content)
        assertEquals("ssh", connectJson["identity"]?.jsonPrimitive?.content)
        val sessionId = connectJson["session_id"]!!.jsonPrimitive.content

        val cmdResp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"alias":"prod_node","command":"whoami"}"""
            )
        )
        val cmdJson = Json.parseToJsonElement(cmdResp).jsonObject
        assertEquals("exited", cmdJson["status"]?.jsonPrimitive?.content)
        assertEquals(sessionId, cmdJson["session_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun actionConnect_withoutCredentials_returnsInvalidRequest() = runTest {
        val tool = TestSshBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"action":"connect"}"""
            )
        )
        val error = Json.parseToJsonElement(resp).jsonObject["error"]?.jsonObject
        assertNotNull(error)
        assertEquals("INVALID_REQUEST", error?.get("code")?.jsonPrimitive?.content)
        assertTrue(error?.get("message")?.jsonPrimitive?.content?.contains("requires 'host'") == true)
    }

    @Test
    fun existingSession_rejectsConflictingCredentials() = runTest {
        val tool = TestSshBuiltin()

        val connectResp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.1","username":"root","password":"pwd","alias":"my_node"}"""
            )
        )
        val sessId =
            Json.parseToJsonElement(connectResp).jsonObject["session_id"]!!.jsonPrimitive.content

        val conflictResp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{
                    "session":"$sessId",
                    "host":"10.0.0.1",
                    "command":"whoami"
                }"""
            )
        )
        val conflictJson = Json.parseToJsonElement(conflictResp).jsonObject
        val error = conflictJson["error"]?.jsonObject
        assertNotNull(error)
        assertEquals("INVALID_REQUEST", error?.get("code")?.jsonPrimitive?.content)
        assertTrue(error?.get("message")?.jsonPrimitive?.content?.contains("Cannot specify connection credentials") == true)
    }

    @Test
    fun actionList_returnsAllActiveSshSessions() = runTest {
        val tool = TestSshBuiltin()

        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.1","username":"node1","password":"p1","alias":"n1"}"""
            )
        )
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.2","username":"node2","password":"p2","alias":"n2"}"""
            )
        )

        val listResp = tool.invokeRawJson(
            BuiltinToolRequest(name = "ssh", argumentsJson = """{"action":"list"}""")
        )
        val listJson = Json.parseToJsonElement(listResp).jsonObject
        assertEquals("list", listJson["action"]?.jsonPrimitive?.content)
        assertEquals("2", listJson["total"]?.jsonPrimitive?.content)
        val sessionsArray = listJson["sessions"]?.jsonArray
        assertEquals(2, sessionsArray?.size)
    }

    @Test
    fun handleConnect_hidesLocalAndDeadSessionsFromActiveSessions() = runTest {
        val tool = TestSshBuiltin()
        SessionRegistry.register(
            sessionId = "local_1",
            alias = "local_shell",
            scope = SessionRegistry.SCOPE_LOCAL,
            metadata = mapOf("identity" to "user"),
        )
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.1","username":"u1","password":"p1","alias":"n1"}""",
            )
        )
        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.2","username":"u2","password":"p2","alias":"n2"}""",
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject
        val activeSessions = json["active_sessions"]?.jsonArray
        assertNotNull(activeSessions)
        assertEquals(2, activeSessions!!.size)
        val aliases = activeSessions.map { it.jsonObject["alias"]?.jsonPrimitive?.content }
        assertTrue("n1" in aliases)
        assertTrue("n2" in aliases)
        assertTrue("local_shell" !in aliases)
    }

    @Test
    fun droppedSession_reconnectsWithCredentialsOnSameAlias() = runTest {
        val tool = TestSshBuiltin()
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.1","username":"root","password":"pwd","alias":"n1"}"""
            )
        )
        val oldSessionId = tool.sessionRegistry.resolveSessionId("n1", SessionRegistry.SCOPE_SSH)!!
        tool.sessionsAlive = false

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.1","username":"root","password":"pwd","alias":"n1"}"""
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject

        assertEquals("connected", json["status"]?.jsonPrimitive?.content)
        val newSessionId = json["session_id"]!!.jsonPrimitive.content
        assertTrue(newSessionId != oldSessionId)
        assertEquals("n1", json["alias"]?.jsonPrimitive?.content)
        assertEquals(
            newSessionId,
            tool.sessionRegistry.resolveSessionId("n1", SessionRegistry.SCOPE_SSH)
        )
    }

    @Test
    fun droppedSession_commandWithoutCredentialsReportsGoneInsteadOfBusy() = runTest {
        val tool = TestSshBuiltin()
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.2","username":"root","password":"pwd","alias":"n2"}"""
            )
        )
        tool.sessionsAlive = false

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"alias":"n2","command":"ls"}"""
            )
        )
        val error = Json.parseToJsonElement(resp).jsonObject["error"]?.jsonObject

        assertNotNull(error)
        assertEquals("INVALID_REQUEST", error?.get("code")?.jsonPrimitive?.content)
        assertTrue(error?.get("message")?.jsonPrimitive?.content?.contains("gone") == true)
        assertNull(tool.sessionRegistry.resolveSessionId("n2", SessionRegistry.SCOPE_SSH))
    }

    @Test
    fun ssh_doesNotResolveAliasOwnedByLocalShell() = runTest {
        SessionRegistry.register(
            sessionId = "local_1",
            alias = "shared",
            scope = SessionRegistry.SCOPE_LOCAL,
            metadata = mapOf("identity" to "user"),
        )
        val tool = TestSshBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"alias":"shared","command":"whoami"}"""
            )
        )
        val error = Json.parseToJsonElement(resp).jsonObject["error"]?.jsonObject

        assertNotNull(error)
        assertEquals("INVALID_REQUEST", error?.get("code")?.jsonPrimitive?.content)
        assertTrue(error?.get("message")?.jsonPrimitive?.content?.contains("requires 'host'") == true)
    }

    @Test
    fun localSessionId_isNotExecutableThroughSshTool() = runTest {
        // WHY: TerminalSessionPool is process-shared, so session handles must be scope-checked to prevent cross-tool execution.
        SessionRegistry.register(
            sessionId = "local_1",
            alias = "l",
            scope = SessionRegistry.SCOPE_LOCAL,
            metadata = mapOf("identity" to "user"),
        )
        val tool = TestSshBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"session":"local_1","command":"whoami"}"""
            )
        )
        val error = Json.parseToJsonElement(resp).jsonObject["error"]?.jsonObject

        assertNotNull(error)
        assertEquals("SESSION_NOT_FOUND", error?.get("code")?.jsonPrimitive?.content)
    }

    @Test
    fun actionList_reportsOnlySshScopedSessions() = runTest {
        SessionRegistry.register(
            sessionId = "local_1",
            alias = "l",
            scope = SessionRegistry.SCOPE_LOCAL
        )
        val tool = TestSshBuiltin()
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.1","username":"u","password":"p","alias":"n1"}""",
            )
        )

        val listJson = Json.parseToJsonElement(
            tool.invokeRawJson(
                BuiltinToolRequest(
                    name = "ssh",
                    argumentsJson = """{"action":"list"}"""
                )
            )
        ).jsonObject

        assertEquals("1", listJson["total"]?.jsonPrimitive?.content)
    }

    @Test
    fun actionList_hidesDroppedSessions() = runTest {
        val tool = TestSshBuiltin()
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.1","username":"u","password":"p","alias":"n1"}""",
            )
        )
        tool.sessionsAlive = false

        val listJson = Json.parseToJsonElement(
            tool.invokeRawJson(
                BuiltinToolRequest(
                    name = "ssh",
                    argumentsJson = """{"action":"list"}"""
                )
            )
        ).jsonObject

        assertEquals("0", listJson["total"]?.jsonPrimitive?.content)
    }

    @Test
    fun unknownSessionIdWithCredentials_reconnectsInsteadOfBlamingExistingSession() = runTest {
        val tool = TestSshBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"session":"ghost","host":"10.0.0.1","username":"u","password":"p","alias":"n9"}""",
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject

        assertEquals("connected", json["status"]?.jsonPrimitive?.content)
        assertEquals("n9", json["alias"]?.jsonPrimitive?.content)
    }

    @Test
    fun authenticationFailure_mapsToSshAuthenticationFailedErrorCode() = runTest {
        val tool = TestSshBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.3","username":"admin","password":"bad_pass"}"""
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject
        val error = json["error"]?.jsonObject
        assertNotNull(error)
        assertEquals("SSH_AUTHENTICATION_FAILED", error?.get("code")?.jsonPrimitive?.content)
    }

    @Test
    fun executionRule_blocksRemoteCommand() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                executionRules = listOf(
                    RuntimeExecutionRule(
                        id = "rule-rm",
                        name = "Block rm -rf",
                        enabledMode = RuntimeExecutionRuleEnabledMode.ALWAYS,
                        patterns = listOf("""rm\s+-rf.*"""),
                    )
                )
            )
        )
        val tool = TestSshBuiltin()
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"host":"10.0.0.9","username":"ops","password":"p","alias":"edge"}""",
            )
        )

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "ssh",
                argumentsJson = """{"alias":"edge","command":"rm -rf /var/tmp/thing"}""",
            )
        )
        val error = Json.parseToJsonElement(resp).jsonObject["error"]?.jsonObject

        assertNotNull(error)
        assertEquals("COMMAND_BLOCKED", error?.get("code")?.jsonPrimitive?.content)
        assertTrue(error?.get("message")?.jsonPrimitive?.content?.contains("Block rm -rf") == true)
    }
}
