package com.niki914.zafiro.api.model

// WHY: trailing '/' marks directories and files are never copied, so path is the sole source of truth (persisted only as <zfr-files> text).
data class FileRef(val path: String)
