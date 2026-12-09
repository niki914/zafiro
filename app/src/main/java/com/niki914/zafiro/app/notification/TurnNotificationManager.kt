package com.niki914.zafiro.app.notification

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.niki914.logging.Logger
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.app.MainActivity
import com.niki914.zafiro.app.conversation.ConversationRepo
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.business.notification.AppNotificationChannel
import com.niki914.zafiro.business.notification.NotificationChannelManager
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.service.requireService

object TurnNotificationManager {

    private const val TAG = "niki914_zafiro_TurnNotificationManager"

    @Volatile
    var visibleConversationId: String? = null

    @Volatile
    private var hostActiveConversationId: String? = null

    private var app: Application? = null

    fun init(application: Application) {
        app = application
    }

    fun markHostTurnStarted(conversationId: String) {
        hostActiveConversationId = conversationId
    }

    fun markHostTurnEnded(conversationId: String) {
        if (hostActiveConversationId == conversationId) {
            hostActiveConversationId = null
        }
    }

    fun isConversationVisible(conversationId: String): Boolean {
        val appService = findService<ApplicationService>() ?: return false
        val isForeground = appService.getActivity() != null
        return isForeground && visibleConversationId == conversationId
    }

    suspend fun onTurnEvent(conversationId: String, state: AgentState) {
        if (!XRepo.turnNotificationEnabled()) {
            return
        }
        if (conversationId == "host" || conversationId == hostActiveConversationId) {
            Logger.d(
                TAG,
                "skipping notification: conversation $conversationId is triggered by host"
            )
            return
        }
        if (isConversationVisible(conversationId)) {
            Logger.d(
                TAG,
                "skipping notification: conversation $conversationId is currently visible in foreground"
            )
            return
        }
        if (state is AgentState.Idle && state.lastOutcome == null) {
            return
        }

        val context =
            app ?: runCatching { requireService<ApplicationService>().getApplication() }.getOrNull()
            ?: return
        val titleRes = ResidentNotificationBuilder.resolveTitleResId(state)
        val title = context.getString(titleRes)
        val body = ResidentNotificationBuilder.resolveBody(state, context) ?: title

        val conversationRecord =
            runCatching { ConversationRepo.getConversation(conversationId) }.getOrNull()
        val subText = conversationRecord?.summary?.title?.takeIf { it.isNotBlank() }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ApplicationService.EXTRA_TARGET_CONVERSATION_ID, conversationId)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            conversationId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val channelManager = findService<NotificationChannelManager>() ?: return
        channelManager.post(AppNotificationChannel.Alerts, conversationId.hashCode()) {
            val icon =
                context.applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.ic_dialog_info
            setSmallIcon(icon)
            setContentTitle(title)
            subText?.let { setSubText(it) }
            setContentText(body)
            setStyle(NotificationCompat.BigTextStyle().bigText(body))
            setContentIntent(contentIntent)
            setAutoCancel(true)
        }
    }

    fun cancelNotification(conversationId: String) {
        findService<NotificationChannelManager>()?.cancel(conversationId.hashCode())
    }

    internal fun resetForTest() {
        visibleConversationId = null
        hostActiveConversationId = null
    }
}
