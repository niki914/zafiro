// WHY: 保护：execute_js 的 fs.* 沙箱边界、路径规范化、读写追加编辑、offset/limit 分片读取、base64 编解码、glob/grep 过滤与根目录保护。
package com.niki914.zafiro.chat.agentic.js

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ExecuteJsFsTest {

    private fun createRunner(
        fs: FakeJsSandboxFileSystem = FakeJsSandboxFileSystem(),
    ): JsSandboxRunner {
        return JsSandboxRunner(
            paths = testSandboxPaths(),
            fileSystem = fs,
            httpEngineProvider = { FakeHttpEngine() },
        )
    }

    @Test
    fun writesReadsSlicesAndAppendsRelativeToWorkspace() = runTest {
        val fs = FakeJsSandboxFileSystem()
        val runner = createRunner(fs)

        val result = runner.execute(
            code = """
                fs.write("notes/log.txt", "line1\nline2\nline3\nline4");
                fs.append("notes/log.txt", "\nline5");
                const slice = fs.read("notes/log.txt", { offset: 2, limit: 2 });
                return { cwd: fs.cwd(), slice, full: fs.read("notes/log.txt") };
            """.trimIndent(),
            timeoutMs = 10_000L,
        )

        val success = assertIs<JsExecutionResult.Success>(result)
        val obj = assertIs<JsonObject>(success.returnValue)
        assertEquals("/sandbox/Zafiro/workspace", (obj["cwd"] as JsonPrimitive).content)
        assertEquals("line2\nline3", (obj["slice"] as JsonPrimitive).content)
        assertEquals("line1\nline2\nline3\nline4\nline5", (obj["full"] as JsonPrimitive).content)
    }

    @Test
    fun readBase64AndWriteBase64RoundTripBinaryBytes() = runTest {
        val fs = FakeJsSandboxFileSystem()
        val runner = createRunner(fs)

        val result = runner.execute(
            code = """
                fs.writeBase64("bin/sample.bin", "AAEC/w==");
                return fs.readBase64("bin/sample.bin");
            """.trimIndent(),
            timeoutMs = 10_000L,
        )

        val success = assertIs<JsExecutionResult.Success>(result)
        assertEquals(JsonPrimitive("AAEC/w=="), success.returnValue)
        assertEquals(listOf<Byte>(0, 1, 2, -1), fs.readBytes("/sandbox/Zafiro/workspace/bin/sample.bin").toList())
    }

    @Test
    fun editReplacesUniqueMatchAndRejectsMissingOrAmbiguous() = runTest {
        val fs = FakeJsSandboxFileSystem()
        val runner = createRunner(fs)

        val result = runner.execute(
            code = """
                fs.write("doc.txt", "alpha beta alpha");
                let missingErr = "";
                try { fs.edit("doc.txt", "gamma", "delta"); } catch (e) { missingErr = e.message; }
                let dupErr = "";
                try { fs.edit("doc.txt", "alpha", "omega"); } catch (e) { dupErr = e.message; }
                fs.edit("doc.txt", "beta", "BETA");
                return { missingErr, dupErr, content: fs.read("doc.txt") };
            """.trimIndent(),
            timeoutMs = 10_000L,
        )

        val success = assertIs<JsExecutionResult.Success>(result)
        val obj = assertIs<JsonObject>(success.returnValue)
        assertTrue((obj["missingErr"] as JsonPrimitive).content.contains("not found"))
        assertTrue((obj["dupErr"] as JsonPrimitive).content.contains("multiple"))
        assertEquals("alpha BETA alpha", (obj["content"] as JsonPrimitive).content)
    }

    @Test
    fun lsStatExistsMkdirMvCpRmOperateAcrossSandboxAndCache() = runTest {
        val fs = FakeJsSandboxFileSystem()
        val runner = createRunner(fs)

        val result = runner.execute(
            code = """
                fs.mkdir("dir/sub");
                fs.write("dir/a.txt", "hello");
                fs.cp("dir/a.txt", env.CACHE + "/copied.txt");
                fs.mv(env.CACHE + "/copied.txt", "dir/moved.txt");
                const names = fs.ls("dir").map(e => e.name);
                const st = fs.stat("dir/moved.txt");
                fs.rm("dir", { recursive: true });
                return { names, isFile: st.isFile, existsAfterRm: fs.exists("dir") };
            """.trimIndent(),
            timeoutMs = 10_000L,
        )

        val success = assertIs<JsExecutionResult.Success>(result)
        val obj = assertIs<JsonObject>(success.returnValue)
        assertEquals(
            listOf("a.txt", "moved.txt", "sub"),
            (obj["names"] as JsonArray).map { (it as JsonPrimitive).content },
        )
        assertTrue((obj["isFile"] as JsonPrimitive).boolean)
        assertEquals(false, (obj["existsAfterRm"] as JsonPrimitive).boolean)
    }

    @Test
    fun rejectsPathsEscapingSandboxAndDeletingRootDirs() = runTest {
        val fs = FakeJsSandboxFileSystem()
        val runner = createRunner(fs)

        val result = runner.execute(
            code = """
                fs.write("a.txt", "keep");
                fs.mkdir("dir/nested");
                const errors = [];
                for (const fn of [
                    () => fs.read("../../etc/passwd"),
                    () => fs.exists("/sandbox/ZafiroEvil/secret.txt"),
                    () => fs.rm(env.SANDBOX, { recursive: true }),
                    () => fs.mv("a.txt", env.SANDBOX),
                    () => fs.cp("a.txt", env.CACHE),
                    () => fs.mv("dir", "dir/sub"),
                    () => fs.cp("dir", "dir"),
                ]) {
                    try { fn(); errors.push("NO_ERROR"); } catch (e) { errors.push(e.message); }
                }
                return errors;
            """.trimIndent(),
            timeoutMs = 10_000L,
        )

        val success = assertIs<JsExecutionResult.Success>(result)
        val errors = (success.returnValue as JsonArray).map { (it as JsonPrimitive).content }
        assertTrue(errors[0].contains("escapes app sandbox"))
        assertTrue(errors[1].contains("escapes app sandbox"))
        assertTrue(errors[2].contains("sandbox root"))
        assertTrue(errors[3].contains("sandbox root"))
        assertTrue(errors[4].contains("sandbox root"))
        assertTrue(errors[5].contains("descendant"))
        assertTrue(errors[6].contains("descendant"))
    }

    @Test
    fun globAndGrepSkipSymlinkEscapesAndDirectoryCycles() = runTest {
        val baseFs = FakeJsSandboxFileSystem()
        baseFs.mkdirs("/sandbox/Zafiro/workspace/tree")
        baseFs.writeBytes("/sandbox/Zafiro/workspace/tree/ok.txt", "needle inside".encodeToByteArray())
        val symlinkFs = object : JsSandboxFileSystem by baseFs {
            override fun canonicalize(path: String): String {
                val norm = baseFs.canonicalize(path)
                return when (norm) {
                    "/sandbox/Zafiro/workspace/tree/escape_link" -> "/outside/secret.txt"
                    "/sandbox/Zafiro/workspace/tree/loop_dir" -> "/sandbox/Zafiro/workspace/tree"
                    else -> norm
                }
            }

            override fun list(dirPath: String): List<JsFileEntry> {
                val entries = baseFs.list(dirPath).toMutableList()
                if (baseFs.canonicalize(dirPath) == "/sandbox/Zafiro/workspace/tree") {
                    entries += JsFileEntry(
                        name = "escape_link",
                        path = "/sandbox/Zafiro/workspace/tree/escape_link",
                        isDirectory = false,
                        size = 16L,
                        modifiedMs = 1_000L,
                    )
                    entries += JsFileEntry(
                        name = "loop_dir",
                        path = "/sandbox/Zafiro/workspace/tree/loop_dir",
                        isDirectory = true,
                        size = 0L,
                        modifiedMs = 1_000L,
                    )
                }
                return entries
            }

            override fun readBytes(path: String): ByteArray {
                if (path.contains("outside") || path.contains("escape_link")) {
                    return "needle leaked".encodeToByteArray()
                }
                return baseFs.readBytes(path)
            }
        }
        val runner = JsSandboxRunner(
            paths = testSandboxPaths(),
            fileSystem = symlinkFs,
            httpEngineProvider = { FakeHttpEngine() },
        )

        val result = runner.execute(
            code = """
                const matched = fs.glob("**/*", "tree");
                const hits = fs.grep("needle", "tree");
                return { matched, hitPaths: hits.map(h => h.path) };
            """.trimIndent(),
            timeoutMs = 10_000L,
        )

        val success = assertIs<JsExecutionResult.Success>(result)
        val obj = assertIs<JsonObject>(success.returnValue)
        val matched = (obj["matched"] as JsonArray).map { (it as JsonPrimitive).content }
        val hitPaths = (obj["hitPaths"] as JsonArray).map { (it as JsonPrimitive).content }
        assertTrue(matched.none { it.contains("outside") })
        assertEquals(listOf("/sandbox/Zafiro/workspace/tree/ok.txt"), hitPaths)
    }

    @Test
    fun globMatchesNestedPatternsAndGrepHonorsIgnoreCaseAndMaxResults() = runTest {
        val fs = FakeJsSandboxFileSystem()
        val runner = createRunner(fs)

        val result = runner.execute(
            code = """
                fs.write("src/a.js", "Hello world\nhello again");
                fs.write("src/nested/b.js", "HELLO nested");
                fs.write("src/nested/c.txt", "hello text");
                const matched = fs.glob("**/*.js", "src");
                const hits = fs.grep("hello", "src", { ignoreCase: true, maxResults: 2 });
                return { matched, hitCount: hits.length, firstLine: hits[0].line };
            """.trimIndent(),
            timeoutMs = 10_000L,
        )

        val success = assertIs<JsExecutionResult.Success>(result)
        val obj = assertIs<JsonObject>(success.returnValue)
        assertEquals(
            listOf(
                "/sandbox/Zafiro/workspace/src/a.js",
                "/sandbox/Zafiro/workspace/src/nested/b.js",
            ),
            (obj["matched"] as JsonArray).map { (it as JsonPrimitive).content },
        )
        assertEquals(2, (obj["hitCount"] as JsonPrimitive).int)
        assertEquals(1, (obj["firstLine"] as JsonPrimitive).int)
    }
}
