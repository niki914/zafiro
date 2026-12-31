package com.niki914.store

import android.content.Context

object XIpcStoreRepository {

    suspend fun readJson(context: Context, storeId: String): String =
        store(context).readJson(storeId)

    suspend fun writeJson(context: Context, storeId: String, json: String): String =
        store(context).writeJson(storeId, json)

    suspend fun mutateJson(context: Context, storeId: String, path: String, valueJson: String): String =
        store(context).mutateJson(storeId, path, valueJson)

    private fun store(context: Context): ConfigStore =
        ConfigStore(platformFileSystem(context.filesDir.absolutePath))
}
