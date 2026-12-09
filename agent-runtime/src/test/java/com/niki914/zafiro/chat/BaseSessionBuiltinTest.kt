package com.niki914.zafiro.chat

import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.impl.BaseSessionArgs
import com.niki914.zafiro.chat.agentic.buildin.impl.BaseSessionBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.SessionAction
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

class BaseSessionBuiltinTest {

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

    private class TestSessionBuiltin(
        private val defaultSessionId: String? = null,
    ) : BaseSessionBuiltin() {
        override val name: String = "test_session"

        val sentPayloads = mutableListOf<Pair<String, String>>()
        val sessionBuffers = ConcurrentHashMap<String, StringBuilder>()
        var autoRespondExitCode: Int? = null
        var autoRespondOutput: String = "ok\n"

        val deadSessions = mutableSetOf<String>()

        override fun isSessionAlive(sessionId: String): Boolean = sessionId !in deadSessions

        var ctrlCAbort = false

        override val supportsCtrlCAbort: Boolean get() = ctrlCAbort

        override fun parseArguments(argumentsJson: String): BaseSessionArgs {
            val obj = Json.parseToJsonElement(argumentsJson).jsonObject
            val action =
                obj["action"]?.jsonPrimitive?.content?.let { SessionAction.fromWireName(it) }
            val session = obj["session"]?.jsonPrimitive?.content
            val alias = obj["alias"]?.jsonPrimitive?.content
            val command = obj["command"]?.jsonPrimitive?.content
            val text = obj["text"]?.jsonPrimitive?.content
            val background = obj["background"]?.jsonPrimitive?.content?.toBoolean() ?: false
            val timeout = obj["timeout"]?.jsonPrimitive?.content?.toLongOrNull()
            return BaseSessionArgs(
                command = command,
                session = session,
                alias = alias,
                action = action,
                text = text,
                background = background,
                timeout = timeout,
            )
        }

        override suspend fun onDefaultSession(): String? = defaultSessionId

        override suspend fun sendInput(sessionId: String, text: String): Boolean {
            sentPayloads.add(sessionId to text)
            val exitCode = autoRespondExitCode
            if (exitCode != null) {
                // WHY: BaseSessionBuiltin wraps commands with sentinel token at "$__t" "<token>".
                val token = text.substringAfter("\"\$__t\" \"", "").substringBefore("\"")
                if (token.isNotEmpty()) {
                    appendOutput(
                        sessionId,
                        "$autoRespondOutput\n${BaseSessionBuiltin.SessionSentinel.MARKER_PREFIX}$token:$exitCode${BaseSessionBuiltin.SessionSentinel.MARKER_SUFFIX}\n"
                    )
                }
            }
            return true
        }

        override suspend fun readRawOutput(sessionId: String): String? {
            // WHY: simulates collection pipeline lag where the first N reads miss newly appended output.
            val visibleAfter = bufferVisibleAfterReads
            if (visibleAfter != null) {
                readCount += 1
                if (readCount < visibleAfter) return ""
            }
            return sessionBuffers[sessionId]?.toString()
        }

        var bufferVisibleAfterReads: Int? = null
        private var readCount = 0

        fun appendOutput(sessionId: String, text: String) {
            sessionBuffers.getOrPut(sessionId) { StringBuilder() }.append(text)
        }
    }

    @Test
    fun sessionRegistry_resolvesBothIdAndAlias() {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "sess_01", alias = "my-host")

