package com.niki914.zafiro.mcp.service

import com.niki914.zafiro.api.McpServiceStatus
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.chat.util.SilentLoggerRule
import com.niki914.zafiro.settings.model.RuntimeMcpServiceConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference

// WHY: accept loop runs on an independent CoroutineScope where an uncaught bind failure kills the release process via CrashRecorder.
class McpServiceBindFailureTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @Test
    fun occupiedPortYieldsErrorStatusInsteadOfUncaughtException() {
        val occupied = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val escaped = AtomicReference<Throwable?>(null)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> escaped.compareAndSet(null, error) }

        val service = McpServiceImpl(McpToolAdapter(BuiltinToolRegistry(emptyList()))) {
            RuntimeMcpServiceConfig(enabled = true, port = occupied.localPort)
        }
        try {
            runBlocking { service.start() }
            // WHY: uncaught exceptions from the engine dispatcher arrive asynchronously, so wait briefly before asserting.
            Thread.sleep(500)

            assertNull("bind failure leaked to the uncaught exception handler", escaped.get())
            assertTrue(service.status.value is McpServiceStatus.Error)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            runBlocking { service.stop() }
            occupied.close()
        }
    }
}
