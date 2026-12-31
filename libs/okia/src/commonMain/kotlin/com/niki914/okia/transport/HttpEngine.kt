package com.niki914.okia.transport

interface HttpEngine {

    // WHY: suspends only until response headers arrive so the loop can inspect status for retries before consuming lines.
    suspend fun stream(request: HttpRequest): StreamResponse

    suspend fun unary(request: HttpRequest): HttpResponse

    fun updateProxy(proxyUrl: String): Unit = Unit

    fun close(): Unit
}
