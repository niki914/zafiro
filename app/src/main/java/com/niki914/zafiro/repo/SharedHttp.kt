package com.niki914.zafiro.repo

import okhttp3.OkHttpClient

// WHY: shared base OkHttpClient for connection pool reuse; proxy callers must clone via newBuilder().
internal object SharedHttp {
    val client: OkHttpClient by lazy { OkHttpClient() }
}
