package com.example.calls

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

private const val SCHEDULER_PREFS = "musaedi_scheduled_calls"
private const val KEY_CALLS = "calls"
private const val KEY_NEXT_ID = "next_id"

data class ScheduledCall(
    val id: Int,
    val triggerAtMillis: Long,
    val reason: String
)

class CallScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(SCHEDULER_PREFS, Context.MODE_PRIVATE)
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun schedule(delayMinutes: Int, reason: String = ""): ScheduledCall {
        val safeMinutes = delayMinutes.coerceAtLeast(1)
        val triggerAtMillis = System.currentTimeMillis() + safeMinutes * 60_000L
        return scheduleAt(triggerAtMillis = triggerAtMillis, reason = reason)
    }

    fun scheduleAt(triggerAtMillis: Long, reason: String = ""): ScheduledCall = synchronized(LOCK) {
        clearExpiredInternal()
        val safeTrigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val cleanReason = reason.trim()
        val id = nextCallId()

        val entry = ScheduledCall(
            id = id,
            triggerAtMillis = safeTrigger,
            reason = cleanReason
        )
        val current = readInternal().toMutableList()
        current.add(entry)
        writeInternal(current)

        val pendingIntent = createReceiverPendingIntent(
            id = id,
            reason = cleanReason,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        if (canExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    safeTrigger,
                    pendingIntent
                )
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    safeTrigger,
                    pendingIntent
                )
            }
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                safeTrigger,
                pendingIntent
            )
        }

        entry
    }

    fun list(): List<ScheduledCall> = synchronized(LOCK) {
        clearExpiredInternal()
        readInternal().sortedBy { it.triggerAtMillis }
    }

    fun cancel(id: Int) = synchronized(LOCK) {
        val pendingIntent = createReceiverPendingIntent(
            id = id,
            reason = "",
            flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        } else {
            val fallbackPi = createReceiverPendingIntent(
                id = id,
                reason = "",
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(fallbackPi)
            fallbackPi.cancel()
        }

        val remaining = readInternal().filterNot { it.id == id }
        writeInternal(remaining)
    }

    fun clearExpired() = synchronized(LOCK) {
        clearExpiredInternal()
    }

    fun markFired(id: Int) = synchronized(LOCK) {
        val remaining = readInternal().filterNot { it.id == id }
        writeInternal(remaining)
    }

    private fun clearExpiredInternal() {
        val now = System.currentTimeMillis()
        val current = readInternal()
        val active = current.filter { it.triggerAtMillis > now }
        if (active.size != current.size) {
            writeInternal(active)
        }
    }

    private fun createReceiverPendingIntent(
        id: Int,
        reason: String,
        flags: Int
    ): PendingIntent {
        val intent = Intent(appContext, IncomingCallReceiver::class.java).apply {
            action = IncomingCallReceiver.ACTION_TRIGGER_CALL
            putExtra(IncomingCallReceiver.EXTRA_CALL_ID, id)
            putExtra(IncomingCallReceiver.EXTRA_CALL_REASON, reason)
        }
        return PendingIntent.getBroadcast(appContext, id, intent, flags)
    }

    private fun nextCallId(): Int {
        val next = prefs.getInt(KEY_NEXT_ID, 1001)
        val wrapped = if (next >= 1_000_000) 1001 else next + 1
        prefs.edit().putInt(KEY_NEXT_ID, wrapped).commit()
        return next
    }

    private fun readInternal(): List<ScheduledCall> {
        val raw = prefs.getString(KEY_CALLS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val result = ArrayList<ScheduledCall>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optInt("id", -1)
                val triggerAt = obj.optLong("triggerAtMillis", 0L)
                val reason = obj.optString("reason", "")
                if (id >= 0 && triggerAt > 0L) {
                    result.add(ScheduledCall(id = id, triggerAtMillis = triggerAt, reason = reason))
                }
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeInternal(items: List<ScheduledCall>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("triggerAtMillis", item.triggerAtMillis)
                    .put("reason", item.reason)
            )
        }
        prefs.edit().putString(KEY_CALLS, arr.toString()).commit()
    }

    companion object {
        private val LOCK = Any()

        fun schedule(context: Context, delayMinutes: Int, reason: String = ""): ScheduledCall =
            CallScheduler(context).schedule(delayMinutes, reason)
    }
}
