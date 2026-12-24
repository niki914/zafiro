package com.niki914.zafiro.api.model

data class SteeringMessage(
    val text: String = "",
    val images: List<Attachment> = emptyList(),
    val files: List<FileRef> = emptyList(),
) {
    val isEmpty: Boolean
        get() = text.isBlank() && images.isEmpty() && files.isEmpty()

    val isNotEmpty: Boolean
        get() = !isEmpty

    fun append(other: SteeringMessage): SteeringMessage {
        val mergedText = when {
            this.text.isBlank() -> other.text
            other.text.isBlank() -> this.text
            else -> "${this.text}\n\n${other.text}"
        }
        return SteeringMessage(
            text = mergedText,
            images = (this.images + other.images).distinctBy { it.path },
            files = (this.files + other.files).distinctBy { it.path },
        )
    }
}
