// githooks:ignore-file bare-catch 种植失败不得中断部署操作本身，失败一律回退 CP 通道
package com.niki914.zafiro.mod.dynamic

import android.os.Process
import android.util.Base64
import com.niki914.logging.Logger
import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.service.findService
import com.niki914.xposed.runtime.dynamic.HookTransportContract
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest

data class PlantReport(
    val status: String,
    val detail: String = ""
) {
    companion object {
        const val PLANTED = "planted"
        const val PARTIAL = "partial"
        const val UNAVAILABLE = "unavailable"
        const val FAILED = "failed"
        const val SKIPPED_SYSTEM = "skipped_system"
        const val REMOVED = "removed"
        const val CLEANUP_FAILED = "cleanup_failed"
        const val NOT_PLANTED = "not_planted"
    }
}

class HookPlanter(
    private val manager: HookManager
) {
    suspend fun plantSuite(name: String): PlantReport {
        return try {
            plantSuiteInternal(name)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Logger.w(TAG, "plant failed suite=$name", t)
            PlantReport(PlantReport.FAILED, "plant failed: ${t.javaClass.simpleName}")
        }
    }

    private suspend fun plantSuiteInternal(name: String): PlantReport {
        val manifest = manager.store.getManifest(name)
            ?: return PlantReport(PlantReport.NOT_PLANTED, "suite not found")
        if (!manifest.enabled) {
            return PlantReport(PlantReport.NOT_PLANTED, "suite disabled")
        }
        val buildState = manager.store.getBuildState(name)
            ?: return PlantReport(PlantReport.NOT_PLANTED, "suite not built")
        val dexBytes = manager.store.readDexBytes(name)?.takeIf { it.isNotEmpty() }
            ?: return PlantReport(PlantReport.NOT_PLANTED, "suite dex missing")

        val permissionManager = findService<PermissionManager>()
            ?: return PlantReport(PlantReport.UNAVAILABLE, "permission manager unavailable")
        if (permissionManager.request(Permission.ROOT).finalState != PermissionState.GRANTED) {
            return PlantReport(PlantReport.UNAVAILABLE, "root not granted; file planting skipped, CP fallback only")
        }

        val sha256 = dexBytes.sha256Hex()
        val dexBase64 = Base64.encodeToString(dexBytes, Base64.NO_WRAP)
        val userId = Process.myUid() / PER_USER_RANGE
        val suiteInfos = try {
            manager.listSuites()
        } catch (_: Throwable) {
            null
        }

        val packageResults = mutableListOf<Pair<String, String>>()
        val notes = mutableListOf<String>()
        for (pkg in manifest.targets.map { it.packageName }.distinct()) {
            try {
                val manifestText = HookPlantScripts.manifestText(
                    bundleId = name,
                    entryClass = buildState.entryClass,
                    sha256 = sha256,
                    dexSizeBytes = dexBytes.size,
                    includeSubProcesses = manifest.targets.first { it.packageName == pkg }.includeSubProcesses
                )
                val manifestBase64 = Base64.encodeToString(
                    manifestText.toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP
                )
                val result = plantForPackage(
                    permissionManager = permissionManager,
                    userId = userId,
                    pkg = pkg,
                    suiteName = name,
                    generation = buildState.compiledAtMs,
                    dexBase64 = dexBase64,
                    manifestBase64 = manifestBase64,
                    sha256 = sha256,
                    desiredSuiteNames = suiteInfos?.let { desiredSuiteNamesFor(pkg, it) },
                    notes = notes
                )
                packageResults += pkg to result
            } catch (t: Throwable) {
                Logger.w(TAG, "plant failed suite=$name pkg=$pkg", t)
                packageResults += pkg to PlantReport.FAILED
            }
        }

        val statuses = packageResults.map { it.second }
        val status = when {
            statuses.isEmpty() -> PlantReport.NOT_PLANTED
            statuses.all { it == PlantReport.PLANTED } -> PlantReport.PLANTED
            statuses.all { it == PlantReport.SKIPPED_SYSTEM } -> PlantReport.SKIPPED_SYSTEM
            statuses.any { it == PlantReport.PLANTED } -> PlantReport.PARTIAL
            statuses.any { it == PlantReport.FAILED } -> PlantReport.FAILED
            else -> PlantReport.NOT_PLANTED
        }
        val detail = (packageResults.map { (pkg, value) -> "$pkg=$value" } + notes)
            .joinToString("; ")
        Logger.i(TAG, "plant suite=$name status=$status detail=$detail")
        return PlantReport(status, detail)
    }

    suspend fun removeSuite(name: String, packageNames: List<String>): PlantReport {
        return try {
            removeSuiteInternal(name, packageNames)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Logger.w(TAG, "remove planted failed suite=$name", t)
            PlantReport(
                PlantReport.CLEANUP_FAILED,
                "remove planted failed: ${t.javaClass.simpleName}; planted files may remain"
            )
        }
    }

    private suspend fun removeSuiteInternal(name: String, packageNames: List<String>): PlantReport {
        if (!HookStore.isValidSuiteName(name)) {
            return PlantReport(PlantReport.CLEANUP_FAILED, "invalid suite name")
        }
        val packages = packageNames.distinct()
        if (packages.isEmpty()) {
            return PlantReport(
                PlantReport.NOT_PLANTED,
                "no target packages known; planted files will be swept on next plant"
            )
        }
        val permissionManager = findService<PermissionManager>()
            ?: return PlantReport(
                PlantReport.CLEANUP_FAILED,
                "permission manager unavailable; planted files may remain"
            )
        if (permissionManager.request(Permission.ROOT).finalState != PermissionState.GRANTED) {
            return PlantReport(
                PlantReport.CLEANUP_FAILED,
                "root not granted; planted files may remain and will be swept on next plant"
            )
        }
        val userId = Process.myUid() / PER_USER_RANGE
        val suiteInfos = try {
            manager.listSuites()
        } catch (_: Throwable) {
            null
        }
        val results = mutableListOf<Pair<String, String>>()
        for (pkg in packages) {
            try {
                if (!HookStore.isSafePackageId(pkg)) {
                    results += pkg to PlantReport.FAILED
                    continue
                }
                val outcome = permissionManager.exec(
                    HookPlantScripts.removeCommand(userId, pkg, name)
                )
                val sweepError = if (suiteInfos == null) {
                    "sweep skipped (suite list unavailable)"
                } else {
                    sweepOrphans(permissionManager, userId, pkg, desiredSuiteNamesFor(pkg, suiteInfos))
                }
                val removed = outcome.isSuccess && sweepError == null
                results += pkg to if (removed) PlantReport.REMOVED else PlantReport.FAILED
            } catch (t: Throwable) {
                Logger.w(TAG, "remove planted failed suite=$name pkg=$pkg", t)
                results += pkg to PlantReport.FAILED
            }
        }
        val status = if (results.all { it.second == PlantReport.REMOVED }) {
            PlantReport.REMOVED
        } else {
            PlantReport.CLEANUP_FAILED
        }
        val detail = results.joinToString("; ") { (pkg, value) -> "$pkg=$value" }
        Logger.i(TAG, "remove planted suite=$name status=$status detail=$detail")
        return PlantReport(status, detail)
    }

    private fun desiredSuiteNamesFor(pkg: String, infos: List<HookSuiteInfo>): Set<String> =
        infos.filter { info ->
            info.manifest.enabled && info.hasBuild &&
                info.manifest.targets.any { it.packageName == pkg }
        }.map { it.name }.toSet()

    private suspend fun plantForPackage(
        permissionManager: PermissionManager,
        userId: Int,
        pkg: String,
        suiteName: String,
        generation: Long,
        dexBase64: String,
        manifestBase64: String,
        sha256: String,
        desiredSuiteNames: Set<String>?,
        notes: MutableList<String>
    ): String {
        if (!HookStore.isSafePackageId(pkg)) {
            return PlantReport.FAILED
        }
        val targetUid = statUid(permissionManager, userId, pkg)
            ?: return PlantReport.FAILED
        if (targetUid < HookTransportContract.SYSTEM_UID_BOUNDARY) {
            return PlantReport.SKIPPED_SYSTEM
        }
        val sweepError = if (desiredSuiteNames == null) {
            notes += "$pkg:sweep skipped (suite list unavailable)"
            null
        } else {
            sweepOrphans(permissionManager, userId, pkg, desiredSuiteNames)
        }
        if (sweepError != null) {
            notes += "$pkg:$sweepError"
        }
        val outcome = permissionManager.exec(
            HookPlantScripts.installCommand(
                userId = userId,
                pkg = pkg,
                suiteName = suiteName,
                generation = generation,
                dexBase64 = dexBase64,
                manifestBase64 = manifestBase64,
                sha256 = sha256
            )
        )
        val planted = outcome.isSuccess && outcome.stdout.any { it.trim() == PLANT_OK_MARKER }
        return if (planted) PlantReport.PLANTED else PlantReport.FAILED
    }

    private suspend fun statUid(
        permissionManager: PermissionManager,
        userId: Int,
        pkg: String
    ): Int? {
        val outcome = permissionManager.exec(HookPlantScripts.statUidCommand(userId, pkg))
        if (!outcome.isSuccess) {
            return null
        }
        return outcome.stdout.firstOrNull()?.trim()?.toIntOrNull()
    }

    private suspend fun sweepOrphans(
        permissionManager: PermissionManager,
        userId: Int,
        pkg: String,
        desiredSuiteNames: Set<String>
    ): String? {
        val listOutcome = permissionManager.exec(HookPlantScripts.listRootCommand(userId, pkg))
        if (!listOutcome.isSuccess) {
            return "sweep ls failed"
        }
        val orphans = listOutcome.stdout
            .map { it.trim() }
            .filter { entry ->
                when {
                    TMP_ENTRY.matches(entry) -> true
                    HookStore.isValidSuiteName(entry) -> entry !in desiredSuiteNames
                    else -> false
                }
            }
        if (orphans.isEmpty()) {
            return null
        }
        val paths = orphans.joinToString(" ") { entry ->
            "'${HookPlantScripts.suiteDirPath(userId, pkg, entry)}'"
        }
        val removeOutcome = permissionManager.exec("rm -rf $paths")
        return if (removeOutcome.isSuccess) null else "sweep rm failed"
    }

    private fun ByteArray.sha256Hex(): String =
        MessageDigest.getInstance("SHA-256").digest(this)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "niki914_zafiro_HookPlanter"
        const val PLANT_OK_MARKER = "PLANT_OK"
        const val PER_USER_RANGE = 100_000
        val TMP_ENTRY = Regex("^\\.tmp-[A-Za-z0-9_-]+$")
    }
}

