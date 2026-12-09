package com.niki914.zafiro.chat.agentic.python

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// WHY: runs Chaquopy in the isolated :python process on a dedicated HandlerThread so the interpreter main thread stays stable and GIL deadlocks can be reclaimed by killing the process.
class PythonWorkerService : Service() {

    private val pythonThread = HandlerThread("python-main").apply { start() }
    private val pythonHandler = Handler(pythonThread.looper)
    private val ready = CountDownLatch(1)

    @Volatile
    private var initFailure: Throwable? = null

    override fun onCreate() {
        super.onCreate()
        pythonHandler.post {
            try {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(applicationContext))
                }
                // WHY: runtime.py writes output files under ZAFIRO_CACHE_DIR because /tmp is not writable on Android.
                Python.getInstance()
                    .getModule("os")
                    .get("environ")!!
                    .callAttr(
                        "__setitem__",
                        "ZAFIRO_CACHE_DIR",
                        applicationContext.cacheDir.absolutePath
                    )
            } catch (t: Throwable) {
                initFailure = t
            } finally {
                ready.countDown()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = Stub()

    override fun onDestroy() {
        pythonThread.quitSafely()
        super.onDestroy()
    }

    private fun awaitReady() {
        if (!ready.await(30, TimeUnit.SECONDS)) {
            throw IllegalStateException("Python interpreter failed to start within 30s")
        }
        initFailure?.let { throw it }
    }

    private inner class Stub : IPythonWorkerService.Stub() {
        override fun exec(code: String?, timeoutMs: Long): PyExecResult {
            awaitReady()
            val py = Python.getInstance()
            val runtime = py.getModule("runtime")
            val result = runtime.callAttr(
                "exec_code",
                code ?: "",
                timeoutMs / 1000.0
            )
            val status = when (result.callAttr("get", "status").toString()) {
                "timeout" -> PyExecResult.Status.TIMEOUT
                "exec_error" -> PyExecResult.Status.EXEC_ERROR
                else -> PyExecResult.Status.OK
            }
            val filePath = result.callAttr("get", "file_path").toString().ifEmpty { null }
            val inlineText = result.callAttr("get", "inline_text").toString().ifEmpty { null }
            return PyExecResult(status, filePath, inlineText)
        }

        override fun ping(): String? {
            awaitReady()
            val py = Python.getInstance()
            return py.getModule("time").callAttr("time").toString()
        }

        override fun kill() {
            // WHY: kills :python directly without acquiring the GIL so stuck native code can always be reclaimed.
            Process.killProcess(Process.myPid())
        }
    }
}
