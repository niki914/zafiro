package com.niki914.zafiro.app.ui.route

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.niki914.zafiro.api.telemetry.Metrics
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.app.ui.content.DonePageContent
import com.niki914.zafiro.app.ui.nav.HomePage
import com.niki914.zafiro.app.ui.nav.OnboardingPreferencesPage
import com.niki914.zafiro.app.ui.nav.ZafiroPage
import com.niki914.zafiro.repo.XRepo

@Composable
internal fun DonePageRoute(
    onPush: (ZafiroPage) -> Unit,
    onResetTo: (ZafiroPage) -> Unit,
) {
    // WHY: entering DonePage marks onboarding complete so cold start does not replay onboarding if the user exits before tapping Enter.
    LaunchedEffect(Unit) {
        completeOnboarding()
    }

    DonePageContent(
        onEnterHome = { onResetTo(HomePage) },
        onOpenPreferences = {
            onPush(OnboardingPreferencesPage)
        },
    )
}

private suspend fun completeOnboarding() {
    if (XRepo.onboardingCompleted()) {
        return
    }
    XRepo.setOnboardingCompleted(true)
    val active = runCatchingCancellable {
        XRepo.llmConfigs.document().activeConfig()
    }.getOrNull()
    Metrics.onboardComplete(active?.provider?.lowercase()?.ifBlank { "unknown" } ?: "unknown")
}
