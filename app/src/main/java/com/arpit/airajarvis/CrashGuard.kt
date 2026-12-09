package com.arpit.airajarvis

import android.content.Context
import android.util.Log
import org.json.JSONArray

object CrashGuard {
    private const val PREF = "aira_crash_guard"
    private const val TAG = "AIRA_ERR"
    private const val WINDOW_MS = 5 * 60 * 1000L

    fun install(ctx: Context) {
        val appCtx = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                recordError(appCtx, "CRASH: ${e.javaClass.simpleName}: ${e.message}")
                val sp = appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val lastTs = sp.getLong("last_crash_ts", 0L)
                val count = if (now - lastTs <= WINDOW_MS) sp.getInt("crash_count", 0) + 1 else 1
                sp.edit()
                    .putLong("last_crash_ts", now)
                    .putInt("crash_count", count)
                    .putBoolean("safe_mode", count >= 2)
                    .commit()
            } catch (_: Exception) {}
            prev?.uncaughtException(t, e)
        }
    }

    fun recordError(ctx: Context, msg: String) {
        Log.e(TAG, msg)
        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val arr = JSONArray(sp.getString("err_logs", "[]") ?: "[]")
            val next = JSONArray()
            next.put("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())} · ${msg.take(140)}")
            for (i in 0 until minOf(arr.length(), 14)) next.put(arr.getString(i))
            sp.edit().putString("err_logs", next.toString()).apply()
        } catch (_: Exception) {}
    }

    fun isSafeMode(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("safe_mode", false)

    fun forceSafeMode(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("safe_mode", true).apply()
    }

    fun clearSafeMode(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("safe_mode", false)
            .putInt("crash_count", 0)
            .apply()
    }

    fun getRecentErrorsJson(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("err_logs", "[]") ?: "[]"
}
