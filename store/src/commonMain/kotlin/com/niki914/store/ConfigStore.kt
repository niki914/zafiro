package com.niki914.store

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class ConfigStore(private val fs: PlatformFileSystem) {

    suspend fun readJson(storeId: String): String {
        val descriptor = StoreDescriptorRegistry.resolveDynamic(storeId) ?: return EMPTY_JSON
        return mutexFor(storeId).withLock {
            readPersistedJson(descriptor) ?: descriptor.defaultJson
        }
    }

    suspend fun writeJson(storeId: String, json: String): String {
        val descriptor = StoreDescriptorRegistry.require(storeId)
        return mutexFor(storeId).withLock {
            requireJsonObject(json)
            ConfigPersistence.writeJson(fs, descriptor, json)
            json
        }
    }

    suspend fun mutateJson(storeId: String, path: String, valueJson: String): String {
        val descriptor = StoreDescriptorRegistry.require(storeId)
        return mutexFor(storeId).withLock {
            val updatedJson = JsonMutator.mutate(
                json = readPersistedJson(descriptor) ?: descriptor.defaultJson,
                path = path,
                valueJson = valueJson,
            )
            ConfigPersistence.writeJson(fs, descriptor, updatedJson)
            updatedJson
        }
    }

    private fun readPersistedJson(descriptor: StoreDescriptor): String? {
        val json = ConfigPersistence.readJson(fs, descriptor)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return if (isJsonObject(json)) json else null
    }

    private fun requireJsonObject(json: String) {
        val element = Json.parseToJsonElement(json)
        require(element is JsonObject) { "json must be a JSON object" }
    }

    private fun isJsonObject(json: String): Boolean {
        return try {
            Json.parseToJsonElement(json) is JsonObject
        } catch (_: SerializationException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    companion object {
        private const val EMPTY_JSON = "{}"

        private val registryMutex = Mutex()
        private val mutexes = mutableMapOf<String, Mutex>()

        // WHY: 锁登记表进程级共享，新建 ConfigStore 实例也绕不过同一 store 的串行化
        private suspend fun mutexFor(storeId: String): Mutex {
            return registryMutex.withLock {
                mutexes.getOrPut(storeId) { Mutex() }
            }
        }
    }
}
