package com.niki914.uikit.base

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.rememberDynamicColorScheme
import com.niki914.uikit.base.theme.DarkColorScheme
import com.niki914.uikit.base.theme.LightColorScheme
import com.niki914.uikit.base.theme.Typography

fun resolveThemeColorScheme(
    context: Context,
    darkTheme: Boolean,
    dynamicColor: Boolean = true,
    seedColor: Color? = null,
    themeStyle: ThemeStyle = ThemeStyle.default(),
): ColorScheme {
    val paletteStyle = when (themeStyle) {
        ThemeStyle.Material3Expressive -> PaletteStyle.Expressive
        else -> PaletteStyle.TonalSpot
    }
    return when {
        seedColor != null -> dynamicColorScheme(
            seedColor = seedColor,
            isDark = darkTheme,
            isAmoled = false,
            style = paletteStyle,
        )

        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val systemScheme =
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (themeStyle == ThemeStyle.Material3Expressive) {
                dynamicColorScheme(
                    seedColor = systemScheme.primary,
                    isDark = darkTheme,
                    isAmoled = false,
                    style = PaletteStyle.Expressive,
                )
            } else {
                systemScheme
            }
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
}

// WHY: single source of truth for app dark mode; read this instead of isSystemInDarkTheme.
val LocalAppDarkTheme = staticCompositionLocalOf { false }

enum class ThemeStyle(val storageKey: String) {
    LiquidGlass("liquid"),
    Material3("md3"),
    Material3Expressive("md3e");

    companion object {
        fun default(): ThemeStyle = Material3Expressive

        fun fromStorageKey(value: String?): ThemeStyle =
            entries.firstOrNull { it.storageKey == value } ?: default()
    }
}

val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.default() }

@Composable
fun BaseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    seedColor: Color? = null,
    paintWindowBackground: Boolean = true,
    themeStyle: ThemeStyle = ThemeStyle.default(),
    uiStyleLookup: UiStyleLookup = FollowGlobalUiStyle,
    isLowEndDevice: Boolean = rememberIsLowEndDevice(),
    content: @Composable () -> Unit,
) {
    val paletteStyle = when (themeStyle) {
        ThemeStyle.Material3Expressive -> PaletteStyle.Expressive
        else -> PaletteStyle.TonalSpot
    }

    val colorScheme = when {
        seedColor != null ->
            rememberDynamicColorScheme(
                seedColor = seedColor,
                isDark = darkTheme,
                isAmoled = false,
                style = paletteStyle,
            )

        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            val systemScheme =
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (themeStyle == ThemeStyle.Material3Expressive) {
                rememberDynamicColorScheme(
                    seedColor = systemScheme.primary,
                    isDark = darkTheme,
                    isAmoled = false,
                    style = PaletteStyle.Expressive,
                )
            } else {
                systemScheme
            }
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    // WHY: enableEdgeToEdge follows system DayNight instead of app theme, causing mismatched nav bar contrast; force transparent bars and app-theme icon tint.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
            // WHY: pages are transparent over the window, so decorView background must match app theme rather than system DayNight.
            if (paintWindowBackground) {
                window.decorView.setBackgroundColor(colorScheme.background.toArgb())
            }
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                window.isNavigationBarContrastEnforced = false
            } else {
                window.navigationBarColor =
                    if (darkTheme) DarkSystemBarScrim else LightSystemBarScrim
            }
        }
    }

    CompositionLocalProvider(
        LocalAppDarkTheme provides darkTheme,
        LocalThemeStyle provides themeStyle,
        LocalUiStyleLookup provides uiStyleLookup,
        LocalLowEndDevice provides isLowEndDevice,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// WHY: API 26-28 lacks isNavigationBarContrastEnforced, so fall back to semi-transparent scrims matching EdgeToEdge defaults.
private const val LightSystemBarScrim = 0xE6FFFFFF.toInt()
private const val DarkSystemBarScrim = 0x801B1B1B.toInt()
