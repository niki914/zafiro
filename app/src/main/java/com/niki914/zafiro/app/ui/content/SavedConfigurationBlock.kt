package com.niki914.zafiro.app.ui.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.niki914.uikit.infra.component.SwipeDismissSettingsItemCard
import com.niki914.uikit.infra.component.settings.item.SettingLeadingSlot
import com.niki914.uikit.infra.component.settings.item.SettingTrailingSlot
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.model.SavedConfigSummary

@Composable
internal fun SavedConfigurationBlock(
    configs: List<SavedConfigSummary>,
    onEditClick: (String) -> Unit,
    onActivateClick: (String) -> Unit,
    onDeleteRequest: (String) -> Unit,
) {
    Column {
        Text(
            text = stringResource(R.string.ui_settings_saved_configuration_title),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Column(
            modifier = Modifier.padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            configs.forEach { config ->
                key(config.id) {
                    SwipeDismissSettingsItemCard(
                        title = config.name,
                        summary = config.modelId,
                        leadingSlot = SettingLeadingSlot.Selector(
                            selected = config.isActive,
                        ),
                        trailingSlot = SettingTrailingSlot.ActionText(
                            text = stringResource(R.string.ui_settings_saved_configuration_edit),
                            onClick = { onEditClick(config.id) },
                        ),
                        onClick = { onActivateClick(config.id) },
                        onDismissRequest = { onDeleteRequest(config.id) },
                        swipeEnabled = !config.isActive,
                    )
                }
            }
        }
    }
}
