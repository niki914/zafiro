package com.niki914.xposed.runtime.dynamic

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class HookEventType {
    BOOT,
    HOOK_OK,
    HOOK_ERR,
    RUNTIME_ERR,
    LOG,
    EMIT
}

@Serializable
data class HookEvent(
    val bundleId: String,
    val packageName: String,
    val processName: String,
    val pid: Int,
    val generation: Long,
    val timestampMs: Long,
    val type: HookEventType,
    val tag: String = "", // githooks:ignore log-tag HookEvent结构化标签字段，非日志TAG
    val message: String = "",
    val payloadJson: String = ""
)

data class ActiveDexBundle(
    val bundleId: String,
    val entryClass: String,
    val dexBytes: ByteArray,
    val fromLocalFile: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ActiveDexBundle) return false
        return bundleId == other.bundleId &&
            entryClass == other.entryClass &&
            fromLocalFile == other.fromLocalFile &&
            dexBytes.contentEquals(other.dexBytes)
    }

    override fun hashCode(): Int {
        var result = bundleId.hashCode()
        result = 31 * result + entryClass.hashCode()
        result = 31 * result + fromLocalFile.hashCode()
        result = 31 * result + dexBytes.contentHashCode()
        return result
    }
}

object HookEventCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeList(events: List<HookEvent>): String = json.encodeToString(events)

    fun decodeList(raw: String): List<HookEvent> = json.decodeFromString(raw)

    fun encodeSingle(event: HookEvent): String = json.encodeToString(event)

    fun decodeSingle(raw: String): HookEvent = json.decodeFromString(raw)
}
