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

object TaskDelegationManager {
    private const val PREF = "aira_delegated_tasks"
    private const val KEY_TASKS = "tasks_json"
    private const val KEY_PENDING = "pending_confirm_json"

    // Step 1: Stage plan and return spoken confirmation prompt (NEVER schedule without explicit user Yes!)
    fun stageCallTask(ctx: Context, recipient: String, phone: String, triggerAtMs: Long, message: String): String {
        val id = System.currentTimeMillis()
        val obj = JSONObject().apply {
            put("id", id)
            put("recipient", recipient.trim())
            put("phone", phone.trim())
            put("triggerAtMs", triggerAtMs)
            put("message", message.trim())
            put("status", "awaiting_confirm")
            put("retries", 0)
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_PENDING, obj.toString()).apply()
        val tStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(triggerAtMs))
        return "$recipient ko $tStr call karke bolungi: '$message'. Theek hai? (Haan ya Cancel bolo)"
    }

    // Step 2: Confirm staged task and set exact alarm (fires 30s warning first!)
    fun confirmStagedTask(ctx: Context): String {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_PENDING, "") ?: ""
        if (raw.isBlank()) return "Koi pending delegated task nahi hai."
        val obj = JSONObject(raw)
        obj.put("status", "scheduled")
        sp.edit().remove(KEY_PENDING).apply()

        val arr = loadTasksArray(ctx)
        arr.put(obj)
        saveTasksArray(ctx, arr)

        scheduleAlarm(ctx, obj, isWarning = true)
        val tStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(obj.optLong("triggerAtMs")))
        return "Done! ${obj.optString("recipient")} ke liye $tStr call scheduled hai (30s pehle Cancel button aayega)."
    }

    fun cancelTaskByRecipientOrId(ctx: Context, query: String): String {
        val q = query.lowercase().trim()
        val arr = loadTasksArray(ctx)
        val kept = JSONArray()
        var cancelledName = ""
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return "Alarm service unavailable"

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id")
            val rec = o.optString("recipient", "")
            val status = o.optString("status", "")
            if (status == "scheduled" && (q == id.toString() || rec.lowercase().contains(q) || q.contains(rec.lowercase()))) {
                o.put("status", "cancelled")
                cancelledName = rec
                val pi = buildPendingIntent(ctx, id, isWarning = true, isRetry = false)
                am.cancel(pi)
                val piExec = buildPendingIntent(ctx, id, isWarning = false, isRetry = false)
                am.cancel(piExec)
            }
            kept.put(o)
        }
        saveTasksArray(ctx, kept)
        return if (cancelledName.isNotEmpty()) "$cancelledName wala scheduled call cancel kar diya." else "Is naam ka koi active scheduled call nahi mila."
    }

    fun listTasksJson(ctx: Context): String = loadTasksArray(ctx).toString()

    fun getTaskById(ctx: Context, id: Long): JSONObject? {
        val arr = loadTasksArray(ctx)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optLong("id") == id) return o
        }
        return null
    }

    fun updateTaskStatus(ctx: Context, id: Long, status: String, note: String = "") {
        val arr = loadTasksArray(ctx)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optLong("id") == id) {
                o.put("status", status)
                if (note.isNotBlank()) o.put("outcomeNote", note)
                break
            }
        }
        saveTasksArray(ctx, arr)
    }

    fun scheduleAlarm(ctx: Context, task: JSONObject, isWarning: Boolean, isRetry: Boolean = false) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return "Alarm service unavailable"
        val id = task.optLong("id")
        val targetMs = if (isRetry) System.currentTimeMillis() + 5 * 60_000L
                       else if (isWarning) (task.optLong("triggerAtMs") - 30_000L).coerceAtLeast(System.currentTimeMillis() + 3_000L)
                       else System.currentTimeMillis() + 30_000L
        val pi = buildPendingIntent(ctx, id, isWarning, isRetry)
        val exactOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
        try {
            if (exactOk) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, targetMs, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, targetMs, pi)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, targetMs, pi)
        }
    }

    private fun buildPendingIntent(ctx: Context, id: Long, isWarning: Boolean, isRetry: Boolean): PendingIntent {
        val i = Intent(ctx, DelegatedCallReceiver::class.java).apply {
            action = when {
                isWarning -> DelegatedCallReceiver.ACTION_WARN_30S
                isRetry -> DelegatedCallReceiver.ACTION_RETRY_CALL
                else -> DelegatedCallReceiver.ACTION_EXECUTE_CALL
            }
            putExtra("task_id", id)
        }
        val req = ((id % 30000L).toInt() * 3) + (if (isWarning) 1 else if (isRetry) 2 else 0)
        return PendingIntent.getBroadcast(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun loadTasksArray(ctx: Context): JSONArray {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_TASKS, "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveTasksArray(ctx: Context, arr: JSONArray) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_TASKS, arr.toString()).apply()
    }
}
