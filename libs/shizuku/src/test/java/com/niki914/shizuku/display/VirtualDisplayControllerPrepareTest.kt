// WHY: 保护：虚拟屏准备流程在纯 Sui（无 Shizuku Manager APK）与未就绪/未授权/绑定失败分支下的结果映射，防止被 isInstalled 提前拦死或混淆 Denied/Unavailable
package com.niki914.shizuku.display

import android.os.IBinder
import android.view.MotionEvent
import android.view.Surface
import com.niki914.shizuku.ShizukuClient
import com.niki914.shizuku.ShizukuExecResult
import com.niki914.shizuku.service.ShizukuUserServiceConnection
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class VirtualDisplayControllerPrepareTest {

    @Test
    fun preparesSuccessfullyOnPureSuiWhenBinderAliveWithoutManagerApp() = runTest {
        val client = FakeShizukuClient(
            isInstalled = false,
            isBinderAlive = true,
            isAuthorized = true,
        )
        var bindCalls = 0
        val controller = RealVirtualDisplayController(
            client = client,
            bindService = {
                bindCalls += 1
                FakeConnection(FakeVirtualDisplayService())
            },
            createHostToken = { fakeBinder() },
        )

        val result = controller.prepare()

        assertEquals(VirtualDisplayPrepareResult.Ready, result)
        assertEquals(1, bindCalls)
    }

    @Test
    fun returnsUnavailableInsteadOfDeniedWhenServiceNotRunning() = runTest {
        val client = FakeShizukuClient(
            isInstalled = true,
            isBinderAlive = false,
            isAuthorized = false,
            awaitBinderResult = false,
        )
        val controller = RealVirtualDisplayController(
            client = client,
            bindService = { error("bindService must not be called when binder is absent") },
            createHostToken = { fakeBinder() },
        )

        val result = controller.prepare()

        assertEquals(VirtualDisplayPrepareResult.Unavailable, result)
        assertEquals(0, client.requestPermissionCalls)
    }

    @Test
    fun returnsDeniedWhenBinderAliveButPermissionRejected() = runTest {
        val client = FakeShizukuClient(
            isInstalled = false,
            isBinderAlive = true,
            isAuthorized = false,
            requestPermissionResult = false,
        )
        val controller = RealVirtualDisplayController(
            client = client,
            bindService = { error("bindService must not be called when permission is denied") },
            createHostToken = { fakeBinder() },
        )

        val result = controller.prepare()

        assertEquals(VirtualDisplayPrepareResult.Denied, result)
        assertEquals(1, client.requestPermissionCalls)
    }

    @Test
    fun returnsBindFailedWhenUserServiceBindFails() = runTest {
        val client = FakeShizukuClient(
            isInstalled = false,
            isBinderAlive = true,
            isAuthorized = true,
        )
        val controller = RealVirtualDisplayController(
            client = client,
            bindService = { null },
            createHostToken = { fakeBinder() },
        )

        val result = controller.prepare()

        assertEquals(VirtualDisplayPrepareResult.BindFailed, result)
    }

    private fun fakeBinder(): IBinder = Proxy.newProxyInstance(
        IBinder::class.java.classLoader,
        arrayOf(IBinder::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "isBinderAlive", "pingBinder" -> true
            else -> null
        }
    } as IBinder

    private class FakeShizukuClient(
        override val isInstalled: Boolean,
        override var isBinderAlive: Boolean,
        override var isAuthorized: Boolean,
        private val awaitBinderResult: Boolean = isBinderAlive,
        private val requestPermissionResult: Boolean = isAuthorized,
    ) : ShizukuClient {
        var requestPermissionCalls: Int = 0
            private set

        override suspend fun awaitBinder(timeoutMillis: Long): Boolean {
            if (awaitBinderResult) {
                isBinderAlive = true
            }
            return awaitBinderResult
        }

        override suspend fun requestPermission(timeoutMillis: Long): Boolean {
            requestPermissionCalls += 1
            if (requestPermissionResult) {
                isAuthorized = true
            }
            return requestPermissionResult
        }

        override suspend fun exec(command: String, timeoutMillis: Long): ShizukuExecResult {
            error("Not expected in prepare() tests")
        }
    }

    private class FakeConnection(
        override val service: IShizukuVirtualDisplayService,
    ) : ShizukuUserServiceConnection<IShizukuVirtualDisplayService> {
        override val isAlive: Boolean = true
        override fun close() = Unit
    }

    private class FakeVirtualDisplayService : IShizukuVirtualDisplayService {
        override fun asBinder(): IBinder? = null
        override fun registerClient(token: IBinder?) = Unit
        override fun createVirtualDisplay(surface: Surface?, width: Int, height: Int, dpi: Int): Int = 1
        override fun releaseDisplay(displayId: Int) = Unit
        override fun startApp(displayId: Int, packageName: String?): Int = 0
        override fun destroy() = Unit
        override fun injectMotionEvent(displayId: Int, event: MotionEvent?) = Unit
    }
}
