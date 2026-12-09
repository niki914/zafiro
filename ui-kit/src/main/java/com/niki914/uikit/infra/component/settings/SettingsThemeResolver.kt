package com.niki914.uikit.infra.component.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.niki914.uikit.base.LocalAppDarkTheme
import com.niki914.uikit.base.UiStylePart
import com.niki914.uikit.base.resolvedUiStyle
import com.niki914.uikit.base.ThemeStyle
import com.niki914.uikit.infra.component.settings.item.SettingsTokens
import com.niki914.uikit.infra.shape.G2FieldShape

fun resolveConnectedShape(
    index: Int,
    totalCount: Int,
    outerCorner: Dp = SettingsTokens.CardCornerRadius,
    innerCorner: Dp = 3.dp,
): Shape {
    if (totalCount <= 1) return G2FieldShape(outerCorner)
    return when (index) {
        0 -> G2FieldShape(
            topStart = outerCorner,
            topEnd = outerCorner,
            bottomEnd = innerCorner,
            bottomStart = innerCorner,
        )

        totalCount - 1 -> G2FieldShape(
            topStart = innerCorner,
            topEnd = innerCorner,
            bottomEnd = outerCorner,
            bottomStart = outerCorner,
        )

        else -> G2FieldShape(
            topStart = innerCorner,
            topEnd = innerCorner,
            bottomEnd = innerCorner,
            bottomStart = innerCorner,
        )
    }
}

data class ExpressiveIconTone(
    val containerColor: Color,
    val iconTint: Color,
)

@Composable
internal fun rememberExpressivePalette(isDark: Boolean): List<ExpressiveIconTone> {
    return remember(isDark) {
        if (isDark) {
            listOf(
                ExpressiveIconTone(Color(0xFF004B87), Color(0xFFB8D8FF)),
                ExpressiveIconTone(Color(0xFF75213E), Color(0xFFFFB2C5)),
                ExpressiveIconTone(Color(0xFF562577), Color(0xFFE2B8FF)),
                ExpressiveIconTone(Color(0xFF004F56), Color(0xFF79D5DF)),
                ExpressiveIconTone(Color(0xFF613B00), Color(0xFFFFBA53)),
                ExpressiveIconTone(Color(0xFF135B2E), Color(0xFF86E0A6)),
                ExpressiveIconTone(Color(0xFF772810), Color(0xFFFFB5A0)),
                ExpressiveIconTone(Color(0xFF2B3A8E), Color(0xFFBDC7FF)),
                ExpressiveIconTone(Color(0xFF751822), Color(0xFFFFB3B8)),
                ExpressiveIconTone(Color(0xFF424B00), Color(0xFFD3E066)),
            )
        } else {
            listOf(
                ExpressiveIconTone(Color(0xFFCCE5FF), Color(0xFF004B87)),
                ExpressiveIconTone(Color(0xFFFFD1DE), Color(0xFF8C1D40)),
                ExpressiveIconTone(Color(0xFFEADBFF), Color(0xFF622A88)),
                ExpressiveIconTone(Color(0xFFBCEEEF), Color(0xFF00535B)),
                ExpressiveIconTone(Color(0xFFFFE0A8), Color(0xFF7A4B00)),
                ExpressiveIconTone(Color(0xFFC4F2D2), Color(0xFF136433)),
                ExpressiveIconTone(Color(0xFFFFD7CA), Color(0xFF8E2E14)),
                ExpressiveIconTone(Color(0xFFD4DBFF), Color(0xFF283994)),
                ExpressiveIconTone(Color(0xFFFFD8D6), Color(0xFF901824)),
                ExpressiveIconTone(Color(0xFFE4F0A0), Color(0xFF4A5500)),
            )
        }
    }
}

// WHY: stride 3 is coprime to palette size 10 so adjacent rows never collide.
@Composable
fun resolveExpressiveIconTone(
    groupKey: String,
    index: Int = 0,
    isDark: Boolean = LocalAppDarkTheme.current,
): ExpressiveIconTone {
    val palette = rememberExpressivePalette(isDark)
    var h = groupKey.hashCode()
    h = h xor (h ushr 16)
    h *= 0x85ebca6b.toInt()
    h = h xor (h ushr 13)
    val base = h and 0x7FFFFFFF
    val colorIndex = (base + index * 3) % palette.size
    return palette[colorIndex]
}

@Composable
fun resolveSettingIconColors(
    key: String,
    index: Int = 0,
): Pair<Color, Color> {
    val themeStyle = resolvedUiStyle(UiStylePart.Settings)
    val isDark = LocalAppDarkTheme.current
    val colorScheme = MaterialTheme.colorScheme

    return when (themeStyle) {
        ThemeStyle.LiquidGlass -> {
            colorScheme.surfaceContainerHighest to colorScheme.onSurfaceVariant
        }

        ThemeStyle.Material3 -> {
            colorScheme.primaryContainer to colorScheme.onPrimaryContainer
        }

        ThemeStyle.Material3Expressive -> {
            val tone = resolveExpressiveIconTone(groupKey = key, index = index, isDark = isDark)
            tone.containerColor to tone.iconTint
        }
    }
}

@Composable
fun resolveSettingIconColors(
    row: SettingsRowSpec,
    index: Int = 0,
    groupKey: String? = null,
): Pair<Color, Color> {
    val effectiveKey = groupKey ?: row.id?.substringBeforeLast('.') ?: row.id ?: row.title
    return resolveSettingIconColors(key = effectiveKey, index = index)
}
