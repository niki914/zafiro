package com.niki914.zafiro.mod.dynamic

import kotlinx.serialization.Serializable

@Serializable
enum class HookStage {
    DRAFT,
    INSTALLED
}

@Serializable
data class TargetRule(
    val packageName: String,
    val includeSubProcesses: Boolean = false
)

@Serializable
data class HookBundleMeta(
    val bundleId: String,
    val name: String = bundleId,
    val entryClass: String,
    val targets: List<TargetRule>,
    val stage: HookStage = HookStage.DRAFT,
    val enabled: Boolean = true,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

data class HookBundleRecord(
    val meta: HookBundleMeta,
    val sources: Map<String, String>,
    val dexBytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HookBundleRecord) return false
        return meta == other.meta &&
            sources == other.sources &&
            dexBytes.contentEquals(other.dexBytes)
    }

    override fun hashCode(): Int {
        var result = meta.hashCode()
        result = 31 * result + sources.hashCode()
        result = 31 * result + dexBytes.contentHashCode()
        return result
    }
}

@Serializable
data class CrashLoopState(
    val pendingCount: Int = 0,
    val lastDispatchAtMs: Long = 0L,
    val tripped: Boolean = false,
    val trippedAtMs: Long = 0L
)

object SystemPackageBlacklist {
    private val blockedPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.settings",
        "com.niki914.zafiro",
        "com.niki914.zafiro.debug",
        "de.robv.android.xposed.installer",
        "org.lsposed.manager"
    )

    fun isBlocked(packageName: String): Boolean = packageName in blockedPackages

    fun findBlocked(targets: List<TargetRule>): List<String> =
        targets.map { it.packageName }.filter { isBlocked(it) }.distinct()
}
