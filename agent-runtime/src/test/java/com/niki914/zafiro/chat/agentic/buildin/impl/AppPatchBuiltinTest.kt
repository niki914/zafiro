// WHY: 保护：app_patch 工具面契约——create/list/build/set_stage 的参数形状（含对象形式 targets）与回执文本，schema 与解析器不一致时模型会填错参数。
package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.PatchBuildResult
import com.niki914.zafiro.api.PatchDiagnostic
import com.niki914.zafiro.api.PatchOpResult
import com.niki914.zafiro.api.PatchPaths
import com.niki914.zafiro.api.PatchSuiteSummary
import com.niki914.zafiro.api.PatchTarget
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppPatchBuiltinTest {

    private val tool = AppPatchBuiltin()

    @Before
    fun setUp() {
        ServiceRegistry.clearForTest()
    }

    @After
    fun tearDown() {
        ServiceRegistry.clearForTest()
    }

    @Test
    fun createListBuildAndCompileFailure_formatsPathsAndDiagnostics() = runBlocking {
        var forceFlag = false
        var failBuild = false
        val fakeService = object : AppPatchService {
            override fun paths() = PatchPaths("/data/files/dynamic_hooks/hooks", "/data/files/dynamic_hooks/events")

            override fun listSuites() = listOf(
                PatchSuiteSummary(
                    name = "bili-skip",
                    description = "skip",
                    targets = listOf(PatchTarget("tv.danmaku.bili", false)),
                    stage = "draft",
                    enabled = true,
                    suiteDir = "/data/files/dynamic_hooks/hooks/bili-skip",
                    srcDir = "/data/files/dynamic_hooks/hooks/bili-skip/src",
                    sourceFileCount = 2,
                    hasBuild = true,
                    dirty = false,
                    tripped = false,
                    entryClass = "com.bili.MainHook",
                    updatedAtMs = 1L,
                )
            )

            override suspend fun createSuite(
                name: String,
                targets: List<PatchTarget>,
                description: String,
                enabled: Boolean,
            ): PatchOpResult = PatchOpResult.Success(
                name = name,
                suiteDir = "/data/files/dynamic_hooks/hooks/$name",
                srcDir = "/data/files/dynamic_hooks/hooks/$name/src",
                eventsDir = "/data/files/dynamic_hooks/events",
                message = "Created patch suite '$name'.",
            )

            override suspend fun buildSuite(name: String, force: Boolean): PatchBuildResult {
                forceFlag = force
                return if (failBuild) {
                    PatchBuildResult.CompileFailure(
                        diagnostics = listOf(PatchDiagnostic("src/com/bili/MainHook.java", 12, 4, "cannot find symbol")),
                        totalMs = 15L,
                    )
                } else {
                    PatchBuildResult.Success(
                        name = name,
                        entryClass = "com.bili.MainHook",
                        cached = !force,
                        dexBytes = 2048,
                        totalMs = 0L,
                        suiteDir = "/data/files/dynamic_hooks/hooks/$name",
                        eventsDir = "/data/files/dynamic_hooks/events",
                    )
                }
            }

            override suspend fun moveSuite(fromName: String, toName: String) =
                PatchOpResult.Success(toName, "/h/$toName", "/h/$toName/src", "/e", "Moved")

            override suspend fun deleteSuite(name: String) =
                PatchOpResult.Success(name, "/h/$name", "/h/$name/src", "/e", "Deleted")

            override suspend fun setEnabled(name: String, enabled: Boolean) =
                PatchOpResult.Success(name, "/h/$name", "/h/$name/src", "/e", "Updated")

            override fun setStage(name: String, stage: String) =
                PatchOpResult.Success(name, "/h/$name", "/h/$name/src", "/e", "Set patch suite '$name' stage=$stage.")

            override fun resetTrip(name: String, packageName: String?, processName: String?) =
                PatchOpResult.Success(name, "/h/$name", "/h/$name/src", "/e", "Reset")
        }
        installService<AppPatchService>(fakeService)

        val created = call("""{"operation":"create","name":"bili-skip","targets":["tv.danmaku.bili"]}""")
        assertEquals(TextToolResult.Status.Success, created.status)
        assertTrue(created.payload.contains("src_dir=/data/files/dynamic_hooks/hooks/bili-skip/src"))
        assertTrue(created.payload.contains("events_dir=/data/files/dynamic_hooks/events"))

        val listed = call("""{"operation":"list"}""")
        assertEquals(TextToolResult.Status.Success, listed.status)
        assertTrue(listed.payload.contains("bili-skip"))
        assertTrue(listed.payload.contains("dirty=false"))
        assertTrue(listed.payload.contains("stage=draft"))
        assertTrue(listed.payload.contains("entry=com.bili.MainHook"))

        val createdWithObjectTarget = call(
            """{"operation":"create","name":"bili-ads-v2","targets":[{"package_name":"tv.danmaku.bili","include_sub_processes":true}]}"""
        )
        assertEquals(TextToolResult.Status.Success, createdWithObjectTarget.status)

        val staged = call("""{"operation":"set_stage","name":"bili-skip","stage":"installed"}""")
        assertEquals(TextToolResult.Status.Success, staged.status)
        assertTrue(staged.payload.contains("stage=installed"))

        val built = call("""{"operation":"build","name":"bili-skip","force":true}""")
        assertEquals(TextToolResult.Status.Success, built.status)
        assertTrue(forceFlag)
        assertTrue(built.payload.contains("entry=com.bili.MainHook"))

        failBuild = true
        val failed = call("""{"operation":"build","name":"bili-skip"}""")
        assertEquals(TextToolResult.Status.Failure, failed.status)
        assertEquals("COMPILE_FAILED", failed.code)
        assertTrue(failed.payload.contains("src/com/bili/MainHook.java:12:4: cannot find symbol"))
    }

    @Test
    fun missingService_returnsServiceUnavailable() = runBlocking {
        val result = call("""{"operation":"list"}""")
        assertEquals(TextToolResult.Status.Failure, result.status)
        assertEquals("SERVICE_UNAVAILABLE", result.code)
    }

    private suspend fun call(argumentsJson: String): TextToolResult {
        val raw = tool.invokeRawJson(BuiltinToolRequest("app_patch", argumentsJson))
        return TextToolResultCodec.decode(raw) ?: error("failed to decode text tool result: $raw")
    }
}
