package com.niki914.okia.transport

internal expect fun createDefaultHttpEngine(proxyUrl: String = ""): HttpEngine
