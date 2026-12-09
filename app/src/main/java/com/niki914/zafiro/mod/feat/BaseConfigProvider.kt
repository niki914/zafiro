package com.niki914.zafiro.mod.feat

import com.niki914.logging.Logger
import com.niki914.zafiro.api.util.tryOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

abstract class BaseConfigProvider {

    companion object {
        const val LOG_TAG = "niki914_zafiro_BaseConfigProvider"

        // WHY: populated by Entrance after loading raw host config.
        @Volatile
        var config: JsonObject? = null
    }

    private fun getElement(path: String): JsonElement? {
        val currentConfig = config ?: return null
        var current: JsonElement? = currentConfig[path.substringBefore(".")]
        path.substringAfter(".", "").takeIf { it.isNotEmpty() }?.split(".")?.forEach { key ->
            current = (current as? JsonObject)?.get(key)
        }
        return current
    }

    fun getString(path: String): String =
        getElement(path)?.jsonPrimitive?.contentOrNull.orThrowException(path)

    fun getStringOrDefault(path: String, default: String): String =
        getElement(path)?.jsonPrimitive?.contentOrNull ?: default

    fun getBoolean(path: String): Boolean =
        getElement(path)?.jsonPrimitive?.booleanOrNull.orThrowException(path)

    fun getBooleanOrDefault(path: String, default: Boolean): Boolean =
        getElement(path)?.jsonPrimitive?.booleanOrNull ?: default

    fun getInt(path: String): Int =
        getElement(path)?.jsonPrimitive?.intOrNull.orThrowException(path)

    fun getIntOrDefault(path: String, default: Int): Int =
        getElement(path)?.jsonPrimitive?.intOrNull ?: default

    fun getList(path: String): List<JsonElement> =
        ((getElement(path) as? JsonArray)?.toList()).orThrowException(path)

    fun getObject(path: String): JsonObject =
        (getElement(path) as? JsonObject).orThrowException(path)

    fun parseHookTarget(path: String): HookTarget? =
        tryOrNull {
            val ownerClass = getString("$path.owner_class")
            val methodName = getString("$path.method_name")
            val methodParams = getList("$path.param_types")
                .mapNotNull { it.jsonPrimitive.contentOrNull }
            val hookTiming = getString("$path.hook_timing")
            val returnType = getString("$path.return_type")
            HookTarget(ownerClass, methodName, methodParams, hookTiming, returnType)
        }

    protected fun <T : Any> T?.orThrowException(path: String): T {
        if (this == null) {
            Logger.w(LOG_TAG, "config path not resolved: $path")
            throw IllegalStateException("path not resolved : $path")
        }
        return this
    }

}
