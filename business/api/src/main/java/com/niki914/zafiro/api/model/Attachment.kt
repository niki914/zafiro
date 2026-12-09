package com.niki914.zafiro.api.model

data class Attachment(
    val path: String,
    // WHY: null means consumers infer MIME type from the file extension.
    val mimeType: String? = null,
)
