package com.example.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.IncomingCallActivity
import com.example.MainActivity
import com.example.R

object IncomingCallNotificationHelper {

    const val CHANNEL_ID = "musaedi_incoming_calls"
    private val VIBRATION_PATTERN = longArrayOf(0L, 600L, 400L, 600L, 400L)

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.incoming_call_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(ringtoneUri, audioAttributes)
            enableVibration(true)
            vibrationPattern = VIBRATION_PATTERN
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    fun showIncomingCallNotification(context: Context, callId: Int, reason: String) {
        ensureChannel(context)

        val incomingIntent = IncomingCallActivity.createIntent(context, callId, reason)
        val activityPendingIntent = PendingIntent.getActivity(
            context,
            callId,
            incomingIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_START_INCOMING_CALL, true)
            putExtra(MainActivity.EXTRA_INCOMING_CALL_ID, callId)
            putExtra(MainActivity.EXTRA_INCOMING_CALL_REASON, reason)
        }
        val answerPendingIntent = PendingIntent.getActivity(
            context,
            callId + 100_000,
            answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declineIntent = Intent(context, IncomingCallReceiver::class.java).apply {
            action = IncomingCallReceiver.ACTION_DECLINE_CALL
            putExtra(IncomingCallReceiver.EXTRA_CALL_ID, callId)
        }
        val declinePendingIntent = PendingIntent.getBroadcast(
            context,
            callId + 200_000,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val contentText = reason.ifBlank { context.getString(R.string.scheduled_call_default_reason) }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_face_notification)
            .setContentTitle(context.getString(R.string.incoming_call_title))
            .setContentText(contentText)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(true)
            .setSound(ringtoneUri)
            .setVibrate(VIBRATION_PATTERN)
            .setFullScreenIntent(activityPendingIntent, true)
            .setContentIntent(activityPendingIntent)
            .addAction(
                0,
                context.getString(R.string.incoming_call_answer),
                answerPendingIntent
            )
            .addAction(
                0,
                context.getString(R.string.incoming_call_decline),
                declinePendingIntent
            )
            .build()
            .apply {
                flags = flags or Notification.FLAG_INSISTENT
            }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(callId, notification)
    }

    fun cancelNotification(context: Context, callId: Int) {
        if (callId < 0) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(callId)
    }
}
