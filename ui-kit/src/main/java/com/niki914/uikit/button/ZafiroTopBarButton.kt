package com.niki914.uikit.button

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.niki914.uikit.base.ThemeStyle
import com.niki914.uikit.base.UiStylePart
import com.niki914.uikit.base.resolvedUiStyle
import com.niki914.uikit.infra.ActionBarButton

@Composable
fun ZafiroTopBarButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backdrop: Backdrop? = null,
    onButtonBoundsChanged: ((Rect) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    when (resolvedUiStyle(UiStylePart.TopBarButtons)) {
        ThemeStyle.LiquidGlass -> ActionBarButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            backdrop = backdrop ?: emptyBackdrop(),
            onButtonBoundsChanged = onButtonBoundsChanged,
            content = content,
        )

        ThemeStyle.Material3, ThemeStyle.Material3Expressive -> MaterialTopBarButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            onButtonBoundsChanged = onButtonBoundsChanged,
            content = content,
        )
    }
}
