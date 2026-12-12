package com.niki914.dexcompiler.ipc

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import com.niki914.dexcompiler.InProcessDexCompiler
import com.niki914.logging.Logger
import kotlinx.coroutines.runBlocking

class DexCompilerService : Service() {
    private val compiler: InProcessDexCompiler by lazy {
        InProcessDexCompiler(applicationContext)
    }

    private val binder = object : IDexCompilerService.Stub() {
        override fun warmUp() {
            compiler.warmUp()
        }

        override fun compile(request: Bundle): Bundle {
            val sources = CompileIpcCodec.decodeRequest(request)
            // WHY: AIDL binder calls execute on Binder pool threads; runBlocking bridges the suspend compile API synchronously.
            val result = runBlocking { compiler.compile(sources) }
            return CompileIpcCodec.encodeResult(result)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onUnbind(intent: Intent?): Boolean {
        Logger.i(TAG, "All clients unbound; releasing compiler toolchain")
        compiler.release()
        stopSelf()
        return false
    }

    override fun onDestroy() {
        compiler.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "niki914_zafiro_DexCompilerService"
    }
}
