package com.vulnspace.app.notifications

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class CommunityMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val user = PushNotifications.prefs(this).getString("user_id", null) ?: return
        PushNotifications.bind(this, user)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val recipient = data["recipient_user_id"] ?: return
        if (recipient != PushNotifications.prefs(this).getString("user_id", null)) return
        val id = data["notification_id"] ?: return
        if (runCatching { java.util.UUID.fromString(id) }.isFailure) return
        PushNotifications.showNotification(this, id, data["title"].orEmpty(), data["body"].orEmpty(),
            data["content_id"], recipient)
    }
}
