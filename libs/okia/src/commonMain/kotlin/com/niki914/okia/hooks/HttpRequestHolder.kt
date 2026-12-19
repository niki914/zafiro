package com.niki914.okia.hooks

import com.niki914.okia.transport.HttpRequest

class HttpRequestHolder(
    initialRequest: HttpRequest
) {

    var request: HttpRequest = initialRequest
        private set

    var lastWriter: String? = null
        private set

    fun write(request: HttpRequest, signature: String) {
        this.request = request
        lastWriter = signature
    }
}
