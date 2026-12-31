package com.niki914.zafiro.chat.agentic.js

internal object JsGlobMatcher {

    fun toRegex(pattern: String): Regex {
        val normalized = pattern.trim().removePrefix("./")
        val sb = StringBuilder("^")
        var i = 0
        while (i < normalized.length) {
            when (val ch = normalized[i]) {
                '*' -> {
                    val isDoubleStar = i + 1 < normalized.length && normalized[i + 1] == '*'
                    if (isDoubleStar) {
                        val followedBySlash = i + 2 < normalized.length && normalized[i + 2] == '/'
                        if (followedBySlash) {
                            sb.append("(?:.*/)?")
                            i += 3
                        } else {
                            sb.append(".*")
                            i += 2
                        }
                    } else {
                        sb.append("[^/]*")
                        i++
                    }
                }

                '?' -> {
                    sb.append("[^/]")
                    i++
                }

                '[' -> {
                    val closeIndex = normalized.indexOf(']', startIndex = i + 1)
                    if (closeIndex == -1) {
                        sb.append("\\[")
                        i++
                    } else {
                        val content = normalized.substring(i + 1, closeIndex)
                        val body = if (content.startsWith("!") || content.startsWith("^")) {
                            "^" + content.substring(1)
                        } else {
                            content
                        }
                        sb.append("[").append(body).append("]")
                        i = closeIndex + 1
                    }
                }

                '.', '+', '(', ')', '{', '}', '^', '$', '|', '\\' -> {
                    sb.append('\\').append(ch)
                    i++
                }

                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        sb.append('$')
        return Regex(sb.toString())
    }
}
