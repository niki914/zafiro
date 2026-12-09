package com.niki914.zafiro.app.ui.route

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.niki914.uikit.button.ZafiroTonalButton
import com.niki914.uikit.infra.component.SettingsDetailPageDefaults
import com.niki914.uikit.screen.zafiroActionButtonBottomPadding
import com.niki914.uikit.screen.zafiroScreenBottomPadding
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.content.ThemeSettingsContent
import com.niki914.zafiro.app.ui.nav.ProviderPickPage
import com.niki914.zafiro.app.ui.nav.ZafiroPage

@Composable
internal fun OnboardingThemeRoute(
    onPush: (ZafiroPage) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        ThemeSettingsContent(
            showExistingBackupHint = true,
            onPush = onPush,
            contentBottomPadding = zafiroScreenBottomPadding() +
                    SettingsDetailPageDefaults.RootVerticalSpacing +
                    SettingsDetailPageDefaults.ActionButtonReservedHeight,
        )
        ZafiroTonalButton(
            text = stringResource(R.string.ui_onboard_configure_next),
            onClick = { onPush(ProviderPickPage) },
            buttonHeight = SettingsDetailPageDefaults.ActionButtonReservedHeight,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = SettingsDetailPageDefaults.HorizontalPadding,
                    end = SettingsDetailPageDefaults.HorizontalPadding,
                    bottom = zafiroActionButtonBottomPadding(),
                ),
        )
    }
}
