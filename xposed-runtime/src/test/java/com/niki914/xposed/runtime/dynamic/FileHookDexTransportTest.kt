// WHY: 保护：本地种植套件的装载资格与本地熔断——sha 校验漏掉会装载被篡改/半成品 dex，attempts 计数或清零写坏会让必崩套件无限重启目标 App 或误杀正常套件。
package com.niki914.xposed.runtime.dynamic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class FileHookDexTransportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun writePlantedSuite(
        root: File,
        suiteName: String,
        dexBytes: ByteArray,
        sha256: String = sha256Hex(dexBytes),
        includeSubProcesses: Boolean = false
    ): File {
        val suiteDir = File(root, suiteName)
        suiteDir.mkdirs()
        File(suiteDir, HookTransportContract.LOCAL_DEX_FILE).writeBytes(dexBytes)
        File(suiteDir, HookTransportContract.LOCAL_MANIFEST_FILE).writeText(
            """
            bundleId=$suiteName
            entryClass=com.example.HookMain
            sha256=$sha256
            dexSizeBytes=${dexBytes.size}
            includeSubProcesses=$includeSubProcesses
            """.trimIndent(),
            Charsets.UTF_8
        )
        return suiteDir
    }

    @Test
    fun pullReturnsValidSuiteAndRecordsAttempt() {
        val root = tempFolder.newFolder("planted")
        val dex = byteArrayOf(1, 2, 3, 4)
        writePlantedSuite(root, "suite-a", dex)
        val transport = FileHookDexTransport(root)

        val bundles = transport.pullLocalBundles("com.example.target", "com.example.target")

        assertEquals(1, bundles.size)
        assertEquals("suite-a", bundles[0].bundleId)
        assertTrue(bundles[0].fromLocalFile)
        assertArrayEquals(dex, bundles[0].dexBytes)
        val attemptsText = File(File(root, "suite-a"), "attempts-com.example.target").readText()
        assertEquals("1", attemptsText)
    }

    @Test
    fun pullSkipsSubProcessWhenSuiteExcludesIt() {
        val root = tempFolder.newFolder("planted")
        val suiteDir = writePlantedSuite(root, "suite-a", byteArrayOf(1, 2, 3, 4))
        val transport = FileHookDexTransport(root)

        val bundles = transport.pullLocalBundles("com.example.target", "com.example.target:push")

        assertEquals(0, bundles.size)
        assertFalse(File(suiteDir, "attempts-com.example.target_push").exists())
    }

    @Test
    fun onBundleLoadedClearsAttemptCounter() {
        val root = tempFolder.newFolder("planted")
        writePlantedSuite(root, "suite-a", byteArrayOf(1, 2, 3, 4), includeSubProcesses = true)
        val transport = FileHookDexTransport(root)
        transport.pullLocalBundles("com.example.target", "com.example.target:push")
        val attemptsFile = File(File(root, "suite-a"), "attempts-com.example.target_push")
        assertTrue(attemptsFile.isFile)

        transport.onBundleLoaded("suite-a")

        assertFalse(attemptsFile.exists())
    }

    @Test
    fun pullSkipsSuiteWithCorruptedDex() {
        val root = tempFolder.newFolder("planted")
        writePlantedSuite(root, "suite-a", byteArrayOf(1, 2, 3, 4), sha256 = "0".repeat(64))
        val transport = FileHookDexTransport(root)

        val bundles = transport.pullLocalBundles("com.example.target", "com.example.target")

        assertEquals(0, bundles.size)
    }

    @Test
    fun pullTripsAndDeletesSuiteAfterTwoFailedAttempts() {
        val root = tempFolder.newFolder("planted")
        val suiteDir = writePlantedSuite(root, "suite-a", byteArrayOf(1, 2, 3, 4))
        File(suiteDir, "attempts-com.example.target").writeText("2", Charsets.UTF_8)
        val transport = FileHookDexTransport(root)

        val bundles = transport.pullLocalBundles("com.example.target", "com.example.target")

        assertEquals(0, bundles.size)
        assertFalse(suiteDir.exists())
    }
}
