package com.niki914.zafiro.app.ui.content

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.niki914.uikit.base.BaseTheme
import com.niki914.uikit.button.ZafiroButton
import com.niki914.uikit.dialog.ZafiroDialog
import com.niki914.uikit.dialog.ZafiroSingleChoiceDialog
import com.niki914.uikit.infra.component.SettingExpandableTextItem
import com.niki914.uikit.infra.component.SettingToggleItem
import com.niki914.uikit.infra.component.SettingsGroupCard
import com.niki914.uikit.infra.component.SettingsItemDivider
import com.niki914.uikit.infra.nav.TitleBarScrollState
import com.niki914.uikit.screen.ZafiroScreen
import com.niki914.uikit.screen.rememberZafiroScreenState

private val MOCK_PROTOCOLS = listOf(
    "deepseek",
    "openai-chat-completions",
    "google-openai",
    "openai-responses",
    "anthropic-messages",
)

@Composable
private fun DesignValueRow(
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        )
    }
}

@Composable
private fun DesignSavedConfigRow(
    title: String,
    modelId: String,
    isActive: Boolean,
    onActivateClick: () -> Unit,
    onEditClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEditClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (isActive) {
                Icons.Default.RadioButtonChecked
            } else {
                Icons.Default.RadioButtonUnchecked
            },
            contentDescription = null,
            modifier = Modifier
                .size(20.dp)
                .clickable(onClick = onActivateClick),
            tint = if (isActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            },
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = modelId,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(name = "Model Config Redesign", showBackground = true, widthDp = 420, heightDp = 1000)
@Composable
private fun ModelConfigRedesignPreview() {
    BaseTheme {
        var overrideEnabled by remember { mutableStateOf(false) }
        var endpointOpen by remember { mutableStateOf(false) }
        var modelOpen by remember { mutableStateOf(false) }
        var apiKeyOpen by remember { mutableStateOf(false) }
        var apiKeyVisible by remember { mutableStateOf(false) }
        var promptOpen by remember { mutableStateOf(true) }
        var protocol by remember { mutableStateOf("openai-responses") }
        var configsActiveIndex by remember { mutableStateOf(0) }
        var configs by remember {
            mutableStateOf(
                listOf(
                    "DeepSeek 主力" to "deepseek-v4-pro",
                    "Backup OpenAI" to "gpt-5.4",
                    "Anthropic 备用" to "claude-sonnet-4-6",
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            SettingsGroupCard {
                SettingExpandableTextItem(
                    title = "Name",
                    value = "Backup OpenAI",
                    onValueChange = {},
                    placeholder = "",
                    minLines = 1,
                    maxLines = 1,
                    expanded = false,
                    onExpandedChange = {},
                )
                SettingsItemDivider()
                SettingToggleItem(
                    title = "Override endpoint",
                    description = if (overrideEnabled) {
                        "Use custom endpoint"
                    } else {
                        "Use provider official endpoint"
                    },
                    checked = overrideEnabled,
                    onCheckedChange = { overrideEnabled = it },
                )
                SettingsItemDivider()
                SettingExpandableTextItem(
                    title = "Endpoint",
                    value = "https://api.openai.com/v1/responses",
                    onValueChange = {},
                    placeholder = "https://",
                    enabled = overrideEnabled,
                    minLines = 3,
                    maxLines = 6,
                    expanded = endpointOpen,
                    onExpandedChange = { endpointOpen = it },
                )
                SettingsItemDivider()
                SettingExpandableTextItem(
                    title = "Model",
                    value = "gpt-5.4",
                    onValueChange = {},
                    placeholder = "",
                    minLines = 1,
                    maxLines = 1,
                    expanded = modelOpen,
                    onExpandedChange = { modelOpen = it },
                )
                SettingsItemDivider()
                DesignValueRow(
                    title = "Protocol",
                    value = protocol,
                    onClick = {},
                )
                SettingsItemDivider()
                SettingExpandableTextItem(
                    title = "API Key",
                    value = "sk-demo-0123456789abcdef",
                    onValueChange = {},
                    placeholder = "",
                    secretVisible = apiKeyVisible,
                    onToggleSecretVisibility = { apiKeyVisible = !apiKeyVisible },
                    minLines = 1,
                    maxLines = 1,
                    expanded = apiKeyOpen,
                    onExpandedChange = { apiKeyOpen = it },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Saved Configuration",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
                SettingsGroupCard {
                    configs.forEachIndexed { index, (name, modelId) ->
                        if (index > 0) SettingsItemDivider()
                        DesignSavedConfigRow(
                            title = name,
                            modelId = modelId,
                            isActive = index == configsActiveIndex,
                            onActivateClick = { configsActiveIndex = index },
                            onEditClick = {},
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "System Prompt",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
                SettingsGroupCard {
                    SettingExpandableTextItem(
                        title = "Prompt",
                        value = "You are Zafiro, a helpful assistant.",
                        onValueChange = {},
                        placeholder = "",
                        description = null,
                        minLines = 3,
                        maxLines = 8,
                        expanded = promptOpen,
                        onExpandedChange = { promptOpen = it },
                    )
                }
            }
        }
    }
}

@Preview(name = "General Settings Redesign", showBackground = true, widthDp = 420, heightDp = 400)
@Composable
private fun GeneralSettingsRedesignPreview() {
    BaseTheme {
        var loadLastConversation by remember { mutableStateOf(true) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            SettingsGroupCard {
                DesignValueRow(
                    title = "Language",
                    value = "简体中文",
                    onClick = {},
                )
                SettingsItemDivider()
                SettingToggleItem(
                    title = "启动时载入上次对话",
                    checked = loadLastConversation,
                    onCheckedChange = { loadLastConversation = it },
                )
            }
        }
    }
}

@Preview(name = "Single Choice Dialog", showBackground = true, widthDp = 420, heightDp = 800)
@Composable
private fun SingleChoiceDialogPreview() {
    BaseTheme {
        val screenState = rememberZafiroScreenState(
            showLeftButton = false,
            showRightButton = false,
            showBlurLayer = false,
        )
        var selectedProtocol by remember { mutableStateOf("openai-responses") }
        ZafiroScreen(
            state = screenState,
            titleBarScroll = remember { TitleBarScrollState() },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                ZafiroSingleChoiceDialog(
                    visible = true,
                    onDismissRequest = {},
                    title = "Protocol",
                    options = MOCK_PROTOCOLS,
                    selectedId = selectedProtocol,
                    optionId = { it },
                    optionLabel = { it },
                    onSelect = { selectedProtocol = it },
                )
            }
        }
    }
}
