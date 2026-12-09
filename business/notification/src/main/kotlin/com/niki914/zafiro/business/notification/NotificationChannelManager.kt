package com.niki914.zafiro.business.notification

import android.app.Notification
import androidx.core.app.NotificationCompat

interface NotificationChannelManager {

    fun isNotificationPermissionGranted(): Boolean

    suspend fun post(
        channel: AppNotificationChannel,
        notificationId: Int,
        block: NotificationCompat.Builder.() -> Unit,
    ): Boolean

    fun buildNotification(
        channel: AppNotificationChannel,
        block: NotificationCompat.Builder.() -> Unit,
    ): Notification

    fun cancel(notificationId: Int)
}
