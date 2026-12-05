package com.niki914.zafiro.chat.agentic.python

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.niki914.logging.Logger
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.okia.mcp.McpTransport
import com.niki914.okia.mcp.StdioProcess
import com.niki914.okia.mcp.StdioProcessLauncher
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * approach A 的宿主实现：把 Python MCP stdio 服务器跑在 App 自带的 Chaquopy
 * `:python` 进程里——不依赖 Termux、不需要 root 或任何 Shizuku 变体，凡能运行
 * 本 App 的用户都可用。
 *
 * Chaquopy 是嵌入式解释器（没有独立 python 可执行文件可 spawn），所以这里不进
 * 行真实进程创建：在 cacheDir 下建一对命名 FIFO，Java 侧打开读写端，Python 侧
 * （IPC 调 `mcp_stdio.start_stdio_server`）以同样的 FIFO 作为服务器的 stdin/
 * stdout。对上层 [StdioProcess] 而言就是一对象牙管道，与真实子进程同构。
 *
 * FIFO 的 open 会阻塞直到对端 open，因此 Python 启动与 Java 侧两端打开必须并发
 * 进行（三线程 + 计数闩），否则相互等待死锁。
 */
class ChaquopyStdioLauncher(
    /** 惰性解析 cacheDir（ContextProvider 可能尚未就绪）；返回 null 时启动失败。 */
    private val cacheDir: () -> File?,
    private val startServer: suspend (serverDir: String, moduleName: String) -> String?,
    private val stopServer: suspend (serverDir: String) -> String?,
) : StdioProcessLauncher {

    private val counter = AtomicLong(0)

    @Suppress("TooGenericExceptionCaught") // 启动涉及 FIFO/线程/IO 多种异常，统一兜底转 null
    override fun launch(transport: McpTransport.Stdio): StdioProcess? {
        val module = transport.command.trim()
        if (module.isEmpty()) {
            Logger.w(LOG_TAG, "stdio launch rejected: empty python module name")
            return null
        }
        val baseDir = cacheDir()
        if (baseDir == null) {
            Logger.w(LOG_TAG, "stdio launch rejected: cacheDir unavailable")
            return null
        }
        val dir = File(File(baseDir, "mcp_stdio"), "s${counter.incrementAndGet()}-${System.nanoTime()}")
        if (!dir.mkdirs() && !dir.isDirectory) {
            Logger.w(LOG_TAG, "stdio launch rejected: cannot create ${dir.path}")
            return null
        }
        val inPath = File(dir, "in").path
        val outPath = File(dir, "out").path
        return try {
            makeFifo(inPath)
            makeFifo(outPath)
            openPairConcurrently(dir.path, module, inPath, outPath)
        } catch (e: Exception) { // githooks:ignore bare-catch
            Logger.w(LOG_TAG, "stdio launch failed module=$module dir=${dir.path}: ${e.message}")
            runCatchingCancellable { dir.deleteRecursively() }
            null
        }
    }

    /**
     * 三路并发：python 启动、open(in, 读)、open(out, 写)。三者都成功才算建立；
     * 任一失败则关掉已开的流、清理目录并返回 null。整体有超时兜底。
     */
    @Suppress("TooGenericExceptionCaught") // 三线程打开的异常类型不可穷举，统一上报
    private fun openPairConcurrently(
        serverDir: String,
        module: String,
        inPath: String,
        outPath: String,
    ): StdioProcess? {
        val latch = CountDownLatch(3)
        // 服务器：in=读（请求）、out=写（响应）。
        // 客户端（Java）：in=写、out=读——方向必须相反，否则 read-read/write-write 互等。
        val clientOutRef = AtomicReference<FileOutputStream?>() // 写 in
        val clientInRef = AtomicReference<FileInputStream?>()    // 读 out
        val errorRef = AtomicReference<Throwable?>()
        val statusRef = AtomicReference<String?>()

        fun spawn(name: String, body: () -> Unit) {
            Thread({
                try {
                    body()
                } catch (t: Throwable) {
                    errorRef.compareAndSet(null, t)
                } finally {
                    latch.countDown()
                }
            }, "chars-stdio-$name").apply { isDaemon = true }.start()
        }

        spawn("python") {
            statusRef.set(runBlocking { startServer(serverDir, module) })
        }
        spawn("open-in-write") {
            clientOutRef.set(FileOutputStream(inPath))
        }
        spawn("open-out-read") {
            clientInRef.set(FileInputStream(outPath))
        }

        if (!latch.await(OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            runCatchingCancellable { clientOutRef.get()?.close() }
            runCatchingCancellable { clientInRef.get()?.close() }
            throw IllegalStateException("timed out opening stdio FIFOs for $serverDir")
        }
        errorRef.get()?.let { t ->
            runCatchingCancellable { clientOutRef.get()?.close() }
            runCatchingCancellable { clientInRef.get()?.close() }
            throw IllegalStateException("failed opening stdio FIFOs: ${t.message}", t)
        }
        val input = clientInRef.get() ?: throw IllegalStateException("stdio output(read) FIFO not opened")
        val output = clientOutRef.get() ?: throw IllegalStateException("stdio input(write) FIFO not opened")

        val status = statusRef.get()
        Logger.i(LOG_TAG, "python stdio server start module=$module status=$status dir=$serverDir")
        if (status != null && status.contains("import_error")) {
            runCatchingCancellable { input.close() }
            runCatchingCancellable { output.close() }
            throw IllegalStateException("python stdio server failed to import: $status")
        }

        return object : StdioProcess {
            override val input: InputStream = input
            override val output: OutputStream = output

            override fun destroy() {
                runCatchingCancellable { input.close() }
                runCatchingCancellable { output.close() }
                runCatchingCancellable { runBlocking { stopServer(serverDir) } }
                runCatchingCancellable { File(serverDir).deleteRecursively() }
            }
        }
    }

    private fun makeFifo(path: String) {
        try {
            Os.mkfifo(path, OsConstants.S_IRUSR or OsConstants.S_IWUSR)
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.EEXIST) throw e
        }
    }

    private companion object {
        private const val LOG_TAG = "niki914_zafiro_ChaquopyStdio"
        private const val OPEN_TIMEOUT_SECONDS = 20L
    }
}
