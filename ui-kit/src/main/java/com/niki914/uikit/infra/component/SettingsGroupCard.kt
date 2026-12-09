package com.niki914.uikit.infra.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.niki914.uikit.base.ThemeStyle
import com.niki914.uikit.base.UiStylePart
import com.niki914.uikit.base.resolvedUiStyle
import com.niki914.uikit.infra.component.settings.item.SettingsTokens
import com.niki914.uikit.infra.component.settings.resolveConnectedShape
import com.niki914.uikit.infra.shape.G2CardShape

interface SettingsConnectedGroupScope {
    fun item(content: @Composable (shape: Shape, isStandalone: Boolean, index: Int) -> Unit)
}

private class SettingsConnectedGroupScopeImpl : SettingsConnectedGroupScope {
    val items = mutableListOf<@Composable (shape: Shape, isStandalone: Boolean, index: Int) -> Unit>()

    override fun item(content: @Composable (shape: Shape, isStandalone: Boolean, index: Int) -> Unit) {
        items.add(content)
    }
}

@Composable
fun SettingsConnectedGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    builder: SettingsConnectedGroupScope.() -> Unit,
) {
    val scope = SettingsConnectedGroupScopeImpl().apply(builder)
    val isConnected = resolvedUiStyle(UiStylePart.Settings) != ThemeStyle.LiquidGlass

    if (isConnected) {
        Column(modifier = modifier.fillMaxWidth()) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    modifier = Modifier.padding(
                        start = SettingsTokens.ContentPaddingStart,
                        end = SettingsTokens.ContentPaddingEnd,
                    ),
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val total = scope.items.size
                scope.items.forEachIndexed { index, itemContent ->
                    val shape = resolveConnectedShape(index, total)
                    itemContent(shape, true, index)
                }
            }
        }
    } else {
        SettingsGroupCard(
            title = title,
            modifier = modifier,
        ) {
            val total = scope.items.size
            scope.items.forEachIndexed { index, itemContent ->
                itemContent(G2CardShape(SettingsTokens.CardCornerRadius), false, index)
                if (index != total - 1) {
                    SettingsItemDivider()
                }
            }
        }
    }
}

@Composable
fun <T> SettingsGroupCard(
    items: List<T>,
    modifier: Modifier = Modifier,
    title: String? = null,
    itemContent: @Composable (item: T, shape: Shape, isStandalone: Boolean, index: Int) -> Unit,
) {
    SettingsConnectedGroup(
        title = title,
        modifier = modifier,
    ) {
        items.forEach { item ->
            item { shape, isStandalone, index ->
                itemContent(item, shape, isStandalone, index)
            }
        }
    }
}

@Composable
fun SettingsGroupCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val titleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLow
    val cardShape = G2CardShape(28.dp)

    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = titleColor,
                modifier = Modifier.padding(
                    start = SettingsTokens.ContentPaddingStart,
                    end = SettingsTokens.ContentPaddingEnd,
                ),
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(cardColor, cardShape),
            content = content,
        )
    }
}
