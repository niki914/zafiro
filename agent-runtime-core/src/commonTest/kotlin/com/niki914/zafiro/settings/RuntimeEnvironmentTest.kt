// WHY: 保护：RuntimeEnvironment.awaitSettingsGateway 在延迟安装 RuntimeBridge 后能正确唤醒并返回网关实例。
package com.niki914.zafiro.settings

import com.niki914.zafiro.chat.FakeRuntimeSettingsGateway
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertSame

class RuntimeEnvironmentTest {
    @AfterTest
    fun tearDown() {
        RuntimeEnvironment.clearForTest()
    }

    @Test
    fun awaitSettingsGateway_waitsForDelayedBridgeInstall() = runTest {
        val gateway = FakeRuntimeSettingsGateway()
        val awaiting = async { RuntimeEnvironment.awaitSettingsGateway() }

        RuntimeEnvironment.install(
            RuntimeBridge(
                settings = gateway,
                host = object : RuntimeHostGateway {
                    override suspend fun postNotification(
                        title: String,
                        content: String,
                        uri: String?,
                    ): Boolean = false
                },
            )
        )

        assertSame(gateway, awaiting.await())
    }
}
