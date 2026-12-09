package com.niki914.uikit.infra

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

@Immutable
data class LiquidGlassStyle(
    val blurRadius: (isDarkTheme: Boolean) -> Dp,
    val refractionHeight: Dp = 6.dp,
    val refractionAmount: BackdropEffectScope.(size: Size) -> Float = { it.height / 2f },
    val depthEffect: Boolean = true,
    val chromaticAberration: Boolean = true,
    val vibrancy: Boolean = true,
    val brightness: (isDarkTheme: Boolean) -> Float = { 0f },
    val contrast: (isDarkTheme: Boolean) -> Float = { 1f },
    val saturation: (isDarkTheme: Boolean) -> Float = { 1.5f },
    val surfaceColor: (isDarkTheme: Boolean, colorScheme: ColorScheme) -> Color,
    val highlightAlpha: (isDarkTheme: Boolean) -> Float = { if (it) 1f else 0.4f },
    val customHighlight: ((isDarkTheme: Boolean) -> Highlight)? = null,
    val customShadow: ((isDarkTheme: Boolean) -> Shadow)? = null,
    val shadowRadius: Dp = 12.dp,
    val shadowColor: (isDarkTheme: Boolean) -> Color = { isDark ->
        Color.Black.copy(if (isDark) 0.08f else 0.2f)
    },
) {
    fun applyEffects(scope: BackdropEffectScope, isDarkTheme: Boolean) {
        with(scope) {
            if (vibrancy) {
                val b = brightness(isDarkTheme)
                val c = contrast(isDarkTheme)
                val s = saturation(isDarkTheme)
                if (b != 0f || c != 1f || s != 1.5f) {
                    colorControls(brightness = b, contrast = c, saturation = s)
                } else {
                    vibrancy()
                }
            }
            blur(blurRadius(isDarkTheme).toPx())
            lens(
                refractionHeight = refractionHeight.toPx(),
                refractionAmount = refractionAmount(size),
                depthEffect = depthEffect,
                chromaticAberration = chromaticAberration,
            )
        }
    }

    fun highlight(isDarkTheme: Boolean): Highlight {
        return customHighlight?.invoke(isDarkTheme)
            ?: Highlight.Ambient.copy(alpha = highlightAlpha(isDarkTheme))
    }

    fun shadow(isDarkTheme: Boolean): Shadow {
        return customShadow?.invoke(isDarkTheme)
            ?: Shadow(
                radius = shadowRadius,
                color = shadowColor(isDarkTheme),
            )
    }
}

object LiquidGlassPresets {
    val Dialog = LiquidGlassStyle(
        blurRadius = { isDark -> if (isDark) 8.dp else 12.dp },
        refractionHeight = 24.dp,
        refractionAmount = { 48.dp.toPx() },
        depthEffect = true,
        chromaticAberration = false,
        brightness = { isDark -> if (isDark) 0f else 0.2f },
        customHighlight = { Highlight.Plain },
        surfaceColor = { _, colorScheme -> colorScheme.surfaceContainerHigh.copy(alpha = 0.76f) },
        shadowRadius = 16.dp,
        shadowColor = { isDark -> Color.Black.copy(if (isDark) 0.16f else 0.24f) },
    )

    val Popover = LiquidGlassStyle(
        blurRadius = { isDark -> if (isDark) 20.dp else 24.dp },
        refractionHeight = 2.dp,
        refractionAmount = { it.height / 2f },
        surfaceColor = { isDark, _ ->
            if (isDark) Color(0xFFAFAFAF).copy(alpha = 0.15f)
            else Color.White.copy(alpha = 0.22f)
        },
        highlightAlpha = { isDark -> if (isDark) 1f else 0.4f },
        shadowRadius = 20.dp,
        shadowColor = { isDark -> Color.Black.copy(if (isDark) 0.08f else 0.2f) },
    )

    val Button = LiquidGlassStyle(
        blurRadius = { 4.dp },
        refractionHeight = 6.dp,
        refractionAmount = { it.height / 2f },
        surfaceColor = { _, colorScheme -> colorScheme.surfaceContainerHigh.copy(alpha = 0.64f) },
        customHighlight = { Highlight.Default },
        shadowRadius = 12.dp,
        shadowColor = { isDark -> Color.Black.copy(if (isDark) 0.08f else 0.2f) },
    )

    val TextField = LiquidGlassStyle(
        blurRadius = { 2.dp },
        refractionHeight = 12.dp,
        refractionAmount = { 24.dp.toPx() },
        depthEffect = true,
        chromaticAberration = true,
        surfaceColor = { _, colorScheme -> colorScheme.surfaceContainerHigh.copy(alpha = 0.64f) },
        customHighlight = { Highlight.Default },
        customShadow = { Shadow.Default },
    )

    val ComposerBar = LiquidGlassStyle(
        blurRadius = { isDark -> if (isDark) 12.dp else 16.dp },
        refractionHeight = 4.dp,
        refractionAmount = { it.height / 2f },
        surfaceColor = { isDark, colorScheme ->
            colorScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.72f else 0.64f)
        },
        highlightAlpha = { isDark -> if (isDark) 0.3f else 0.15f },
        shadowRadius = 20.dp,
        shadowColor = { isDark -> Color.Black.copy(if (isDark) 0.06f else 0.12f) },
    )

    val ScrollToBottom = LiquidGlassStyle(
        blurRadius = { isDark -> if (isDark) 12.dp else 16.dp },
        refractionHeight = 4.dp,
        refractionAmount = { it.height / 2f },
        surfaceColor = { isDark, colorScheme ->
            colorScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.72f else 0.64f)
        },
        highlightAlpha = { isDark -> if (isDark) 0.3f else 0.15f },
        shadowRadius = 20.dp,
        shadowColor = { isDark -> Color.Black.copy(if (isDark) 0.06f else 0.12f) },
    )

    val TopBar = LiquidTopBarStyle()
}

@Immutable
data class LiquidTopBarStyle(
    val blurRadius: (isDarkTheme: Boolean) -> Dp = { isDark -> if (isDark) 20.dp else 22.dp },
    val tintIntensity: (isDarkTheme: Boolean) -> Float = { isDark -> if (isDark) 0.46f else 0.42f },
    val topTintIntensity: (isDarkTheme: Boolean) -> Float = { isDark -> if (isDark) 0.94f else 0.90f },
    val bottomBleed: Dp = 14.dp,
)


