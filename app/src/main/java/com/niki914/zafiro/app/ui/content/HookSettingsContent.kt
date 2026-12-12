package com.niki914.zafiro.app.ui.content

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.niki914.uikit.infra.component.settings.SettingsPageSpec
import com.niki914.uikit.infra.component.settings.SettingsRowAction
import com.niki914.uikit.infra.component.settings.SettingsRowSpec
import com.niki914.uikit.infra.component.settings.SettingsSectionLayout
import com.niki914.uikit.infra.component.settings.SettingsSectionSpec
import com.niki914.uikit.infra.component.settings.SettingsSpecPageContent
import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.PatchOpResult
import com.niki914.zafiro.api.PatchSuiteSummary
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.helper.ZafiroToast
import com.niki914.zafiro.mod.dynamic.PlantReport
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HOOK_SUITE_ROW_ID_PREFIX = "hook.suite."

@Composable
fun HookSettingsContent() {
    val service = remember { requireService<AppPatchService>() }
    val scope = rememberCoroutineScope()

    var items by remember { mutableStateOf<List<PatchSuiteSummary>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val saveFailedTemplate = stringResource(R.string.hook_save_failed)
    val trippedText = stringResource(R.string.hook_status_tripped)
    val cleanupFailedText = stringResource(R.string.hook_cleanup_failed)

    LaunchedEffect(service) {
        items = withContext(Dispatchers.IO) { service.listSuites() }
            .sortedByDescending { it.updatedAtMs }
        isLoading = false
    }
    val pageDescription = when {
        isLoading || items.isNotEmpty() -> stringResource(R.string.hook_page_description)
        else -> stringResource(R.string.hook_page_empty_description)
    }
    val loadingText = stringResource(R.string.hook_loading)

    SettingsSpecPageContent(
        spec = hookSettingsSpec(
            items = items,
            isLoading = isLoading,
            isSaving = isSaving,
            pageDescription = pageDescription,
            loadingText = loadingText,
            trippedText = trippedText,
        ),
        contentAfterSections = {
            statusMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        onAction = { action ->
            when (action) {
                is SettingsRowAction.Navigate -> {
                    ZafiroToast.show(R.string.hook_talk_to_agent)
                }

                is SettingsRowAction.ToggleChanged -> {
                    val index =
                        hookSuiteIndexFromRowId(action.id) ?: return@SettingsSpecPageContent
                    val item = items.getOrNull(index) ?: return@SettingsSpecPageContent
                    val updatedItems = items.toMutableList().also { mutableItems ->
                        mutableItems[index] = item.copy(enabled = action.checked)
                    }
                    scope.launch {
                        isSaving = true
                        val result = runCatchingCancellable {
                            withContext(Dispatchers.IO) {
                                service.setEnabled(item.name, action.checked)
                            }
                        }
                        val failure = result.exceptionOrNull()
                        val opFailure = (result.getOrNull() as? PatchOpResult.Failure)?.message
                        val cleanupFailed =
                            (result.getOrNull() as? PatchOpResult.Success)?.filePlantStatus ==
                                PlantReport.CLEANUP_FAILED
                        if (failure == null && opFailure == null) {
                            items = updatedItems
                            statusMessage = if (cleanupFailed) cleanupFailedText else null
                        } else {
                            statusMessage = opFailure
                                ?: saveFailedTemplate.format(
                                    failure?.message ?: failure?.javaClass?.simpleName
                                )
                        }
                        isSaving = false
                    }
                }

                else -> Unit
            }
        },
    )
}

private fun hookSettingsSpec(
    items: List<PatchSuiteSummary>,
    isLoading: Boolean,
    isSaving: Boolean,
    pageDescription: String,
    loadingText: String,
    trippedText: String,
): SettingsPageSpec {
    val sections = when {
        isLoading -> listOf(
            SettingsSectionSpec(
                layout = SettingsSectionLayout.GroupedCard,
                rows = listOf(
                    SettingsRowSpec.Message(
                        title = loadingText,
                        horizontalPadding = 0.dp,
                        verticalPadding = 0.dp,
                    )
                ),
            )
        )

        items.isNotEmpty() -> listOf(
            SettingsSectionSpec(
                layout = SettingsSectionLayout.CardList,
                rows = items.mapIndexed { index, item ->
                    SettingsRowSpec.ToggleNavigation(
                        id = hookSuiteRowId(index),
                        title = item.name,
                        summary = hookSuiteSummary(item, trippedText),
                        checked = item.enabled,
                        enabled = !isSaving,
                    )
                },
            )
        )

        else -> emptyList()
    }

    return SettingsPageSpec(
        description = pageDescription,
        sections = sections,
    )
}

private fun hookSuiteSummary(item: PatchSuiteSummary, trippedText: String): String {
    val targets = item.targets.joinToString { it.packageName }
    return if (item.tripped) "$targets · $trippedText" else targets
}

private fun hookSuiteRowId(index: Int): String = "$HOOK_SUITE_ROW_ID_PREFIX$index"

private fun hookSuiteIndexFromRowId(id: String): Int? {
    if (!id.startsWith(HOOK_SUITE_ROW_ID_PREFIX)) return null
    return id.removePrefix(HOOK_SUITE_ROW_ID_PREFIX).toIntOrNull()
}
