package com.vulnspace.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.vulnspace.app.MainActivity
import com.vulnspace.app.domain.model.AppNotification
import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.*
import java.util.concurrent.TimeUnit

object PushNotifications {
    data class Target(val notificationId: String, val contentId: String?, val userId: String)
    val pending = kotlinx.coroutines.flow.MutableStateFlow<Target?>(null)

    fun open(intent: Intent?) {
        val id = intent?.getStringExtra("notification_id") ?: return
        val user = intent.getStringExtra("recipient_user_id") ?: return
        val content = intent.getStringExtra("content_id")?.takeIf { runCatching { java.util.UUID.fromString(it) }.isSuccess }
        if (runCatching { java.util.UUID.fromString(id) }.isSuccess) pending.value = Target(id, content, user)
    }

    const val CHANNEL = "community_alerts"

    fun prefs(context: Context) = context.getSharedPreferences("push_session", Context.MODE_PRIVATE)

    fun isFcmAvailable(context: Context): Boolean = runCatching {
        FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
    }.getOrDefault(false)

    fun configured(context: Context): Boolean = true

    fun channel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val existing = nm?.getNotificationChannel(CHANNEL)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL,
                    "Community alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts for new content, events, deadlines, and community announcements"
                    enableLights(true)
                    enableVibration(true)
                }
                nm?.createNotificationChannel(ch)
            }
        }
    }

    fun showNotification(
        context: Context,
        notificationId: String,
        title: String,
        body: String,
        contentId: String? = null,
        userId: String? = null
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return
        }
        channel(context)
        val recipient = userId ?: prefs(context).getString("user_id", "") ?: ""
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("notification_id", notificationId)
            putExtra("content_id", contentId)
            putExtra("recipient_user_id", recipient)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(com.vulnspace.app.R.drawable.ic_notification)
            .setContentTitle(title.ifBlank { "New Community Alert" })
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId.hashCode(), notification)
    }

    fun bind(context: Context, userId: String) {
        prefs(context).edit().putString("user_id", userId).apply()
        channel(context)

        // 1. If FCM is available, register token with Supabase
        if (isFcmAvailable(context)) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "register-push",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<PushRegistrationWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
            )
        }

        // 2. Schedule periodic background sync for alerts (runs every 15 mins)
        val periodicSync = PeriodicWorkRequestBuilder<NotificationSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "sync-alerts",
            ExistingPeriodicWorkPolicy.KEEP,
            periodicSync
        )

        // 3. Run an immediate one-time sync
        val initialSync = OneTimeWorkRequestBuilder<NotificationSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "initial-sync-alerts",
            ExistingWorkPolicy.REPLACE,
            initialSync
        )
    }

    suspend fun unbind(context: Context) {
        pending.value = null
        prefs(context).edit().remove("user_id").apply()
        WorkManager.getInstance(context).cancelUniqueWork("register-push")
        WorkManager.getInstance(context).cancelUniqueWork("sync-alerts")
        NotificationManagerCompat.from(context).cancelAll()
        val token = prefs(context).getString("token", null) ?: return
        try { SupabaseApi.client.postgrest["device_tokens"].delete { filter { eq("fcm_token", token) } } } catch (_: Exception) { }
    }
}

class PushRegistrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            SupabaseApi.client.auth.awaitInitialization()
            val user = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return Result.success()
            val prefs = PushNotifications.prefs(applicationContext)
            if (prefs.getString("user_id", null) != user || !PushNotifications.isFcmAvailable(applicationContext)) return Result.success()
            val token = FirebaseMessaging.getInstance().token.await()
            if (prefs.getString("user_id", null) != user) return Result.success()
            val previous = prefs.getString("token", null)
            SupabaseApi.client.postgrest.rpc("register_device_token", buildJsonObject { put("p_token", token) })
            if (previous != null && previous != token) SupabaseApi.client.postgrest["device_tokens"].delete { filter { eq("fcm_token", previous) } }
            prefs.edit().putString("token", token).apply()
            Result.success()
        } catch (_: Exception) { if (runAttemptCount < 8) Result.retry() else Result.failure() }
    }
}

class NotificationSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            SupabaseApi.client.auth.awaitInitialization()
            val user = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return Result.success()
            val prefs = PushNotifications.prefs(applicationContext)
            val boundUser = prefs.getString("user_id", null) ?: return Result.success()
            if (boundUser != user) return Result.success()

            val lastNotifiedTimestamp = prefs.getString("last_notified_at", null)

            val unreadList = SupabaseApi.client.postgrest["notifications"]
                .select {
                    filter {
                        eq("recipient_user_id", user)
                        exact("read_at", null)
                        if (!lastNotifiedTimestamp.isNullOrBlank()) {
                            gt("created_at", lastNotifiedTimestamp)
                        }
                    }
                    order("created_at", Order.DESCENDING)
                    limit(10)
                }
                .decodeList<AppNotification>()

            var newestTimestamp = lastNotifiedTimestamp
            for (alert in unreadList) {
                PushNotifications.showNotification(
                    context = applicationContext,
                    notificationId = alert.id,
                    title = alert.title.ifBlank { "New Community Alert" },
                    body = alert.body,
                    contentId = alert.contentId,
                    userId = user
                )
                if (newestTimestamp == null || alert.createdAt > newestTimestamp) {
                    newestTimestamp = alert.createdAt
                }
            }

            if (newestTimestamp != null) {
                prefs.edit().putString("last_notified_at", newestTimestamp).apply()
            }

            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
