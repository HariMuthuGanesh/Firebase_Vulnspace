package com.vulnspace.app.notifications

import android.app.PendingIntent
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.vulnspace.app.MainActivity

class CommunityMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val user = PushNotifications.prefs(this).getString("user_id", null) ?: return
        PushNotifications.bind(this, user)
    }
    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val recipient = data["recipient_user_id"] ?: return
        if (recipient != PushNotifications.prefs(this).getString("user_id", null)) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val id = data["notification_id"] ?: return
        PushNotifications.channel(this)
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("notification_id", id)
            putExtra("content_id", data["content_id"])
            putExtra("recipient_user_id", recipient)
        }
        val pending = PendingIntent.getActivity(this, id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = data["title"] ?: message.notification?.title ?: "VulnSpace"
        val body = data["body"] ?: message.notification?.body ?: ""
        val notification = NotificationCompat.Builder(this, PushNotifications.CHANNEL)
            .setSmallIcon(com.vulnspace.app.R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(pending).setAutoCancel(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        NotificationManagerCompat.from(this).notify(id, 0, notification)
    }
}
