package com.niki914.zafiro.app.ui.chat.composable.section

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.chat.composable.action.EmbeddedActionStep
import com.niki914.zafiro.app.ui.chat.composable.action.StandaloneActionCard
import com.niki914.zafiro.app.ui.chat.model.ActionBodyUi
import com.niki914.zafiro.app.ui.chat.model.ActionUiModel
import com.niki914.zafiro.app.ui.chat.model.TurnSection
import com.niki914.zafiro.app.ui.chat.composable.spacing.BlockHeaderInsetExpanded
import com.niki914.zafiro.app.ui.model.ToolPresentation

@Composable
internal fun WrappedStepsContainer(
    section: TurnSection.WrappedSteps,
    modifier: Modifier = Modifier,
) {
    if (section.steps.isEmpty()) return

    val titleRes = if (section.isExpanded) {
        R.plurals.ui_steps_collapse_count
    } else {
        R.plurals.ui_steps_wrapped_count
    }

    val outerAction = ActionUiModel(
        key = section.key,
        iconSource = ToolPresentation.IconSource.Vector(ToolPresentation.Multi),
        title = pluralStringResource(
            titleRes,
            section.steps.size,
            section.steps.size,
        ),
        isExpanded = section.isExpanded,
        onToggle = section.onToggle,
        body = ActionBodyUi.Standard.Simple(),
    )

    StandaloneActionCard(
        action = outerAction,
        modifier = modifier,
        contentPadding = PaddingValues(
            start = BlockHeaderInsetExpanded,
            end = BlockHeaderInsetExpanded,
            top = 6.dp,
            bottom = 6.dp,
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            section.steps.forEach { stepAction ->
                key(stepAction.key) {
                    EmbeddedActionStep(action = stepAction)
                }
            }
        }
    }
}