internal object HookPlantScripts {

    fun manifestText(
        bundleId: String,
        entryClass: String,
        sha256: String,
        dexSizeBytes: Int,
        includeSubProcesses: Boolean
    ): String = buildString {
        appendLine("bundleId=$bundleId")
        appendLine("entryClass=$entryClass")
        appendLine("sha256=$sha256")
        appendLine("dexSizeBytes=$dexSizeBytes")
        appendLine("includeSubProcesses=$includeSubProcesses")
    }

    fun filesDirPath(userId: Int, pkg: String): String =
        "/data/user/$userId/$pkg/files"

    fun rootDirPath(userId: Int, pkg: String): String =
        "${filesDirPath(userId, pkg)}/${HookTransportContract.LOCAL_HOOKS_ROOT_DIR}"

    fun suiteDirPath(userId: Int, pkg: String, suiteName: String): String =
        "${rootDirPath(userId, pkg)}/$suiteName"

    fun statUidCommand(userId: Int, pkg: String): String =
        "stat -c %u ${filesDirPath(userId, pkg)}"

    fun listRootCommand(userId: Int, pkg: String): String =
        "ls -1 ${rootDirPath(userId, pkg)} 2>/dev/null || true"

    fun removeCommand(userId: Int, pkg: String, suiteName: String): String =
        "rm -rf ${suiteDirPath(userId, pkg, suiteName)}; test ! -e ${suiteDirPath(userId, pkg, suiteName)}"

