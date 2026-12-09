package com.niki914.okia

// WHY: Okia has no FS access; host decodes base64 (or data URL) to private storage and returns a path.
fun interface ImageSaver {
    suspend fun save(base64: String): String?
}
