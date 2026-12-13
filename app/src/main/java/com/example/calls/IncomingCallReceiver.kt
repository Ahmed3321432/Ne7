package com.example.calls

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.IncomingCallActivity

class IncomingCallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val callId = intent.getIntExtra(EXTRA_CALL_ID, DEFAULT_CALL_ID)

        if (intent.action == ACTION_DECLINE_CALL) {
            IncomingCallNotificationHelper.cancelNotification(context, callId)
            return
        }

        val reason = intent.getStringExtra(EXTRA_CALL_REASON).orEmpty()
        CallScheduler(context).markFired(callId)
        IncomingCallNotificationHelper.showIncomingCallNotification(context, callId, reason)

        try {
            val activityIntent = IncomingCallActivity.createIntent(context, callId, reason).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(activityIntent)
        } catch (_: Exception) {
            // Full-screen intent on the posted notification handles locked/background launch.
        }
    }

    companion object {
        const val ACTION_TRIGGER_CALL = "com.example.ACTION_TRIGGER_SCHEDULED_CALL"
        const val ACTION_DECLINE_CALL = "com.example.ACTION_DECLINE_SCHEDULED_CALL"
        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_CALL_REASON = "extra_call_reason"
        const val DEFAULT_CALL_ID = 9001
    }
}
