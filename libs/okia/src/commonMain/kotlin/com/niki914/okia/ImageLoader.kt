package com.niki914.okia

// WHY: Okia has no FS access; returning null signals missing, unreadable, or >12MB files for protocol degradation.
fun interface ImageLoader {
    suspend fun load(path: String): ByteArray?
}
