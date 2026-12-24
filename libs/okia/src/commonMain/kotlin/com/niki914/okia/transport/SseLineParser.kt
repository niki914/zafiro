package com.niki914.okia.transport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class SseLineParser {

    fun parse(input: Flow<String>): Flow<SseLine> = flow {
        val buffer = StringBuilder()
        var atStreamStart = true
        var pendingCR = false

        suspend fun emitLine(text: String) {
            emit(
                when {
                    text.startsWith(":") -> SseLine(null)
                    text.isEmpty() -> SseLine("")
                    else -> SseLine(text)
                }
            )
        }

        input.collect { rawChunk ->
            var chunk = rawChunk
            if (atStreamStart) {
                atStreamStart = false
                // WHY: strip UTF-8 BOM only at stream start; mid-stream U+FEFF is literal content.
                if (chunk.startsWith("\uFEFF")) chunk = chunk.substring(1)
            }
            var i = 0
            while (i < chunk.length) {
                when (val c = chunk[i]) {
                    '\n' -> {
                        // WHY: skip \n immediately following a chunk-trailing \r so cross-chunk \r\n emits one line break.
                        if (pendingCR) pendingCR = false
                        else {
                            emitLine(buffer.toString()); buffer.clear()
                        }
                    }

                    '\r' -> {
                        emitLine(buffer.toString())
                        buffer.clear()
                        if (i + 1 < chunk.length && chunk[i + 1] == '\n') {
                            i++
                        } else if (i + 1 == chunk.length) {
                            pendingCR = true
                        }
                    }

                    else -> {
                        pendingCR = false
                        buffer.append(c)
                    }
                }
                i++
            }
        }
        if (buffer.isNotEmpty()) emitLine(buffer.toString())
    }
}
