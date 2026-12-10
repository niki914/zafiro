// WHY: 保护：QuickJS 沙箱执行契约、并发 suspend 工具桥接、安全冻结与异常/输出边界
package com.niki914.codemode

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CodeModeSandboxTest {
    private val pngSample = "iVBORw0KGgo="
    private val webpSample = "UklGRgAAAABXRUJQ"

    @Test
    fun executesTopLevelAwaitReturnAndCollectedOutputsInOrder() = runTest {
        val sandbox = CodeModeSandbox()
        try {
            val result = sandbox.execute(
                """
                const x = await Promise.resolve(41);
                console.log("step", x);
                text({ ok: true });
                image("data:image/png;base64,$webpSample");
                image({ type: "image", data: "$pngSample" });
                try { exit(); } catch {}
                text("after-exit");
                return "unreachable";
                """.trimIndent(),
            )
            val success = assertIs<CodeModeResult.Success>(result, "Expected Success, got $result")
            assertEquals(null, success.value)
            assertEquals(
                listOf(
                    CodeModeOutputItem.Text("step 41", isConsole = true),
                    CodeModeOutputItem.Text("{\"ok\":true}", isConsole = false),
                    CodeModeOutputItem.Image(webpSample, "image/webp"),
                    CodeModeOutputItem.Image(pngSample, "image/png"),
                ),
                success.output,
            )
        } finally {
            sandbox.close()
        }
    }

    @Test
    fun runsSuspendToolsConcurrentlyViaPromiseAllAndRecordsCalls() = runTest {
        val sandbox = CodeModeSandbox(
            tools = listOf(
                CodeModeTool(name = "echo") { args, _ -> args },
                CodeModeTool(name = "mcp__github__list_issues") { args, _ ->
                    delay(80)
                    buildJsonObject { put("args", args ?: JsonNull) }
                },
                CodeModeTool(name = "slow_b") { args, _ ->
                    delay(80)
                    args
                },
            ),
        )
        try {
            val result = sandbox.execute(
                """
                const [a, b, c] = await Promise.all([
                    tools.mcp.github.list_issues({ state: "open" }),
                    tools.slow_b(2),
                    tools.Echo("ok")
                ]);
                return { a, b, c };
                """.trimIndent(),
            )
            val success = assertIs<CodeModeResult.Success>(result, "Expected Success, got $result")
            val obj = success.value!!.jsonObject
            assertEquals("open", obj["a"]!!.jsonObject["args"]!!.jsonObject["state"]!!.jsonPrimitive.content)
            assertEquals("2", obj["b"]!!.jsonPrimitive.content)
            assertEquals("ok", obj["c"]!!.jsonPrimitive.content)
            assertEquals(3, success.calls.size)
            assertTrue(success.calls.all { it.status == CodeModeCallStatus.OK })
        } finally {
            sandbox.close()
        }
    }

    @Test
    fun propagatesToolRejectionsAndStructuredPropertiesToJsCatch() = runTest {
        val sandbox = CodeModeSandbox(
            tools = listOf(
                CodeModeTool(name = "denied_action") { _, _ ->
                    throw CodeModeToolException(
                        message = "Permission denied",
                        properties = buildJsonObject { put("code", "USER_DENIED") },
                    )
                },
            ),
        )
        try {
            val result = sandbox.execute(
                """
                try {
                    await tools.denied_action({});
                    return { caught: false };
                } catch (e) {
                    return { caught: true, msg: e.message, code: e.code };
                }
                """.trimIndent(),
            )
            val success = assertIs<CodeModeResult.Success>(result, "Expected Success, got $result")
            val obj = success.value!!.jsonObject
            assertEquals("true", obj["caught"]!!.jsonPrimitive.content)
            assertEquals("Permission denied", obj["msg"]!!.jsonPrimitive.content)
            assertEquals("USER_DENIED", obj["code"]!!.jsonPrimitive.content)
            assertEquals(listOf(CodeModeCallStatus.ERROR), success.calls.map { it.status })
        } finally {
            sandbox.close()
        }
    }

    @Test
    fun enforcesOutputLimitsAndPreservesFullOutputForCaller() = runTest {
        val smallSandbox = CodeModeSandbox(
            config = CodeModeSandboxConfig(maxOutputChars = 32, maxOutputItems = 100),
        )
        try {
            val overLimit = smallSandbox.execute("text('12345678901234567890'); text('12345678901234567890');")
            val failure = assertIs<CodeModeResult.Failure>(overLimit)
            assertEquals(CodeModeErrorKind.SCRIPT, failure.error.kind)
            assertEquals("RangeError", failure.error.name)

            val fullResult = smallSandbox.executeSource(
                "// @options: {\"max_output_tokens\": 2}\ntext('abcdefghij');",
            )
            val success = assertIs<CodeModeResult.Success>(fullResult)
            val textOut = assertIs<CodeModeOutputItem.Text>(success.output.single())
            assertEquals("abcdefghij", textOut.text)
        } finally {
            smallSandbox.close()
        }
    }

    @Test
    fun freezesBuiltinsAndHidesHostBridgeFromUntrustedScript() = runTest {
        val sandbox = CodeModeSandbox()
        try {
            val result = sandbox.execute(
                """
                class MyError extends Error {
                    constructor(m) {
                        super(m);
                        this.name = "MyError";
                    }
                }
                const err = new MyError("fine");
                let prototypeBlocked = false;
                try {
                    Error.prototype.name = "Patched";
                } catch (e) {
                    prototypeBlocked = e instanceof TypeError;
                }
                Object.prototype.polluted = 123;
                return {
                    errName: err.name,
                    frozenProto: Object.isFrozen(Object.prototype),
                    prototypeBlocked,
                    polluted: ({}).polluted === undefined,
                    noHostCall: globalThis.__qjs_call === undefined,
                    noHostEmit: globalThis.__qjs_emit === undefined,
                    noHostInit: globalThis.__qjs_init === undefined,
                    noFetch: typeof fetch === "undefined",
                    noTimers: typeof setTimeout === "undefined"
                };
                """.trimIndent(),
            )
            val success = assertIs<CodeModeResult.Success>(result, "Expected Success, got $result")
            val obj = success.value!!.jsonObject
            assertEquals("MyError", obj["errName"]!!.jsonPrimitive.content)
            assertEquals("true", obj["frozenProto"]!!.jsonPrimitive.content)
            assertEquals("true", obj["prototypeBlocked"]!!.jsonPrimitive.content)
            assertEquals("true", obj["polluted"]!!.jsonPrimitive.content)
            assertEquals("true", obj["noHostCall"]!!.jsonPrimitive.content)
            assertEquals("true", obj["noHostEmit"]!!.jsonPrimitive.content)
            assertEquals("true", obj["noHostInit"]!!.jsonPrimitive.content)
            assertEquals("true", obj["noFetch"]!!.jsonPrimitive.content)
            assertEquals("true", obj["noTimers"]!!.jsonPrimitive.content)
        } finally {
            sandbox.close()
        }
    }

    @Test
    fun persistsStoreWritesOnlyOnSuccessAndEnforcesQuotas() = runTest {
        val sandbox = CodeModeSandbox(
            config = CodeModeSandboxConfig(maxStoreValueChars = 64, maxStoreTotalChars = 128),
        )
        try {
            val okResult = sandbox.execute(
                """
                const prev = load("keep");
                store("keep", prev + 1);
                store("drop", undefined);
                try { store("big", "x".repeat(100)); } catch (e) { text(e.name); }
                return prev;
                """.trimIndent(),
                CodeModeExecuteOptions(
                    store = mapOf(
                        "keep" to JsonPrimitive(4),
                        "drop" to JsonPrimitive("bye"),
                    ),
                ),
            )
            val success = assertIs<CodeModeResult.Success>(okResult)
            assertEquals(JsonPrimitive(4), success.value)
            assertEquals(mapOf("keep" to JsonPrimitive(5)), success.storeWrites.set)
            assertEquals(listOf("drop"), success.storeWrites.delete)
            assertEquals(listOf(CodeModeOutputItem.Text("RangeError")), success.output)

            val failedResult = sandbox.execute("store('x', 1); throw new Error('boom');")
            assertIs<CodeModeResult.Failure>(failedResult)
        } finally {
            sandbox.close()
        }
    }
}
