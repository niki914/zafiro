package com.niki914.uikit.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.niki914.uikit.infra.LocalScreenBackdrop

@Composable
fun ZafiroLocalBackdropContainer(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(contentBackdropModifier: Modifier) -> Unit,
) {
    val localBackdrop = rememberLayerBackdrop()
    val contentBackdropModifier = remember(localBackdrop) {
        Modifier.layerBackdrop(localBackdrop)
    }
    CompositionLocalProvider(
        LocalScreenBackdrop provides localBackdrop,
    ) {
        Box(modifier = modifier) {
            content(contentBackdropModifier)
        }
    }
}
