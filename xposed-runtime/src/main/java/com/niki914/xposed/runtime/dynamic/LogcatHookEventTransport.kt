package com.niki914.xposed.runtime.dynamic

import android.content.Context
import com.niki914.logging.Logger

class LogcatHookEventTransport : HookEventTransport {
    private companion object {
        const val LOG_TAG = "niki914_zafiro_LogcatHookEvent"
        const val CHUNK_SIZE = 3000
    }

    override fun emit(context: Context, event: HookEvent) {
        val encoded = HookEventCodec.encodeSingle(event)
        if (encoded.length <= CHUNK_SIZE) {
            Logger.i(LOG_TAG, encoded)
            return
        }
        var start = 0
        var part = 0
        while (start < encoded.length) {
            val end = minOf(start + CHUNK_SIZE, encoded.length)
            Logger.i(LOG_TAG, "[part=$part] ${encoded.substring(start, end)}")
            start = end
            part++
        }
    }

    override fun flush(context: Context) = Unit
}
