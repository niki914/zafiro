package com.niki914.zafiro.app.ui.chat.composable.body.standard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.chat.helper.CopyBtnGap
import com.niki914.zafiro.app.ui.chat.helper.MiniCopyButton
import com.niki914.zafiro.app.ui.chat.helper.OutputBtnInset
import com.niki914.zafiro.app.ui.chat.helper.tapToOpenViewer
import com.niki914.zafiro.app.ui.chat.model.ActionBodyUi
import com.niki914.zafiro.app.ui.viewer.LocalViewerOpener
import com.niki914.zafiro.app.ui.viewer.ViewerContent

@Composable
internal fun SimpleStatusBody(
    ui: ActionBodyUi.Standard.Simple,
    modifier: Modifier = Modifier,
) {
    if (ui.isRunning) {
        Text(
            text = stringResource(R.string.ui_tool_status_running),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }

    val openViewer = LocalViewerOpener.current
    val rawReason = remember(ui.reason) { ui.reason?.trim() }
    val isMultiline = rawReason?.contains('\n') == true
    val hasCopyableReason = ui.isFailed && !rawReason.isNullOrBlank()

    val text = if (hasCopyableReason) {
        val prefix = stringResource(R.string.ui_tool_status_failed)
        if (isMultiline) {
            "$prefix:\n$rawReason"
        } else {
            "$prefix: $rawReason"
        }
    } else {
        stringResource(if (ui.isFailed) R.string.ui_tool_status_failed else R.string.ui_tool_status_success)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .tapToOpenViewer(enabled = hasCopyableReason) {
                openViewer(ViewerContent.Text(rawReason.orEmpty()))
            },
    ) {
        SelectionContainer {
            Text(
                text = text,
                style = if (hasCopyableReason) {
                    MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                } else {
                    MaterialTheme.typography.bodySmall
                },
                color = if (ui.isFailed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = if (hasCopyableReason) OutputBtnInset else 0.dp),
            )
        }

        if (hasCopyableReason) {
            MiniCopyButton(
                text = rawReason,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = CopyBtnGap, end = CopyBtnGap),
            )
        }
    }
}
