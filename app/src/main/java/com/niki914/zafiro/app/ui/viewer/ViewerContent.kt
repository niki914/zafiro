package com.niki914.zafiro.app.ui.viewer

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

sealed interface ViewerContent {
    val routeKey: String

    data class Text(
        val text: String,
    ) : ViewerContent {
        override val routeKey: String get() = "text:${text.hashCode()}"
    }

    data class Image(
        val path: String,
        val images: List<String> = listOf(path),
        val initialIndex: Int = 0,
    ) : ViewerContent {
        override val routeKey: String get() = "image:${path.hashCode()}:$initialIndex"

        companion object {
            fun of(paths: List<String>, index: Int): Image {
                val safeIndex = index.coerceIn(paths.indices)
                return Image(path = paths[safeIndex], images = paths, initialIndex = safeIndex)
            }
        }
    }

    data class Web(
        val url: String,
        val initialTitle: String? = null,
    ) : ViewerContent {
        override val routeKey: String get() = "web:${url.hashCode()}"
    }
}

val LocalViewerOpener: ProvidableCompositionLocal<(ViewerContent) -> Unit> =
    staticCompositionLocalOf {
        {}
    }
