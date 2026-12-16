package com.niki914.okia.transport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class SseEventParser {

    fun parse(lines: Flow<SseLine>): Flow<SseEvent> = flow {
        val dataBuffer = StringBuilder()
        var eventType: String? = null

        suspend fun dispatch() {
            if (dataBuffer.isNotEmpty()) {
                emit(SseEvent(data = dataBuffer.toString(), event = eventType))
            }
            dataBuffer.clear()
            eventType = null
        }

        lines.collect { line ->
            when {
                line.data == null -> Unit
                line.data.isEmpty() -> dispatch()
                else -> parseField(line.data, dataBuffer) { eventType = it }
            }
        }
        dispatch()
    }

    private fun parseField(
        line: String,
        dataBuffer: StringBuilder,
        setEventType: (String?) -> Unit
    ) {
        val colon = line.indexOf(':')
        if (colon < 0) return
        val name = line.substring(0, colon)
        val value = when {
            colon + 1 >= line.length -> ""
            line[colon + 1] == ' ' -> line.substring(colon + 2)
            else -> line.substring(colon + 1)
        }
        when (name) {
            "data" -> {
                if (dataBuffer.isNotEmpty()) dataBuffer.append('\n')
                dataBuffer.append(value)
            }

            "event" -> setEventType(value)
            else -> Unit
        }
    }
}
