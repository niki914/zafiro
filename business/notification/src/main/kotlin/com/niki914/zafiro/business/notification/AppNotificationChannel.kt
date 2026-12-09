package com.niki914.zafiro.business.notification

import android.app.NotificationManager
import androidx.annotation.StringRes

enum class AppNotificationChannel(
    val id: String,
    @param:StringRes val channelNameResId: Int,
    val importance: Int,
) {
    // WHY: ColorOS and some OEMs may suppress third-party heads-up banners or sound even with IMPORTANCE_HIGH.
    Alerts(
        id = "zafiro_alerts",
        channelNameResId = R.string.notification_channel_alerts,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),

    Resident(
        id = "zafiro_resident_v2",
        channelNameResId = R.string.notification_channel_resident,
        importance = NotificationManager.IMPORTANCE_LOW,
    );
}
