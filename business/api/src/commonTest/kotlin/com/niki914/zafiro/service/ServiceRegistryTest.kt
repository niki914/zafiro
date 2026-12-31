// WHY: 并发 install 多个服务时 CAS 快照替换无更新丢失；写坏成普通 var 读写会随机丢注册项，启动期 requireService 缺失
package com.niki914.zafiro.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServiceRegistryTest {

    @AfterTest
    fun tearDown() {
        ServiceRegistry.clearForTest()
    }

    @Test
    fun concurrentInstallsDoNotLoseEntries() = runTest {
        (0 until 8).map {
            async(Dispatchers.Default) {
                repeat(50) {
                    installService("s")
                    installService(1)
                    installService(1L)
                    installService(1.0)
                    installService(true)
                    installService(listOf("x"))
                }
            }
        }.awaitAll()
        assertEquals("s", findService<String>())
        assertEquals(1, findService<Int>())
        assertEquals(1L, findService<Long>())
        assertEquals(1.0, findService<Double>())
        assertEquals(true, findService<Boolean>())
        assertEquals(listOf("x"), findService<List<String>>())
    }

    @Test
    fun clearRemovesInstalledServices() {
        installService("s")
        ServiceRegistry.clearForTest()
        assertNull(findService<String>())
    }
}
