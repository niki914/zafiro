package com.niki914.zafiro.app.util

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

// WHY: plain-text guard must run on any JVM without Robolectric or Android framework dependencies.
class PermissionEntryGuardTest {

    private data class AllowRule(val fileSuffix: String, val marker: String)

    private val allowlist: Map<String, List<AllowRule>> = mapOf(
        "canDrawOverlays(" to listOf(
            AllowRule("permission/TargetStatus.kt", ""),
        ),
        "isIgnoringBatteryOptimizations(" to listOf(
            AllowRule("permission/TargetStatus.kt", ""),
        ),
        "isBackgroundRestricted" to listOf(
            AllowRule("permission/TargetStatus.kt", ""),
        ),
        "checkSelfPermission(" to listOf(
            AllowRule("permission/TargetStatus.kt", ""),
            AllowRule("permission/ShizukuHandler.kt", "Shizuku.checkSelfPermission"),
        ),
        "POST_NOTIFICATIONS" to listOf(
            AllowRule("AndroidManifest.xml", ""),
        ),
        // WHY: seed Python scripts run in the isolated py process where PermissionManager is unavailable.
        "\"su\"" to listOf(
            AllowRule("seed_py_launch_wechat.py", ""),
            AllowRule("seed_py_install_apk.py", ""),
            // WHY: display string for onboarding security rule, not an su invocation.
            AllowRule("OnboardingPreferencesViewModel.kt", "DefaultSecurityPatterns"),
            // WHY: privilege keyword used for rule matching, not an su invocation.
            AllowRule("ToolExecutionPreflight.kt", "SU_TOKEN"),
        ),
        "settings put secure" to listOf(
            AllowRule("permission/ShellGrants.kt", ""),
        ),
        "appops set" to listOf(
            AllowRule("permission/ShellGrants.kt", ""),
        ),
        "Shizuku.requestPermission" to listOf(
            AllowRule("permission/ShizukuHandler.kt", ""),
        ),
    )

    private val privateCallPatterns = allowlist.keys +
            "requestPermissions(" +
            "Runtime.getRuntime().exec(" +
            "Settings.Secure.putString" +
            "Shell.getShell(" +
            "Shell.cmd(" +
            "Shell.isAppGrantedRoot" +
            "com.topjohnwu.superuser" +
            "rikka.shizuku" +
            "Shizuku.requestPermission"

    @Test
    fun `no private permission calls outside allowlist`() {
        val repoRoot = findRepoRoot()
        val violations = mutableListOf<String>()
        repoRoot.walkTopDown()
            .filter { it.isFile }
            .filter { it.extension in setOf("kt", "java", "py", "xml") }
            .filter { "src/main/" in it.path || "src/main" in it.path || it.name == "AndroidManifest.xml" }
            .filterNot { "/build/" in it.path || "/.apk_decs/" in it.path }
            .forEach { file ->
                val relative = file.relativeTo(repoRoot).path
                file.readLines().forEachIndexed { index, line ->
                    for (pattern in privateCallPatterns) {
                        if (pattern !in line) continue
                        if (isAllowed(relative, line, pattern)) continue
                        violations += "$relative:${index + 1}: [$pattern] $line".trim()
                    }
                }
            }
        assertTrue(
            "业务方直连原生权限 API（收编进 PermissionManager 或加白名单并在 PR 说明）：\n" +
                    violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun `service notification gate goes through PermissionManager`() {
        val service = File(
            findRepoRoot(),
            "app/src/main/java/com/niki914/zafiro/runtime/service/AgentRuntimeService.kt",
        )
        val text = service.readText()
        assertTrue(
            "AgentRuntimeService 必须经 PermissionManager 查通知状态",
            "PermissionManager" in text && ".status(" in text,
        )
        assertTrue(
            " AgentRuntimeService 禁止直连 checkSelfPermission",
            "checkSelfPermission" !in text,
        )
        assertTrue("AgentRuntimeService 禁止裸 su", "\"su\"" !in text)
    }

    private fun isAllowed(relative: String, line: String, pattern: String): Boolean {
        // WHY: repo-root libterm is a gitignored symlink to a sibling checkout that walkTopDown follows as "libterm/".
        if ("/libterm/" in relative ||
            relative.startsWith("libs/libterm/") ||
            relative.startsWith("libterm/") ||
            relative.startsWith("libs/shizuku/")
        ) {
            return true
        }
        if (relative.startsWith("business/permission/src/main/")) return true
        if ("/src/test/" in relative) return true
        return allowlist[pattern].orEmpty().any { rule ->
            relative.endsWith(rule.fileSuffix) &&
                    (rule.marker.isEmpty() || rule.marker in line)
        }
    }

    private fun findRepoRoot(): File {
        var dir = File(System.getProperty("user.dir"))
        while (true) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            val parent = dir.parentFile
            if (parent == null) fail("找不到仓库根目录（settings.gradle.kts）")
            dir = parent
        }
    }
}
