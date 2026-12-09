package com.arpit.airajarvis

import android.content.Context
import org.json.JSONObject
import java.util.Calendar

object ActiveScheduleManager {
    private const val PREF = "aira_active_schedule"

    fun isShutdownScheduleEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("shutdown_enabled", false)

    fun getShutdownStartHour(ctx: Context): Int =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt("shutdown_start_hr", 8)

    fun getShutdownEndHour(ctx: Context): Int =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt("shutdown_end_hr", 14)

    fun isLockScreenFullResponseEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("lock_full_response", true)

    fun isInShutdownWindow(ctx: Context): Boolean {
        if (!isShutdownScheduleEnabled(ctx)) return false
        val start = getShutdownStartHour(ctx)
        val end = getShutdownEndHour(ctx)
        if (start == end) return false
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (start < end) {
            hr in start until end
        } else {
            hr >= start || hr < end
        }
    }

    fun shouldAllowLockScreenResponse(ctx: Context): Boolean {
        if (PrivacyPrefs.isGhostModeActive(ctx)) return false
        if (isInShutdownWindow(ctx)) return false
        return isLockScreenFullResponseEnabled(ctx)
    }

    fun getScheduleJson(ctx: Context): String {
        return JSONObject().apply {
            put("shutdownEnabled", isShutdownScheduleEnabled(ctx))
            put("shutdownStartHour", getShutdownStartHour(ctx))
            put("shutdownEndHour", getShutdownEndHour(ctx))
            put("lockScreenFullResponse", isLockScreenFullResponseEnabled(ctx))
            put("currentlyInShutdown", isInShutdownWindow(ctx))
        }.toString()
    }

    fun saveScheduleJson(ctx: Context, jsonStr: String) {
        try {
            val o = JSONObject(jsonStr)
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean("shutdown_enabled", o.optBoolean("shutdownEnabled", false))
                .putInt("shutdown_start_hr", o.optInt("shutdownStartHour", 8).coerceIn(0, 23))
                .putInt("shutdown_end_hr", o.optInt("shutdownEndHour", 14).coerceIn(0, 23))
                .putBoolean("lock_full_response", o.optBoolean("lockScreenFullResponse", true))
                .apply()
        } catch (_: Exception) {}
    }
}
