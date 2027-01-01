package com.niki914.zafiro.app.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.niki914.logging.Logger
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.service.findService

class ResidentNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ResidentNotificationBuilder.ACTION_STOP -> {
                Logger.i(TAG, "Resident notification: Stop clicked")
                findService<AgentControl>()?.stop()
            }

            ResidentNotificationBuilder.ACTION_APPROVE -> {
                Logger.i(TAG, "Resident notification: Approve clicked")
                ResidentNotificationManager.resolveApproval(ApprovalDecision.Allow)
            }

            ResidentNotificationBuilder.ACTION_DECLINE -> {
                Logger.i(TAG, "Resident notification: Decline clicked")
                ResidentNotificationManager.resolveApproval(ApprovalDecision.Deny)
            }
        }
    }

    private companion object {
        const val TAG = "niki914_zafiro_ResidentNotificationActionReceiver"
    }
}
