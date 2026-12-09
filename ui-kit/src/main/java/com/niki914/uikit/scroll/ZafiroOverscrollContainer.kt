package com.niki914.uikit.scroll

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.niki914.uikit.base.ThemeStyle
import com.niki914.uikit.base.UiStylePart
import com.niki914.uikit.base.resolvedUiStyle
import com.niki914.uikit.infra.scrollbar.LiquidOverscrollContainer
import com.niki914.uikit.infra.scrollbar.LiquidOverscrollController
import com.niki914.uikit.infra.scrollbar.rememberLiquidOverscrollController

typealias ZafiroOverscrollController = LiquidOverscrollController

@Composable
fun rememberZafiroOverscrollController(): ZafiroOverscrollController =
    rememberLiquidOverscrollController()

@Composable
fun ZafiroOverscrollContainer(
    overscrollController: ZafiroOverscrollController,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    when (resolvedUiStyle(UiStylePart.PageScroll)) {
        ThemeStyle.LiquidGlass -> {
            LiquidOverscrollContainer(
                overscrollController = overscrollController,
                modifier = modifier,
                content = content,
            )
        }

        ThemeStyle.Material3,
        ThemeStyle.Material3Expressive -> {
            Box(
                modifier = modifier.fillMaxSize(),
                content = content,
            )
        }
    }
}
