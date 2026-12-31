// WHY: 保护 ConfigStore 的读回退与未知 storeId 拒写——删掉这些用例，缺失/损坏文件被当空配置、IPC 写未知 store 静默建文件时无人拦截
package com.niki914.store

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConfigStoreTest {

    private val fs = InMemoryFileSystem()
    private val store = ConfigStore(fs)

    @BeforeTest
    fun silenceLogger() {
        Logger.install(object : Backend {
            override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
        })
    }

    @Test
    fun missingFileFallsBackToDescriptorDefault() = runTest {
        val descriptor = StoreDescriptorRegistry.require(StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID)

        assertEquals(descriptor.defaultJson, store.readJson(descriptor.id))
        assertTrue(fs.files.isEmpty())
    }

    @Test
    fun malformedFileWithoutSnapshotFallsBackToDescriptorDefault() = runTest {
        val descriptor = StoreDescriptorRegistry.require(StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID)
        fs.files[descriptor.relativePath] = "{broken"

        assertEquals(descriptor.defaultJson, store.readJson(descriptor.id))
    }

    @Test
    fun unknownStoreMutateThrowsAndCreatesNoFile() = runTest {
        val error = try {
            store.mutateJson("unknown.store", "enabled", "true")
            null
        } catch (e: IllegalArgumentException) {
            e
        }

        assertNotNull(error)
        assertTrue(fs.files.isEmpty())
    }
}
