// WHY: 保护 AgentRuntimeService 的 Binder 入口在事务内校验调用方 UID，拦截未授权第三方应用调用 submit/cancel/resetConversation
package com.niki914.zafiro.runtime.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.niki914.zafiro.runtime.ipc.IAgentRuntimeService
import com.niki914.zafiro.runtime.ipc.IRenderFrameCallback
import com.niki914.zafiro.runtime.ipc.RenderFrame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
class AgentRuntimeServiceAuthTest {

    private fun bindStubAsUnauthorizedCaller(): IAgentRuntimeService {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val unauthorizedUid = 99_999
        shadowOf(context.packageManager).setPackagesForUid(unauthorizedUid, "com.evil.untrusted")
        val service = Robolectric.buildService(AgentRuntimeService::class.java).get()
        val binder = service.onBind(null)
        ShadowBinder.setCallingUid(unauthorizedUid)
        return IAgentRuntimeService.Stub.asInterface(binder)!!
    }

    @Test
    fun unauthorizedCallerCannotSubmitCancelOrResetConversation() {
        val stub = bindStubAsUnauthorizedCaller()
        val noopCallback = object : IRenderFrameCallback.Stub() {
            override fun onFrame(frame: RenderFrame?) = Unit
        }

        assertThrows(SecurityException::class.java) {
            stub.submit("hello", noopCallback)
        }
        assertThrows(SecurityException::class.java) {
            stub.cancel()
        }
        assertThrows(SecurityException::class.java) {
            stub.resetConversation()
        }
        assertNull(stub.getStoreBinder())
    }
}
