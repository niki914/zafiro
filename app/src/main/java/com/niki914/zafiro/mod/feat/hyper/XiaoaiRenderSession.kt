package com.niki914.zafiro.mod.feat.hyper

// WHY: firstChunkReported and finalizedReported deduplicate events when initial frames are blank.
data class XiaoaiRenderSession(
    val turnId: Long,
    val dialogId: String,
    var renderedText: String = "",
    var firstChunkReported: Boolean = false,
    var finalizedReported: Boolean = false
)
