package com.niki914.okia.transport

internal actual fun createDefaultHttpEngine(proxyUrl: String): HttpEngine =
    OkHttpEngine(proxyUrl = proxyUrl)
