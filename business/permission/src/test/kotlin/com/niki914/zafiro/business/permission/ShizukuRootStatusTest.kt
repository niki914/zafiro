package com.niki914.zafiro.business.permission

import org.junit.Assert.assertEquals
import org.junit.Test

class ShizukuRootStatusTest {
    @Test
    fun `root status is unknown when only shizuku channel reports granted`() {
        val engine = PermissionEngine(
            currentApi = 34,
            handlers = mapOf(
                Channel.ROOT_SHELL to FakeChannelHandler(
                    channel = Channel.ROOT_SHELL,
                    fixedStatus = PermissionState.UNKNOWN,
                ),
                Channel.SHIZUKU to FakeChannelHandler(
                    channel = Channel.SHIZUKU,
                    fixedStatus = PermissionState.GRANTED,
                ),
            ),
        )
        assertEquals(
            PermissionState.UNKNOWN,
            engine.status(Permission.ROOT, PermissionManagerImpl.defaultChain(Permission.ROOT)),
        )
    }
}
