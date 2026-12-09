package com.niki914.zafiro.chat

import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.impl.BaseSessionBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ShellBuiltin
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
import com.niki914.zafiro.chat.agentic.shell.TerminalOpenOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import com.niki914.zafiro.chat.util.SilentLoggerRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class ShellBuiltinTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @After
    fun tearDown() {
        runBlocking {
            TerminalSessionPool.closeAll()
        }
        SessionRegistry.clear()
    }

    private class TestShellBuiltin(
        preflight: ToolExecutionPreflight = ToolExecutionPreflight(
            listExecutionRules = { emptyList() },
            permissionsProvider = { null },
        ),
    ) : ShellBuiltin(preflight) {

        private val sessionCounter = AtomicInteger(1)
        val sessionBuffers = ConcurrentHashMap<String, StringBuilder>()
        val openedIdentities = mutableListOf<String>()

        var sessionsAlive: Boolean = true

        override fun isSessionAlive(sessionId: String): Boolean = sessionsAlive

        override suspend fun openLocalSession(
            identity: String,
            workdir: String?
        ): TerminalOpenOutcome {
            val handle = "shell_session_${sessionCounter.getAndIncrement()}"
            openedIdentities.add(identity)
            return TerminalOpenOutcome.Success(
                session = handle,
                identity = identity,
            )
        }

        override suspend fun sendInput(sessionId: String, text: String): Boolean {
            // WHY: BaseSessionBuiltin wraps commands with sentinel token at "$__t" "<token>".
            val token = text.substringAfter("\"\$__t\" \"", "").substringBefore("\"")
            if (token.isNotEmpty()) {
                val output = "output_of_$sessionId"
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
    fun defaultSession_persistsAcrossConsecutiveCommands() = runTest {
        val tool = TestShellBuiltin()

        val resp1 = tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"echo step1"}""")
        )
        val json1 = Json.parseToJsonElement(resp1).jsonObject
        val sessId1 = json1["session_id"]!!.jsonPrimitive.content
        assertEquals("default", json1["alias"]!!.jsonPrimitive.content)
        assertEquals("user", json1["identity"]!!.jsonPrimitive.content)

        val resp2 = tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"echo step2"}""")
        )
        val json2 = Json.parseToJsonElement(resp2).jsonObject
        val sessId2 = json2["session_id"]!!.jsonPrimitive.content

        assertEquals(sessId1, sessId2)
        assertEquals("default", json2["alias"]!!.jsonPrimitive.content)
    }

    @Test
    fun customAlias_createsIsolatedSession() = runTest {
        val tool = TestShellBuiltin()

        val respDefault = tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"echo default"}""")
        )
        val jsonDefault = Json.parseToJsonElement(respDefault).jsonObject
        val defaultId = jsonDefault["session_id"]!!.jsonPrimitive.content

        val respCustom = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"echo custom","alias":"worker_a"}"""
            )
        )
        val jsonCustom = Json.parseToJsonElement(respCustom).jsonObject
        val customId = jsonCustom["session_id"]!!.jsonPrimitive.content

        assertNotEquals(defaultId, customId)
        assertEquals("worker_a", jsonCustom["alias"]!!.jsonPrimitive.content)

        val respCustomAgain = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"echo custom2","alias":"worker_a"}"""
            )
        )
        val jsonCustomAgain = Json.parseToJsonElement(respCustomAgain).jsonObject
        assertEquals(customId, jsonCustomAgain["session_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun defaultSession_withRootIdentity_opensRootSession() = runTest {
        val tool = TestShellBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"whoami","identity":"root"}""")
        )
        val json = Json.parseToJsonElement(resp).jsonObject

        assertEquals("root", json["alias"]!!.jsonPrimitive.content)
        assertEquals("root", json["identity"]!!.jsonPrimitive.content)
        assertEquals(listOf("root"), tool.openedIdentities)
    }

    @Test
    fun defaultSession_differentIdentitiesStaySeparate() = runTest {
        val tool = TestShellBuiltin()

        val userResp = tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"id"}""")
        )
        val rootResp = tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"id","identity":"root"}""")
        )
        val userJson = Json.parseToJsonElement(userResp).jsonObject
        val rootJson = Json.parseToJsonElement(rootResp).jsonObject

        assertNotEquals(userJson["session_id"], rootJson["session_id"])
        assertEquals("default", userJson["alias"]!!.jsonPrimitive.content)
        assertEquals("root", rootJson["alias"]!!.jsonPrimitive.content)
    }

    // WHY: explicit alias binds an identity at creation time, so mismatched identity requests must fail rather than silently running under the old identity.
    @Test
    fun explicitAlias_withConflictingIdentity_fails() = runTest {
        val tool = TestShellBuiltin()

        tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"id","alias":"shared"}""")
        )
        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"id","alias":"shared","identity":"root"}""",
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject
        val errorObj = json["error"]?.jsonObject ?: json

        assertEquals("INVALID_REQUEST", errorObj["code"]?.jsonPrimitive?.content)
        assertTrue(errorObj["message"]!!.jsonPrimitive.content.contains("runs as 'user'"))
        assertEquals(listOf("user"), tool.openedIdentities)
    }

    @Test
    fun explicitSessionId_withConflictingIdentity_fails() = runTest {
        val tool = TestShellBuiltin()

        val firstResp = tool.invokeRawJson(
            BuiltinToolRequest(name = "shell", argumentsJson = """{"command":"id","alias":"shared"}""")
        )
        val sessionId = Json.parseToJsonElement(firstResp).jsonObject["session_id"]!!.jsonPrimitive.content
        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"id","session":"$sessionId","identity":"root"}""",
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject
        val errorObj = json["error"]?.jsonObject ?: json

        assertEquals("INVALID_REQUEST", errorObj["code"]?.jsonPrimitive?.content)
        assertTrue(errorObj["message"]!!.jsonPrimitive.content.contains("runs as 'user'"))
        assertEquals(listOf("user"), tool.openedIdentities)
    }

    @Test
    fun preflight_blocksCommandWhenRuleDenies() = runTest {
        val blockingPreflight = ToolExecutionPreflight(
            listExecutionRules = {
                listOf(
                    RuntimeExecutionRule(
                        id = "rule-rm",
                        name = "Block rm -rf",
                        enabledMode = RuntimeExecutionRuleEnabledMode.ALWAYS,
                        patterns = listOf("""rm\s+-rf.*"""),
                    )
                )
            },
            isUnlocked = { false },
            permissionsProvider = { null },
        )
        val tool = TestShellBuiltin(preflight = blockingPreflight)

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"rm -rf /data/local/tmp"}"""
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject
        val errorObj = json["error"]?.jsonObject ?: json

        assertEquals("COMMAND_BLOCKED", errorObj["code"]?.jsonPrimitive?.content)
        assertTrue(errorObj["message"]!!.jsonPrimitive.content.contains("Block rm -rf"))
    }

    // WHY: preflight must inspect the session's bound identity so reusing a root session without identity param cannot bypass \bsu\b rules.
    @Test
    fun preflight_usesSessionIdentityNotRequestParameter() = runTest {
        val suPreflight = ToolExecutionPreflight(
            listExecutionRules = {
                listOf(
                    RuntimeExecutionRule(
                        id = "su",
                        name = "提权",
                        enabledMode = RuntimeExecutionRuleEnabledMode.ALWAYS,
                        patterns = listOf("""\bsu\b"""),
                    )
                )
            },
            isUnlocked = { false },
            permissionsProvider = { null },
        )
        val tool = TestShellBuiltin(preflight = suPreflight)

        tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"id","alias":"roottest","identity":"root"}""",
            )
        )
        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"cat /data/local/tmp/x","alias":"roottest"}""",
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject
        val errorObj = json["error"]?.jsonObject ?: json

        assertEquals("COMMAND_BLOCKED", errorObj["code"]?.jsonPrimitive?.content)
        assertEquals("su", errorObj["matched_rule_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun receipt_attestsSessionAliasAndIdentity() = runTest {
        val tool = TestShellBuiltin()

        val resp = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"id","alias":"root_proc","identity":"root"}""",
            )
        )
        val json = Json.parseToJsonElement(resp).jsonObject

        assertNotNull(json["session_id"])
        assertEquals("root_proc", json["alias"]!!.jsonPrimitive.content)
        assertEquals("root", json["identity"]!!.jsonPrimitive.content)
        assertEquals("exited", json["status"]!!.jsonPrimitive.content)
        assertEquals("0", json["exit_code"]!!.jsonPrimitive.content)
    }

    @Test
    fun explicitSession_rejectsAndCleansDeadSession() = runTest {
        val tool = TestShellBuiltin()
        val resp1 = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"echo 1","alias":"test_dead"}"""
            )
        )
        val json1 = Json.parseToJsonElement(resp1).jsonObject
        val sessionId = json1["session_id"]!!.jsonPrimitive.content
        assertNotNull(SessionRegistry.findById(sessionId))

        tool.sessionsAlive = false

        val resp2 = tool.invokeRawJson(
            BuiltinToolRequest(
                name = "shell",
                argumentsJson = """{"command":"echo 2","session":"$sessionId"}"""
            )
        )
        val json2 = Json.parseToJsonElement(resp2).jsonObject
        val errorObj = json2["error"]?.jsonObject ?: json2

        assertEquals("INVALID_REQUEST", errorObj["code"]?.jsonPrimitive?.content)
        assertTrue(errorObj["message"]!!.jsonPrimitive.content.contains("is gone"))
        assertTrue(SessionRegistry.findById(sessionId) == null)
    }
}
