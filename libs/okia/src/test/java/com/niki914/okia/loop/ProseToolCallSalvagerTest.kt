// 保护：模型把工具调用写成 <function_calls> XML 正文时的抢救解析——
// 未注册名字/残缺块必须保留原文，已注册调用必须被抽出并转成结构化参数。
package com.niki914.okia.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProseToolCallSalvagerTest {

    private val acceptAll: (String) -> Boolean = { true }

    @Test
    fun extractsSingleInvocationAndStripsBlockFromText() {
        val text = """
            Before.
            <function_calls>
            <invoke name="shell">
            <parameter name="command">ls -la</parameter>
            </invoke>
            </function_calls>
            After.
        """.trimIndent()

        val result = ProseToolCallSalvager.salvage(text, acceptAll)

        assertTrue(result.hasCalls)
        assertEquals(1, result.calls.size)
        val call = result.calls.single()
        assertEquals("shell", call.name)
        assertEquals("""{"command":"ls -la"}""", call.argumentsJson)
        assertEquals("Before.\n\nAfter.", result.text.trim())
    }

    @Test
    fun unregisteredNameIsLeftAsTextNotSalvaged() {
        val text = "<function_calls><invoke name=\"doc\"><parameter name=\"x\">1</parameter></invoke></function_calls>"

        val result = ProseToolCallSalvager.salvage(text) { it == "shell" }

        assertFalse(result.hasCalls)
        assertEquals(text, result.text)
    }

    @Test
    fun unterminatedBlockIsLeftIntact() {
        val text = "<function_calls><invoke name=\"shell\"><parameter name=\"command\">ls"

        val result = ProseToolCallSalvager.salvage(text, acceptAll)

        assertFalse(result.hasCalls)
        assertEquals(text, result.text)
    }

    @Test
    fun multipleInvocationsInOneBlockProduceOrderedCalls() {
        val text = """
            <function_calls>
            <invoke name="shell"><parameter name="command">a</parameter></invoke>
            <invoke name="ssh"><parameter name="command">b</parameter></invoke>
            </function_calls>
        """.trimIndent()

        val result = ProseToolCallSalvager.salvage(text, acceptAll)

        assertEquals(listOf("shell", "ssh"), result.calls.map { it.name })
        assertEquals(listOf("""{"command":"a"}""", """{"command":"b"}"""), result.calls.map { it.argumentsJson })
    }

    @Test
    fun specialCharactersInParameterValueAreJsonEscaped() {
        val text = "<function_calls><invoke name=\"shell\"><parameter name=\"command\">echo \"a\\b\"</parameter></invoke></function_calls>"

        val result = ProseToolCallSalvager.salvage(text, acceptAll)

        val json = result.calls.single().argumentsJson
        assertEquals("""{"command":"echo \"a\\b\""}""", json)
    }

    @Test
    fun invocationWithoutParametersYieldsEmptyObject() {
        val text = "<function_calls><invoke name=\"shell\"></invoke></function_calls>"

        val result = ProseToolCallSalvager.salvage(text, acceptAll)

        assertEquals("{}", result.calls.single().argumentsJson)
    }

    @Test
    fun bareInvokeWithoutWrapperIsSalvagedAndStripped() {
        // 真实失败案例：模型直接吐 <invoke>（无 <function_calls>）并捏造 <result>
        val text = "Let me look.\n" +
            "<invoke name=\"screen_operation\"><parameter name=\"operation\">read</parameter>" +
            "<parameter name=\"screen\">phone</parameter></invoke>\n" +
            "<result>{\"ok\":true,\"data\":{\"fake\":1}}</result>\nDone."

        val result = ProseToolCallSalvager.salvage(text, acceptAll)

        assertEquals(1, result.calls.size)
        assertEquals("screen_operation", result.calls.single().name)
        assertTrue("fabricated <result> must be stripped", "<result>" !in result.text)
        assertTrue("invoke markup must be stripped", "<invoke" !in result.text)
        assertTrue(result.text.contains("Done."))
    }

    @Test
    fun bareInvokeForUnknownToolIsLeftAsText() {
        val text = "Use <invoke name=\"does_not_exist\"><parameter name=\"x\">1</parameter></invoke> here"
        val result = ProseToolCallSalvager.salvage(text) { it == "shell" }
        assertFalse(result.hasCalls)
        assertTrue(result.text.contains("<invoke"))
    }

    @Test
    fun resultBlockWithoutAnyInvokeIntentIsPreserved() {
        // 纯正文提到 <result>，且没有工具意图 —— 不改写（避免误吞正常文本）
        val text = "The HTML shows <result> tags in the docs."
        val result = ProseToolCallSalvager.salvage(text, acceptAll)
        assertEquals(text, result.text)
    }

    @Test
    fun wrappedBlockAlsoStripsFabricatedResult() {
        val text = "<function_calls><invoke name=\"shell\"><parameter name=\"command\">ls</parameter></invoke></function_calls>" +
            "<result>fake output</result>"
        val result = ProseToolCallSalvager.salvage(text, acceptAll)
        assertEquals(1, result.calls.size)
        assertTrue("<result>" !in result.text)
    }
}
