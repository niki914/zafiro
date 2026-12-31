package com.niki914.store

object SeedTexts {
    val defaultMemories: List<String>
        get() = platformDefaultMemories
}

expect val platformDefaultMemories: List<String>
