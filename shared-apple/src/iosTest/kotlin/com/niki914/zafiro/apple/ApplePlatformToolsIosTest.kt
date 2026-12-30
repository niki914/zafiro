// WHY: 保护：iOS 运行时注册 execute_js 内置工具，确保仅 iOS 平台暴露该工具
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
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class ApplePlatformToolsIosTest {

    private lateinit var tempDir: String
    private var activeRuntime: ZafiroAppleRuntime? = null

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-ios-tools-${NSUUID().UUIDString}"
        NSFileManager.defaultManager.createDirectoryAtPath(tempDir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        activeRuntime?.close()
        activeRuntime = null
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun runtimeRegistersExecuteJsOnIos() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }

        val toolNames = runtime.settings.loadBuiltinTools().map { it.name }
        assertTrue(ExecuteJsBuiltin.NAME in toolNames)
    }
}
