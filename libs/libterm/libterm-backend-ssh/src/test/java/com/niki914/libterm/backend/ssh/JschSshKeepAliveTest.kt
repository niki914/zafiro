// WHY: 保护：JSch SSH 会话保活配置（serverAliveInterval / serverAliveCountMax）与非法边界值校验，防止回归到 JSch 默认 countMax=1 导致息屏断连
package com.niki914.libterm.backend.ssh

import com.jcraft.jsch.JSch
import com.niki914.libterm.SshAuth
import com.niki914.libterm.SshOpenOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JschSshKeepAliveTest {

    @Test
    fun appliesServerAliveIntervalAndCountMaxToJschSession() {
        val factory = JschSshShellAdapterFactory()
        val session = JSch().getSession("alice", "127.0.0.1", 22)
        val options = SshOpenOptions(
            host = "127.0.0.1",
            username = "alice",
            auth = SshAuth.Password("secret"),
            serverAliveIntervalMillis = 45_000,
            serverAliveCountMax = 8,
        )

        factory.configureKeepAlive(session, options)

        assertEquals(45_000, session.serverAliveInterval)
        assertEquals(8, session.serverAliveCountMax)
    }

    @Test
    fun rejectsNonPositiveServerAliveCountMax() {
        assertFailsWith<IllegalArgumentException> {
            SshOpenOptions(
                host = "127.0.0.1",
                username = "alice",
                auth = SshAuth.Password("secret"),
                serverAliveCountMax = 0,
            )
        }
    }
}