    fun installCommand(
        userId: Int,
        pkg: String,
        suiteName: String,
        generation: Long,
        dexBase64: String,
        manifestBase64: String,
        sha256: String
    ): String {
        val suiteDir = suiteDirPath(userId, pkg, suiteName)
        val tmpDir = "${rootDirPath(userId, pkg)}/.tmp-$suiteName-$generation"
        return """
            set -e
            BASE=${filesDirPath(userId, pkg)}
            ROOT=${rootDirPath(userId, pkg)}
            SUITE=$suiteDir
            TMP=$tmpDir
            CTX=${'$'}(ls -Zd ${'$'}BASE | awk '{print ${'$'}1}')
            TARGET_UID=${'$'}(stat -c %u ${'$'}BASE)
            rm -rf ${'$'}TMP
            mkdir -p ${'$'}TMP ${'$'}SUITE
            printf %s '$dexBase64' | base64 -d > ${'$'}TMP/${HookTransportContract.LOCAL_DEX_FILE}
            printf %s '$manifestBase64' | base64 -d > ${'$'}TMP/${HookTransportContract.LOCAL_MANIFEST_FILE}
            chown ${'$'}TARGET_UID:${'$'}TARGET_UID ${'$'}ROOT ${'$'}TMP ${'$'}SUITE ${'$'}TMP/${HookTransportContract.LOCAL_DEX_FILE} ${'$'}TMP/${HookTransportContract.LOCAL_MANIFEST_FILE}
            chcon ${'$'}CTX ${'$'}ROOT ${'$'}TMP ${'$'}SUITE ${'$'}TMP/${HookTransportContract.LOCAL_DEX_FILE} ${'$'}TMP/${HookTransportContract.LOCAL_MANIFEST_FILE}
            chmod 700 ${'$'}ROOT ${'$'}TMP ${'$'}SUITE
            chmod 600 ${'$'}TMP/${HookTransportContract.LOCAL_DEX_FILE} ${'$'}TMP/${HookTransportContract.LOCAL_MANIFEST_FILE}
            [ "${'$'}(ls -Z ${'$'}TMP/${HookTransportContract.LOCAL_DEX_FILE} | awk '{print ${'$'}1}')" = "${'$'}CTX" ]
            [ "${'$'}(sha256sum ${'$'}TMP/${HookTransportContract.LOCAL_DEX_FILE} | awk '{print ${'$'}1}')" = "$sha256" ]
            mv -f ${'$'}TMP/${HookTransportContract.LOCAL_DEX_FILE} ${'$'}SUITE/${HookTransportContract.LOCAL_DEX_FILE}
            mv -f ${'$'}TMP/${HookTransportContract.LOCAL_MANIFEST_FILE} ${'$'}SUITE/${HookTransportContract.LOCAL_MANIFEST_FILE}
            chown ${'$'}TARGET_UID:${'$'}TARGET_UID ${'$'}SUITE
            chcon ${'$'}CTX ${'$'}SUITE
            rm -f ${'$'}SUITE/attempts-*
            rm -rf ${'$'}TMP
            echo PLANT_OK
        """.trimIndent()
    }
}
