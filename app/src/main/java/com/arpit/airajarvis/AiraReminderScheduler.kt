package com.arpit.airajarvis

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AiraReminderScheduler {
    private const val PREF = "aira_reminders_pref"
    private const val KEY_LIST = "scheduled_list"

    fun scheduleInMinutes(ctx: Context, minutes: Int, label: String): String {
        val safeMins = minutes.coerceIn(1, 1440)
        val triggerAt = System.currentTimeMillis() + safeMins * 60_000L
        return scheduleAtMillis(ctx, triggerAt, label.ifBlank { "AIRA Reminder" })
    }

    fun scheduleAtMillis(ctx: Context, triggerAtMs: Long, label: String): String {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return "Alarm service unavailable"
        val reqCode = ((triggerAtMs / 1000L) % 100000L).toInt().coerceAtLeast(100)
        val intent = Intent(ctx, AiraReminderReceiver::class.java).apply {
            putExtra("reminder_text", label)
            putExtra("reminder_ts", triggerAtMs)
        }
        val pi = PendingIntent.getBroadcast(
            ctx, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val exactOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else true

        try {
            if (exactOk) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }

        saveRecord(ctx, triggerAtMs, label)
        AiraWidgetProvider.refreshAll(ctx)
        val tStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(triggerAtMs))
        return "⏰ Reminder set for $tStr: $label"
    }

    private fun saveRecord(ctx: Context, ts: Long, label: String) {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_LIST, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val now = System.currentTimeMillis()
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optLong("ts", 0L) > now) kept.put(o)
        }
        kept.put(JSONObject().put("ts", ts).put("label", label))
        sp.edit().putString(KEY_LIST, kept.toString()).apply()
    }

    fun getNextReminderSummary(ctx: Context): String {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_LIST, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val now = System.currentTimeMillis()
        var bestTs = Long.MAX_VALUE
        var bestLabel = ""
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ts = o.optLong("ts", 0L)
            if (ts > now && ts < bestTs) {
                bestTs = ts
                bestLabel = o.optString("label", "Reminder")
            }
        }
        if (bestTs < Long.MAX_VALUE) {
            val tStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(bestTs))
            return "⏰ $tStr · $bestLabel"
        }
        // Fallback to Android system next alarm clock
        return try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return "No upcoming reminders"
            val next = am.nextAlarmClock
            if (next != null && next.triggerTime > now) {
                val tStr = SimpleDateFormat("EEE hh:mm a", Locale.getDefault()).format(Date(next.triggerTime))
                "⏰ Next Alarm: $tStr"
            } else {
                "⏰ No upcoming alarm or reminder"
            }
        } catch (_: Exception) {
            "⏰ No upcoming alarm or reminder"
        }
    }
}
