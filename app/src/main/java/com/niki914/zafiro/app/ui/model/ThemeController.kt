package com.niki914.zafiro.app.ui.model

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.niki914.logging.Logger
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.uikit.base.ThemeStyle
import com.niki914.uikit.base.UiStyleLookup
import com.niki914.uikit.base.UiStylePart
import com.niki914.uikit.base.resolveThemeColorScheme
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.repo.UiStylesCodec
import com.niki914.zafiro.repo.XRepo

enum class ThemeMode(val storageKey: String) {
    System("system"),
    Light("light"),
    Dark("dark");

    companion object {
        fun fromStorageKey(value: String?): ThemeMode =
            entries.firstOrNull { it.storageKey == value } ?: Light
    }
}

data class ThemePrefs(
    val mode: ThemeMode = ThemeMode.Light,
    val seedColor: Int? = 0xFFFABD00.toInt(),
    val themeStyle: ThemeStyle = ThemeStyle.default(),
) {
    fun resolveDarkTheme(systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
}

object ThemeController {
    var prefs by mutableStateOf(ThemePrefs())
        private set

    var uiStyleOverrides by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    fun styleOverride(part: UiStylePart): ThemeStyle? =
        UiStylesCodec.overrideOrNull(uiStyleOverrides, part)

    fun resolvedStyle(part: UiStylePart): ThemeStyle =
        styleOverride(part) ?: prefs.themeStyle

    fun unifiedThemeStyleOrNull(): ThemeStyle? {
        val parts = UiStylePart.entries
        if (parts.isEmpty()) return prefs.themeStyle
        val first = resolvedStyle(parts.first())
        return if (parts.all { resolvedStyle(it) == first }) first else null
    }

    private val styleLookup = UiStyleLookup { styleOverride(it) }

    fun uiStyleLookup(): UiStyleLookup = styleLookup

    suspend fun load() {
        runCatchingCancellable {
            prefs = ThemePrefs(
                mode = ThemeMode.fromStorageKey(XRepo.themeMode()),
                seedColor = XRepo.themeSeedColor().takeIf { it.isNotBlank() }?.toLongOrNull(16)
                    ?.toInt(),
                themeStyle = ThemeStyle.fromStorageKey(XRepo.themeStyle()),
            )
        }.onFailure {
            Logger.w("niki914_zafiro_ThemeController", "load failed ${it.message}")
        }
        runCatchingCancellable {
            uiStyleOverrides = UiStylesCodec.parse(
                XRepo.readJson(StoreDescriptorRegistry.UI_STYLES_ID),
            )
        }.onFailure {
            Logger.w("niki914_zafiro_ThemeController", "load ui styles failed ${it.message}")
        }
    }

    suspend fun setMode(mode: ThemeMode) {
        prefs = prefs.copy(mode = mode)
        runCatching { XRepo.setThemeMode(mode.storageKey) }
            .onFailure {
                Logger.w(
                    "niki914_zafiro_ThemeController",
                    "persist mode failed ${it.message}"
                )
            }
    }

    suspend fun setThemeStyle(style: ThemeStyle) {
        prefs = prefs.copy(themeStyle = style)
        runCatchingCancellable { XRepo.setThemeStyle(style.storageKey) }
            .onFailure {
                Logger.w(
                    "niki914_zafiro_ThemeController",
                    "persist theme style failed ${it.message}"
                )
            }
    }

    suspend fun setPartStyle(part: UiStylePart, style: ThemeStyle) {
        val newOverrides = uiStyleOverrides.toMutableMap()
        newOverrides[part.storageKey] = style.storageKey
        uiStyleOverrides = newOverrides
        persistOverrides(newOverrides)
    }

    suspend fun setUnifiedThemeStyle(style: ThemeStyle) {
        setThemeStyle(style)
        uiStyleOverrides = emptyMap()
        persistOverrides(emptyMap())
    }

    private suspend fun persistOverrides(overrides: Map<String, String>) {
        runCatchingCancellable {
            val json = UiStylesCodec.encode(overrides)
            XRepo.writeJson(StoreDescriptorRegistry.UI_STYLES_ID, json)
        }.onFailure {
            Logger.w(
                "niki914_zafiro_ThemeController",
                "persist ui styles failed ${it.message}"
            )
        }
    }

    suspend fun setSeedColor(argb: Int?) {
        prefs = prefs.copy(seedColor = argb)
        val hex = argb?.let { "%08X".format(it) } ?: ""
        runCatching { XRepo.setThemeSeedColor(hex) }
            .onFailure {
                Logger.w(
                    "niki914_zafiro_ThemeController",
                    "persist seed failed ${it.message}"
                )
            }
    }

    // WHY: resolves primaryContainer using the same dark/seed/style rules as BaseTheme so the floating ball matches.
    fun resolvePrimaryContainer(context: Context): Int {
        val isSystemDark =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val isDark = prefs.resolveDarkTheme(isSystemDark)
        val seed = prefs.seedColor?.let { Color(it) }
        val scheme = resolveThemeColorScheme(
            context = context,
            darkTheme = isDark,
            dynamicColor = prefs.seedColor == null,
            seedColor = seed,
            themeStyle = prefs.themeStyle,
        )
        return scheme.primaryContainer.toArgb()
    }
}
