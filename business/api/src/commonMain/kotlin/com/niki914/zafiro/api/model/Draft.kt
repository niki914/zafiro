package com.niki914.zafiro.api.model

data class Draft(
    val text: String = "",
    // WHY: deduplicated by Pending.uri / Ready.attachment.path; order matches display order.
    val images: List<DraftImage> = emptyList(),
    // WHY: deduplicated by FileRef.path; files are not copied into sandbox, so no Pending/Ready split exists.
    val files: List<FileRef> = emptyList(),
)

// WHY: Pending holds an unpersisted URI until the implementation writes it to the app sandbox as Ready or drops it on failure.
sealed interface DraftImage {
    data class Pending(val uri: String) : DraftImage
    data class Ready(val attachment: Attachment) : DraftImage
}
