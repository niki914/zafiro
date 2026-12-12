// WHY: 保护：种植脚本的步骤次序与验收断言——chcon/校验被挪到 rename 之后或 manifest 先于 dex 落地，会把目标进程读不到或新旧错配的 dex 种进目标目录且无从察觉。
package com.niki914.zafiro.mod.dynamic

import org.junit.Assert.assertTrue
import org.junit.Test

class HookPlanterScriptTest {

    @Test
    fun installCommandRelabelsAndVerifiesBeforeAtomicCommit() {
        val command = HookPlantScripts.installCommand(
            userId = 0,
            pkg = "com.example.target",
            suiteName = "suite-a",
            generation = 42L,
            dexBase64 = "AQI=",
            manifestBase64 = "Yg==",
            sha256 = "abc123"
        )

        val chconIndex = command.indexOf("chcon")
        val dexRenameIndex = command.indexOf("mv -f \$TMP/classes.dex")
        val manifestRenameIndex = command.indexOf("mv -f \$TMP/manifest.txt")
        assertTrue(chconIndex in 0 until dexRenameIndex)
        assertTrue(dexRenameIndex in 0 until manifestRenameIndex)
        assertTrue(command.contains("sha256sum"))
        assertTrue(command.contains("abc123"))
        assertTrue(command.contains("echo PLANT_OK"))
    }

    @Test
    fun installCommandRelabelsRootDirForTargetTraversal() {
        val command = HookPlantScripts.installCommand(
            userId = 0,
            pkg = "com.example.target",
            suiteName = "suite-a",
            generation = 42L,
            dexBase64 = "AQI=",
            manifestBase64 = "Yg==",
            sha256 = "abc123"
        )

        val lines = command.lines()
        assertTrue(lines.any { it.startsWith("chown") && it.contains("\$ROOT") })
        assertTrue(lines.any { it.startsWith("chcon") && it.contains("\$ROOT") })
        assertTrue(lines.any { it.startsWith("chmod 700") && it.contains("\$ROOT") })
    }

    @Test
    fun manifestTextMatchesLoaderParserKeys() {
        val text = HookPlantScripts.manifestText(
            bundleId = "suite-a",
            entryClass = "com.example.HookMain",
            sha256 = "deadbeef",
            dexSizeBytes = 4,
            includeSubProcesses = true
        )

        assertTrue(text.contains("bundleId=suite-a"))
        assertTrue(text.contains("entryClass=com.example.HookMain"))
        assertTrue(text.contains("sha256=deadbeef"))
        assertTrue(text.contains("dexSizeBytes=4"))
        assertTrue(text.contains("includeSubProcesses=true"))
    }
}
