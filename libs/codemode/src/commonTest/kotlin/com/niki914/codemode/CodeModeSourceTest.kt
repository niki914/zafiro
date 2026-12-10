// WHY: 保护：// @options: 指令解析与行号保留，畸形/错位/越界选项必须被严格拒绝而非静默忽略
package com.niki914.codemode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CodeModeSourceTest {
    @Test
    fun parsesFirstLineOptionsAndPreservesLineNumbers() {
        val parsed = parseCodemodeSource("  // @options: {\"max_output_tokens\":0,\"timeout_ms\":1500}\r\ntext(1)")
        assertEquals(0, parsed.options.maxOutputTokens)
        assertEquals(1500, parsed.options.timeoutMs)
        assertEquals("\ntext(1)", parsed.code)
    }

    @Test
    fun rejectsMisplacedOptionsLine() {
        val error = assertFailsWith<CodeModeSourceError> {
            parseCodemodeSource("// header\n// @options: {\"timeout_ms\": 1000}\nwhile (true) {}")
        }
        assertEquals(
            "The // @options: line must be the first line of the input; found one on line 2",
            error.message,
        )
    }

    @Test
    fun rejectsEmptyOrInvalidOptionsDirectives() {
        val invalidInputs = listOf(
            "  \n",
            "// @options:\ntext(1)",
            "// @options: [1]\ntext(1)",
            "// @options: {\"yield\": 1}\ntext(1)",
            "// @options: {\"max_output_tokens\": -1}\ntext(1)",
            "// @options: {\"timeout_ms\": 0}\ntext(1)",
            "// @options: {\"timeout_ms\": 100}\n  \n",
        )
        for (input in invalidInputs) {
            assertFailsWith<CodeModeSourceError>("Expected failure for: $input") {
                parseCodemodeSource(input)
            }
        }
    }
}
