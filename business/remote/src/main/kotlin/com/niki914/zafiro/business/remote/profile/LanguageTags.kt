package com.niki914.zafiro.business.remote.profile

internal fun boundedLanguageTag(tag: String, maxLength: Int): String? {
    if (tag.isEmpty() || tag.length > maxLength) return null
    return tag
}
