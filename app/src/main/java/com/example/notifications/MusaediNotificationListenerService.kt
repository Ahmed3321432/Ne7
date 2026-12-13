package com.example.notifications

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat

private const val MAX_NOTIFICATIONS = 40

data class CapturedNotification(
    val appName: String,
    val title: String,
    val text: String,
    val timeMillis: Long
)

object NotificationMemoryBuffer {
    private val items = ArrayDeque<CapturedNotification>()
    private val seenKeys = HashSet<String>()

    fun add(entry: CapturedNotification, dedupeKey: String? = null) {
        synchronized(this) {
            if (dedupeKey != null && !seenKeys.add(dedupeKey)) {
                return
            }
            items.addLast(entry)
            while (items.size > MAX_NOTIFICATIONS) {
                items.removeFirst()
            }
            if (seenKeys.size > MAX_NOTIFICATIONS * 3) {
                seenKeys.clear()
            }
        }
    }

    fun list(): List<CapturedNotification> = synchronized(this) {
        items.toList()
    }

    fun isAccessEnabled(context: Context): Boolean {
        return try {
            NotificationManagerCompat
                .getEnabledListenerPackages(context.applicationContext)
                .contains(context.packageName)
        } catch (_: Exception) {
            false
        }
    }
}

class MusaediNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            activeNotifications?.forEach { sbn ->
                recordNotification(sbn)
            }
        } catch (_: Exception) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        recordNotification(sbn)
    }

    private fun recordNotification(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val notif = sbn.notification ?: return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
        val plainText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val body = bigText.ifBlank { plainText }

        if (title.isEmpty() && body.isEmpty()) return

        val appName = try {
            val appInfo = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            sbn.packageName
        }

        val timeMillis = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val dedupeKey = "${sbn.packageName}|$timeMillis|$title|$body"
        NotificationMemoryBuffer.add(
            entry = CapturedNotification(
                appName = appName,
                title = title,
                text = body,
                timeMillis = timeMillis
            ),
            dedupeKey = dedupeKey
        )
    }
}
