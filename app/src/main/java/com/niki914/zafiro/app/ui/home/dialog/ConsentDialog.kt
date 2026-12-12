package com.niki914.zafiro.app.ui.home.dialog

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.niki914.uikit.dialog.ZafiroDialog
import com.niki914.uikit.dialog.ZafiroDialogButton

@Composable
internal fun ConsentDialog(
    onAgree: () -> Unit,
    onDeny: () -> Unit,
    @StringRes titleRes: Int,
    @StringRes bodyRes: Int,
    @StringRes agreeRes: Int,
    @StringRes denyRes: Int,
) {
    ZafiroDialog(
        visible = true,
        onDismissRequest = onDeny,
        dismissOnBackgroundTap = false,
        title = {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            Text(
                text = stringResource(bodyRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        actions = {
            ZafiroDialogButton(
                text = stringResource(denyRes),
                onClick = onDeny,
                isPrimary = false,
            )
            ZafiroDialogButton(
                text = stringResource(agreeRes),
                onClick = onAgree,
                isPrimary = true,
            )
        },
    )
}