        assertEquals("sess_01", tool.sessionRegistry.resolveSessionId("my-host"))
        assertEquals("sess_01", tool.sessionRegistry.resolveSessionId("sess_01"))
        assertNull(tool.sessionRegistry.resolveSessionId("non-existent"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun sessionRegistry_rejectsDuplicateAliasForDifferentSessions() {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "sess_01", alias = "shared-alias")
        tool.sessionRegistry.register(sessionId = "sess_02", alias = "shared-alias")
    }

    @Test
    fun dispatchRequest_resolvesSessionViaAliasField() = runTest {
        val tool = TestSessionBuiltin().apply {
            autoRespondExitCode = 0
            autoRespondOutput = "alias_ok\n"
        }
        tool.sessionRegistry.register(sessionId = "sess_target", alias = "my_alias")

        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"test","alias":"my_alias"}""",
            )
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertEquals("sess_target", json["session_id"]!!.jsonPrimitive.content)
        assertEquals("my_alias", json["alias"]!!.jsonPrimitive.content)
        assertEquals("exited", json["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun dispatchRequest_fallsBackToDefaultSessionWhenSessionOmitted() = runTest {
        val tool = TestSessionBuiltin(defaultSessionId = "default_sess")
        tool.sessionRegistry.register(sessionId = "default_sess", alias = "default")
        tool.appendOutput("default_sess", "hello\n__SESSION_EXIT_anytoken:0__\n")

        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"whoami","background":true}""",
            )
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertEquals("default_sess", json["session_id"]!!.jsonPrimitive.content)
        assertEquals("default", json["alias"]!!.jsonPrimitive.content)
    }

    @Test
    fun sessionSentinel_echoedPayloadAloneCannotForgeMarker() {
        // WHY: sentinel payload splits the marker string so TTY echo alone cannot forge a valid exit marker.
        val token = "abc123xyz"
        val payload = BaseSessionBuiltin.SessionSentinel.buildPayload("echo hello", token)
        val echoStream = "~ $ echo hello\n${payload.lines()[1]}\nhello\n~ $ "

        assertNull(
            BaseSessionBuiltin.SessionSentinel.parseOutput(
                echoStream,
                token,
                echoCommand = "echo hello"
            )
        )
    }

    @Test
    fun sessionSentinel_extractsExitCodeAndStripsEchoFromRealMarker() {
        val token = "abc123xyz"
        val payload = BaseSessionBuiltin.SessionSentinel.buildPayload("echo hello", token)
        val ptyStream = buildString {
            append("~ $ echo hello\n")
            append(payload.lines()[1])
            append("\nhello\n~ $ \n")
            append("__SESSION_EXIT_abc123xyz:0__\n~ $ ")
        }

        val result = BaseSessionBuiltin.SessionSentinel.parseOutput(
            ptyStream,
            token,
            echoCommand = "echo hello"
        )

        assertNotNull(result)
        assertEquals(0, result!!.exitCode)
        assertTrue(result.cleanOutput.contains("hello"))
        assertFalse(result.cleanOutput.contains("printf"))
        assertFalse(result.cleanOutput.contains("\$__t"))
    }

    @Test
    fun sessionSentinel_returnsNullWhenMarkerNotFoundOrMalformed() {
        val token = "tok456"
        val outputWithoutMarker = "some output without marker\n"
        val outputWithMalformedCode = "\n__SESSION_EXIT_tok456:not_a_number__\n"

        assertNull(BaseSessionBuiltin.SessionSentinel.parseOutput(outputWithoutMarker, token))
        assertNull(BaseSessionBuiltin.SessionSentinel.parseOutput(outputWithMalformedCode, token))
    }

    @Test
    fun sessionSentinel_keepsFirstOutputLineThatMerelyEndsWithTheCommand() {
        // WHY: non-PTY shells do not echo commands, so a first output line ending with the command name (e.g. ".../pwd") must not be stripped.
        val token = "abc123xyz"
        val stream = "/data/user/0/app/files/pwd\n~ $ \n__SESSION_EXIT_$token:0__\n~ $ "

        val result = BaseSessionBuiltin.SessionSentinel.parseOutput(
            rawOutput = stream,
            token = token,
            echoCommand = "pwd",
        )

        assertNotNull(result)
        assertTrue(result!!.cleanOutput.contains("/data/user/0/app/files/pwd"))
    }

    @Test
    fun handleCommand_executesSynchronouslyWhenSentinelCompletes() = runTest {
        val tool = TestSessionBuiltin().apply {
            autoRespondExitCode = 0
            autoRespondOutput = "hello world\n"
        }
        tool.sessionRegistry.register(sessionId = "s1", alias = "fast")

        val requestJson = """{"command":"echo hello world","session":"fast","timeout":5}"""
        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(name = "test_session", argumentsJson = requestJson)
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertEquals("exited", json["status"]!!.jsonPrimitive.content)
        assertEquals("0", json["exit_code"]!!.jsonPrimitive.content)
        assertEquals("hello world", json["output"]!!.jsonPrimitive.content.trim())
        assertEquals("s1", json["session_id"]!!.jsonPrimitive.content)
        assertEquals("fast", json["alias"]!!.jsonPrimitive.content)
    }

    @Test
    fun handleCommand_timesOutAndDegradesToBackground() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "slow")

        val requestJson = """{"command":"sleep 100","session":"slow","timeout":1}"""
        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(name = "test_session", argumentsJson = requestJson)
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertEquals("running", json["status"]!!.jsonPrimitive.content)
        assertTrue(json["timed_out"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("s1", json["session_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun handleCommand_consecutiveCommandsDoNotLeakPreviousOutputOrSentinel() = runTest {
        val tool = TestSessionBuiltin().apply {
            autoRespondExitCode = 0
        }
        tool.sessionRegistry.register(sessionId = "s1", alias = "term")

        tool.autoRespondOutput = "first_output\n"
        val resp1 = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"cmd1","session":"term"}"""
            )
        )
        val json1 = Json.parseToJsonElement(resp1).jsonObject
        assertEquals("first_output", json1["output"]!!.jsonPrimitive.content.trim())

        tool.autoRespondOutput = "second_output\n"
        val resp2 = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"cmd2","session":"term"}"""
            )
        )
        val json2 = Json.parseToJsonElement(resp2).jsonObject
        val output2 = json2["output"]!!.jsonPrimitive.content.trim()

        assertEquals("second_output", output2)
        assertFalse(output2.contains("first_output"))
        assertFalse(output2.contains(BaseSessionBuiltin.SessionSentinel.MARKER_PREFIX))
    }

    @Test
    fun handleCommand_explicitBackgroundReturnsImmediately() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "bg")

        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"sleep 10","session":"bg","background":true}""",
            )
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertEquals("running", json["status"]!!.jsonPrimitive.content)
        assertTrue(json["background"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("s1", json["session_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun handleRead_detectsSentinelAndTransitionsToExited() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "reader")

        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"long_job","session":"reader","background":true}""",
            )
        )

        val commandState = tool.sessionRegistry.getCommandState("s1")
        assertNotNull(commandState)
        tool.appendOutput("s1", "done!\n\n__SESSION_EXIT_${commandState!!.token}:0__\n")

        val readResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"read","session":"reader"}""",
            )
        )
        val readJson = Json.parseToJsonElement(readResponse).jsonObject

        assertEquals("exited", readJson["status"]!!.jsonPrimitive.content)
        assertEquals("0", readJson["exit_code"]!!.jsonPrimitive.content)
        assertTrue(readJson["output"]!!.jsonPrimitive.content.contains("done!"))
    }

    @Test
    fun handleList_returnsAllRegisteredSessions() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(
            sessionId = "s1",
            alias = "web",
            metadata = mapOf("host" to "1.1.1.1")
        )
        tool.sessionRegistry.register(
            sessionId = "s2",
            alias = "db",
            metadata = mapOf("host" to "2.2.2.2")
        )

        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"list"}""",
            )
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertEquals(2, json["total"]!!.jsonPrimitive.content.toInt())
        assertEquals(2, json["sessions"]!!.jsonArray.size)
    }

    @Test
    fun handleClose_unregistersSessionAndFreesAlias() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "close_me", alias = "temp")

        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"close","session":"temp"}""",
            )
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertEquals("close_me", json["session_id"]!!.jsonPrimitive.content)
        assertTrue(json["closed"]!!.jsonPrimitive.content.toBoolean())
        assertNull(tool.sessionRegistry.resolveSessionId("temp"))
        assertNull(tool.sessionRegistry.findById("close_me"))
    }

    @Test
    fun handleSubmit_clearsExitedCommandStateToAllowSubsequentInteractiveReads() = runTest {
        val tool = TestSessionBuiltin().apply {
            autoRespondExitCode = 0
            autoRespondOutput = "initial_output\n"
        }
        tool.sessionRegistry.register(sessionId = "s1", alias = "repl")

        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"ls","session":"repl"}"""
            )
        )
        assertEquals("exited", tool.sessionRegistry.getCommandState("s1")?.status)

        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"submit","session":"repl","text":"q"}"""
            )
        )
        assertNull(tool.sessionRegistry.getCommandState("s1"))
    }

    @Test
    fun handleRead_stripsNulPaddingFromTerminalOutput() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "noisy_pty")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"job","session":"noisy_pty","background":true}""",
            )
        )
        tool.appendOutput("s1", "hello\u0000\u0000\u0000world")

        val readResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"read","session":"noisy_pty"}""",
            )
        )
        val output =
            Json.parseToJsonElement(readResponse).jsonObject["output"]!!.jsonPrimitive.content

        assertEquals("helloworld", output)
    }

    @Test
    fun handleCommand_truncatesOversizedOutputAndExportsFullText() = runTest {
        val exportDir = Files.createTempDirectory("zafiro-tool-output").toFile()
        try {
            val tool = TestSessionBuiltin().apply {
                exportDirOverride = exportDir
                autoRespondExitCode = 0
                autoRespondOutput = "line\n".repeat(3000)
            }
            tool.sessionRegistry.register(sessionId = "s1", alias = "loud")

            val rawResponse = tool.invokeRawJson(
                BuiltinToolRequest(
                    name = "test_session",
                    argumentsJson = """{"command":"noisy","session":"loud"}""",
                )
            )
            val output =
                Json.parseToJsonElement(rawResponse).jsonObject["output"]!!.jsonPrimitive.content

            assertTrue(output.contains("[Output truncated:"))
            assertTrue(output.contains(exportDir.absolutePath))
            assertTrue(exportDir.listFiles().orEmpty().isNotEmpty())
        } finally {
            exportDir.deleteRecursively()
        }
    }

    @Test
    fun handleRead_returnsOnlyOutputAppendedSincePreviousRead() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "stream")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"job","session":"stream","background":true}""",
            )
        )

        tool.appendOutput("s1", "first_batch\n")
        val first = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"read","session":"stream"}"""
            )
        )
        assertEquals(
            "first_batch",
            Json.parseToJsonElement(first).jsonObject["output"]!!.jsonPrimitive.content.trim(),
        )

        tool.appendOutput("s1", "second_batch\n")
        val second = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"read","session":"stream"}"""
            )
        )
        assertEquals(
            "second_batch",
            Json.parseToJsonElement(second).jsonObject["output"]!!.jsonPrimitive.content.trim(),
        )
    }

    @Test
    fun handleCommand_rejectsNewCommandWhilePreviousOneIsInFlight() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "busy")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"slow_job","session":"busy","background":true}""",
            )
        )

        val response = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"second_job","session":"busy"}""",
            )
        )
        val error = Json.parseToJsonElement(response).jsonObject["error"]!!.jsonObject

        assertEquals("SESSION_BUSY", error["code"]!!.jsonPrimitive.content)
        assertEquals(1, tool.sentPayloads.size)
    }

    @Test
    fun handleWrite_nonPtySessionRejectsCtrlCAndKeepsCommandInFlight() = runTest {
        // WHY: in non-PTY sessions, \u0003 is plain stdin bytes that cannot kill the process, so Ctrl-C abort must be rejected.
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "pipe")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"slow_job","session":"pipe","background":true}""",
            )
        )

        val response = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = "{\"action\":\"write\",\"session\":\"pipe\",\"text\":\"\\u0003\"}",
            )
        )
        val error = Json.parseToJsonElement(response).jsonObject["error"]!!.jsonObject

        assertEquals("INVALID_REQUEST", error["code"]!!.jsonPrimitive.content)
        assertNotNull(tool.sessionRegistry.getCommandState("s1"))
    }

    @Test
    fun handleWrite_ptySessionCtrlCAbandonsPendingCommandAndFreesSession() = runTest {
        val tool = TestSessionBuiltin().apply { ctrlCAbort = true }
        tool.sessionRegistry.register(sessionId = "s1", alias = "stuck")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"slow_job","session":"stuck","background":true}""",
            )
        )
        assertNotNull(tool.sessionRegistry.getCommandState("s1"))

        // WHY: Ctrl-C flushes the PTY input queue so the sentinel marker never arrives; explicit abort is required to free the session.
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = "{\"action\":\"write\",\"session\":\"stuck\",\"text\":\"\\u0003\"}",
            )
        )
        assertNull(tool.sessionRegistry.getCommandState("s1"))

        val response = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"next_job","session":"stuck"}""",
            )
        )

        assertNull(Json.parseToJsonElement(response).jsonObject["error"])
        assertEquals(2, tool.sentPayloads.size)
    }

    @Test
    fun handleCommand_onDeadSessionReturnsActionableGoneInsteadOfTimeout() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "dropped")
        tool.deadSessions.add("s1")

        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"ls","session":"s1","timeout":5}""",
            )
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertNull(json["timed_out"])
        val error = json["error"]!!.jsonObject
        assertEquals("INVALID_REQUEST", error["code"]!!.jsonPrimitive.content)
        assertTrue(error["message"]!!.jsonPrimitive.content.contains("gone"))
        assertNull(tool.sessionRegistry.getCommandState("s1"))
    }

    @Test
    fun handleCommand_keepsResultWhenSessionDiesBeforeTailIsCollected() = runTest {
        // WHY: if the session dies after emitting the sentinel but before the collection pipe drains, buffered output and exit code must still be returned.
        val tool = TestSessionBuiltin().apply {
            autoRespondExitCode = 0
            autoRespondOutput = "bye\n"
            bufferVisibleAfterReads = 3
        }
        tool.sessionRegistry.register(sessionId = "s1", alias = "dying")
        tool.deadSessions.add("s1")

        val rawResponse = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"last_breath","session":"dying"}""",
            )
        )
        val json = Json.parseToJsonElement(rawResponse).jsonObject

        assertNull(json["error"])
        assertEquals("exited", json["status"]!!.jsonPrimitive.content)
        assertEquals("0", json["exit_code"]!!.jsonPrimitive.content)
        assertTrue(json["output"]!!.jsonPrimitive.content.contains("bye"))
    }

    @Test
    fun handleSubmit_obeysExecutionRuleInsteadOfBypassingIt() = runTest {
        // WHY: submit appends a newline that executes immediately, so it must pass execution-rule preflight just like command.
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
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "repl2")

        val response = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"submit","session":"repl2","text":"rm -rf /var/tmp/x"}""",
            )
        )
        val error = Json.parseToJsonElement(response).jsonObject["error"]!!.jsonObject

        assertEquals("COMMAND_BLOCKED", error["code"]!!.jsonPrimitive.content)
        assertTrue(error["message"]!!.jsonPrimitive.content.contains("Block rm -rf"))
    }

    @Test
    fun handleRead_repeatsAlreadyReadInsteadOfResendingFullOutput() = runTest {
        val tool = TestSessionBuiltin().apply {
            autoRespondExitCode = 0
            autoRespondOutput = "once_output\n"
        }
        tool.sessionRegistry.register(sessionId = "s1", alias = "once")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"ls","session":"once"}"""
            )
        )

        val second = Json.parseToJsonElement(
            tool.invokeRawJson(
                BuiltinToolRequest(
                    name = "test_session",
                    argumentsJson = """{"action":"read","session":"once"}"""
                )
            )
        ).jsonObject

        assertEquals("", second["output"]!!.jsonPrimitive.content)
        assertEquals("true", second["already_read"]!!.jsonPrimitive.content)
    }

    @Test
    fun handleRead_dropsSentinelPlumbingFromRawInteractiveOutput() = runTest {
        // WHY: interactive read bypasses parseOutput and reads the raw stream, so sentinel plumbing must be stripped at the response boundary.
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "raw")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"job","session":"raw","background":true}""",
            )
        )
        tool.appendOutput(
            "s1",
            "real_line\n__sess_status=\$?; __t=\"__SESSION_EXIT_\"; printf '\\n%s%s:%s__\\n'\n" +
                    "__SESSION_EXIT_deadbeef:0__\n",
        )

        val output = Json.parseToJsonElement(
            tool.invokeRawJson(
                BuiltinToolRequest(
                    name = "test_session",
                    argumentsJson = """{"action":"read","session":"raw"}""",
                )
            )
        ).jsonObject["output"]!!.jsonPrimitive.content

        assertTrue(output.contains("real_line"))
        assertFalse(output.contains("__SESSION_EXIT_"))
        assertFalse(output.contains("__sess_status"))
    }

    @Test
    fun handleRead_survivesSessionBufferDisappearingMidCommand() = runTest {
        val tool = TestSessionBuiltin()
        tool.sessionRegistry.register(sessionId = "s1", alias = "vanishing")
        // WHY: pre-populate buffer so the next command starts with initialOffset > 0.
        tool.appendOutput("s1", "pre_existing_output\n")
        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"command":"slow_job","session":"vanishing","background":true}""",
            )
        )

        tool.sessionBuffers.remove("s1")
        val response = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "test_session",
                argumentsJson = """{"action":"read","session":"vanishing"}""",
            )
        )
        val json = Json.parseToJsonElement(response).jsonObject

        // WHY: when the buffer vanishes, initialOffset > length must not invert the slice range and trigger coerceIn.
        assertNull(json["error"])
        assertEquals("running", json["status"]!!.jsonPrimitive.content)
    }
}
