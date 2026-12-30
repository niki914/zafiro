// WHY: 保护：macOS 运行时不注册 execute_js 内置工具，防止非 iOS 平台错误暴露
package com.niki914.zafiro.apple

import com.niki914.zafiro.chat.agentic.buildin.impl.ExecuteJsBuiltin
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse

@OptIn(ExperimentalForeignApi::class)
class ApplePlatformToolsMacosTest {

    private lateinit var tempDir: String
    private var activeRuntime: ZafiroAppleRuntime? = null

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-macos-tools-${NSUUID().UUIDString}"
        NSFileManager.defaultManager.createDirectoryAtPath(tempDir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        activeRuntime?.close()
        activeRuntime = null
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun runtimeDoesNotRegisterExecuteJsOnMacos() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }

        val toolNames = runtime.settings.loadBuiltinTools().map { it.name }
        assertFalse(ExecuteJsBuiltin.NAME in toolNames)
    }
}
