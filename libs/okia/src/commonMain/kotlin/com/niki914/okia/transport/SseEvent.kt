package com.niki914.okia.transport

// WHY: per W3C SSE spec, events with an empty data buffer are never emitted; id and retry fields are ignored.
data class SseEvent(
    val data: String,
    val event: String? = null
)
