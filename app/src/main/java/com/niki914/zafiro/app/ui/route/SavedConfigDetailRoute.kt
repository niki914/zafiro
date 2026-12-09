package com.niki914.zafiro.app.ui.route

import androidx.compose.runtime.Composable
import com.niki914.zafiro.app.ui.content.SavedConfigDetailContent
import com.niki914.zafiro.app.ui.nav.SavedConfigDetailPage
import com.niki914.zafiro.app.ui.nav.SavedConfigPromptEditPage
import com.niki914.zafiro.app.ui.nav.ZafiroPage

@Composable
internal fun SavedConfigDetailRoute(
    page: SavedConfigDetailPage,
    onBack: () -> Unit,
    onPopMultiple: (Int) -> Unit,
    onPush: (ZafiroPage) -> Unit,
) {
    SavedConfigDetailContent(
        page = page,
        onBack = onBack,
        onOpenPromptEdit = {
            onPush(
                SavedConfigPromptEditPage(
                    configId = page.configId,
                    providerId = page.providerId,
                )
            )
        },
        // WHY: pop 2 routes on create-save to skip provider selection and return directly to Model Configuration.
        onSaveCompleted = {
            if (page.isCreating) onPopMultiple(2) else onBack()
        },
    )
}
