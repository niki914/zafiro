package com.niki914.okia.transport

// WHY: null data represents an SSE comment or keep-alive line, preserved as idle-timeout activity evidence.
data class SseLine(val data: String?)
