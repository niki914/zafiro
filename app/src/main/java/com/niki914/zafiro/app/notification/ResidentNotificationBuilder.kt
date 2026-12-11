package com.niki914.zafiro.app.notification

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.api.text.PreviewMarkers
import com.niki914.zafiro.app.MainActivity
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.model.ToolPresentation
import com.niki914.zafiro.business.notification.AppNotificationChannel
import com.niki914.zafiro.business.notification.NotificationChannelManager
import com.niki914.zafiro.runtime.service.AgentRuntimeService

// WHY: uses system BigTextStyle instead of RemoteViews to avoid OEM layout distortion and dark-mode issues.
object ResidentNotificationBuilder {

    const val NOTIFICATION_ID: Int = 1001

    const val ACTION_STOP = "com.niki914.zafiro.action.RESIDENT_STOP"
    const val ACTION_APPROVE = "com.niki914.zafiro.action.RESIDENT_APPROVE"
    const val ACTION_DECLINE = "com.niki914.zafiro.action.RESIDENT_DECLINE"

    private const val REQUEST_CODE_CONTENT = 101
    private const val REQUEST_CODE_STOP = 102
    private const val REQUEST_CODE_APPROVE = 103
    private const val REQUEST_CODE_DECLINE = 104

    const val COLOR_RUNNING: Int = 0xFF22C55E.toInt()
    const val COLOR_WAITING_APPROVAL: Int = 0xFFD97706.toInt()
    const val COLOR_FAILED: Int = 0xFFEF4444.toInt()
    const val COLOR_IDLE: Int = 0xFF2563EB.toInt()

    private const val BODY_MAX_CHARS = 120

    private val WHITESPACE = Regex("\\s+")

    fun resolveColor(status: AgentState): Int = when (status) {
        is AgentState.Thinking,
        is AgentState.Generating,
        is AgentState.ToolRunning,
        AgentState.Stopping -> COLOR_RUNNING

        is AgentState.WaitingApproval -> COLOR_WAITING_APPROVAL

        is AgentState.Idle -> when (status.lastOutcome) {
            TurnOutcome.Failed -> COLOR_FAILED
            null, TurnOutcome.Completed, TurnOutcome.Interrupted -> COLOR_IDLE
        }
    }

    @StringRes
    fun resolveTitleResId(state: AgentState): Int = when (state) {
        is AgentState.Idle -> when (state.lastOutcome) {
            null, TurnOutcome.Completed -> R.string.agent_resident_title_idle
            TurnOutcome.Failed -> R.string.agent_resident_title_failed
            TurnOutcome.Interrupted -> R.string.agent_resident_title_interrupted
        }

        is AgentState.Thinking -> R.string.agent_resident_title_thinking
        is AgentState.Generating -> R.string.agent_resident_title_generating
        is AgentState.ToolRunning -> R.string.agent_resident_title_tool_running
        is AgentState.WaitingApproval -> R.string.agent_resident_title_waiting_approval
        AgentState.Stopping -> R.string.agent_resident_title_stopping
    }

    fun resolveBody(state: AgentState, context: Context): String? {
        val raw = when (state) {
            is AgentState.Generating -> state.text?.let(PreviewMarkers::strip)
            is AgentState.Thinking -> state.text?.let(PreviewMarkers::strip)
            is AgentState.ToolRunning ->
                ToolPresentation.runningText(context, state.toolName, state.label)

            is AgentState.WaitingApproval -> when (val req = state.request) {
                is ApprovalRequest.ToolExecution -> listOfNotNull(
                    req.command.takeIf { it.isNotBlank() } ?: req.toolName,
                    req.matchedPattern.takeIf { it.isNotBlank() }
                        ?.let { context.getString(R.string.agent_resident_body_matched_pattern, it) },
                ).joinToString(" · ")

                is ApprovalRequest.ScreenControlConsent ->
                    context.getString(R.string.screen_control_consent_title)

                is ApprovalRequest.AppPatchConsent ->
                    context.getString(R.string.app_patch_consent_title)
            }

            is AgentState.Idle -> state.lastText?.let(PreviewMarkers::strip)
            AgentState.Stopping -> null
        }
        val singleLine =
            raw?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (singleLine.length <= BODY_MAX_CHARS) return singleLine
        val end = BODY_MAX_CHARS - 1
        val cut = if (Character.isHighSurrogate(singleLine[end - 1])) end - 1 else end
        return singleLine.substring(0, cut) + "…"
    }

    fun createContentIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, REQUEST_CODE_CONTENT, intent, flags)
    }

    fun createStopIntent(context: Context): PendingIntent {
        val intent = Intent(context, AgentRuntimeService::class.java).apply {
            action = ACTION_STOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(context, REQUEST_CODE_STOP, intent, flags)
    }

    fun createApproveIntent(context: Context): PendingIntent {
        val intent = Intent(context, AgentRuntimeService::class.java).apply {
            action = ACTION_APPROVE
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(context, REQUEST_CODE_APPROVE, intent, flags)
    }

    fun createDeclineIntent(context: Context): PendingIntent {
        val intent = Intent(context, AgentRuntimeService::class.java).apply {
            action = ACTION_DECLINE
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(context, REQUEST_CODE_DECLINE, intent, flags)
    }

    fun build(
        context: Context,
        channelManager: NotificationChannelManager,
        status: AgentState,
        contentIntent: PendingIntent? = createContentIntent(context),
        stopIntent: PendingIntent? = createStopIntent(context),
        approveIntent: PendingIntent? = createApproveIntent(context),
        declineIntent: PendingIntent? = createDeclineIntent(context),
    ): Notification {
        return channelManager.buildNotification(AppNotificationChannel.Resident) {
            val icon = context.applicationInfo.icon.takeIf { it != 0 }
                ?: android.R.drawable.ic_dialog_info
            setSmallIcon(icon)

            val title = context.getString(resolveTitleResId(status))
            setContentTitle(title)

            val body = resolveBody(status, context)
            if (body != null) {
                setContentText(body)
                setStyle(NotificationCompat.BigTextStyle().bigText(body))
            }

            if (contentIntent != null) {
                setContentIntent(contentIntent)
            }
            setOngoing(true)
            setOnlyAlertOnce(true)
            setCategory(NotificationCompat.CATEGORY_SERVICE)
            setColor(resolveColor(status))
            setColorized(true)

            when (status) {
                is AgentState.Generating,
                is AgentState.Thinking,
                is AgentState.ToolRunning -> {
                    if (stopIntent != null) {
                        addAction(
                            0,
                            context.getString(R.string.agent_resident_action_stop),
                            stopIntent,
                        )
                    }
                }

                is AgentState.WaitingApproval -> {
                    if (approveIntent != null) {
                        addAction(
                            0,
                            context.getString(R.string.agent_resident_action_approve),
                            approveIntent,
                        )
                    }
                    if (declineIntent != null) {
                        addAction(
                            0,
                            context.getString(R.string.agent_resident_action_decline),
                            declineIntent,
                        )
                    }
                }

                is AgentState.Idle,
                AgentState.Stopping -> Unit
            }
        }
    }
}
