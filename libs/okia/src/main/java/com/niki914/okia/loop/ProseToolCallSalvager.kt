package com.niki914.okia.loop

import com.niki914.okia.message.ContentBlock

/**
 * 从模型正文里抢救被当作普通文本吐出的工具调用。
 *
 * 背景：部分网关/模型会把工具调用写成 Anthropic 风格的 XML 文本
 * （`<function_calls><invoke name="x"><parameter name="y">z</parameter></invoke></function_calls>`），
 * 而不是走结构的 tool_calls 通道。协议层看不到结构化调用，于是整条调用被当成普通
 * 文本回放，工具永不执行，且历史里没有任何失败痕迹可供模型自纠。
 *
 * 这里只负责把「已经完整闭合」的调用块解析出来；是否采纳由调用方按
 * [accept] 判定（名字必须已在 [ToolRegistry] 注册，避免把文档示例误当调用）。
 * 解析是纯函数：不抛异常，残缺片段原样留在正文里。
 *
 * 只在「本轮没有任何结构化 ToolCall」时才应调用——存在真实调用时不改写正文，
 * 避免把模型对格式的正常解释误伤。
 */
internal object ProseToolCallSalvager {

    private const val OPEN_CALLS = "<function_calls>"
    private const val CLOSE_CALLS = "</function_calls>"

    /** 解析结果。text 为移除已采纳调用块后的正文；calls 为抢救出的调用。 */
    data class Result(
        val text: String,
        val calls: List<ContentBlock.ToolCall>,
    ) {
        val hasCalls: Boolean get() = calls.isNotEmpty()
    }

    /**
     * @param text 模型的正文/思考文本
     * @param accept 名字是否是可执行工具（通常 = registry 已注册的 wireName）
     */
    fun salvage(
        text: String,
        accept: (String) -> Boolean,
    ): Result {
        if (OPEN_CALLS !in text) return Result(text, emptyList())

        val calls = mutableListOf<ContentBlock.ToolCall>()
        val kept = StringBuilder()
        var cursor = 0
        while (true) {
            val open = text.indexOf(OPEN_CALLS, cursor)
            if (open < 0) break
            val close = text.indexOf(CLOSE_CALLS, open + OPEN_CALLS.length)
            if (close < 0) break // 残缺：保留原样，交给后续轮次
            val blockEnd = close + CLOSE_CALLS.length
            val inner = text.substring(open + OPEN_CALLS.length, close)
            val parsed = parseInvocations(inner, accept, idSeed = calls.size)
            if (parsed.isEmpty()) {
                // 块内没有可采纳调用：保留原文（可能是文档示例或用户可见说明）
                kept.append(text, cursor, blockEnd)
            } else {
                kept.append(text, cursor, open)
                calls += parsed
            }
            cursor = blockEnd
        }
        kept.append(text, cursor, text.length)
        return Result(kept.toString(), calls)
    }

    private fun parseInvocations(
        inner: String,
        accept: (String) -> Boolean,
        idSeed: Int,
    ): List<ContentBlock.ToolCall> {
        val result = mutableListOf<ContentBlock.ToolCall>()
        var cursor = 0
        while (true) {
            val open = inner.indexOf("<invoke", cursor)
            if (open < 0) break
            val openTagEnd = inner.indexOf('>', open)
            if (openTagEnd < 0) break
            val close = inner.indexOf("</invoke>", openTagEnd)
            if (close < 0) break
            val openTag = inner.substring(open, openTagEnd)
            val name = attribute(openTag, "name")
            if (name == null) {
                cursor = close + "</invoke>".length
                continue
            }
            val body = inner.substring(openTagEnd + 1, close)
            if (accept(name)) {
                result += ContentBlock.ToolCall(
                    id = "salvaged_${idSeed}_${result.size}",
                    name = name,
                    argumentsJson = parametersToJson(body),
                )
            }
            cursor = close + "</invoke>".length
        }
        return result
    }

    /**
     * `<parameter name="k">v</parameter>` 序列 → JSON 对象。值按原样作为字符串，
     * 缺失参数省略。body 里没有 parameter 时返回 `{}`。
     */
    private fun parametersToJson(body: String): String {
        val fields = mutableListOf<Pair<String, String>>()
        var cursor = 0
        while (true) {
            val open = body.indexOf("<parameter", cursor)
            if (open < 0) break
            val openTagEnd = body.indexOf('>', open)
            if (openTagEnd < 0) break
            val close = body.indexOf("</parameter>", openTagEnd)
            if (close < 0) break
            val tag = body.substring(open, openTagEnd)
            val key = attribute(tag, "name")
            if (key != null) {
                val value = body.substring(openTagEnd + 1, close)
                fields += key to value
            }
            cursor = close + "</parameter>".length
        }
        if (fields.isEmpty()) return "{}"
        return buildString {
            append('{')
            fields.forEachIndexed { i, (k, v) ->
                if (i > 0) append(',')
                appendJsonString(k)
                append(':')
                appendJsonString(v)
            }
            append('}')
        }
    }

    private fun attribute(tag: String, name: String): String? {
        val needle = "$name=\""
        val i = tag.indexOf(needle)
        if (i < 0) return null
        val start = i + needle.length
        val end = tag.indexOf('"', start)
        if (end < 0) return null
        return tag.substring(start, end)
    }

    private fun StringBuilder.appendJsonString(value: String) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }
}
