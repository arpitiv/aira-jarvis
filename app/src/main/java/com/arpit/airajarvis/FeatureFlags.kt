package com.arpit.airajarvis

import android.content.Context
import org.json.JSONObject

object FeatureFlags {
    private const val PREF = "aira_feature_flags"
    private val DEFAULTS = mapOf(
        "wake_word" to false,
        "wake_boot_restore" to false,
        "oracle" to true,
        "life_map" to false,
        "parallel_world" to true,
        "overlay" to true,
        "accessibility_pilot" to true,
        "proactive_checkin" to false,
        "pack_student" to false,
        "decision_engine" to true,
        "focus_lock" to false,
        "health_guardian" to true,
        "screen_awareness" to false,
        "auto_listen_on_open" to true
    )

    fun isEnabled(ctx: Context, key: String): Boolean {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (CrashGuard.isSafeMode(ctx) && key in listOf("wake_word", "overlay", "accessibility_pilot", "proactive_checkin", "decision_engine", "focus_lock")) {
            return false
        }
        return sp.getBoolean(key, DEFAULTS[key] ?: false)
    }

    fun setEnabled(ctx: Context, key: String, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(key, on).apply()
        if (on && CrashGuard.isSafeMode(ctx)) CrashGuard.clearSafeMode(ctx)
    }

    // Wake power preset: "off" | "screen_on_only" | "always_low_power"
    fun getWakePreset(ctx: Context): String {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("wake_preset", "off") ?: "off"
    }

    fun setWakePreset(ctx: Context, preset: String) {
        val clean = if (preset in listOf("off", "screen_on_only", "always_low_power")) preset else "off"
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("wake_preset", clean).apply()
        setEnabled(ctx, "wake_word", clean != "off")
    }

    fun toJson(ctx: Context): String {
        val obj = JSONObject()
        for (k in DEFAULTS.keys) obj.put(k, isEnabled(ctx, k))
        obj.put("wake_preset", getWakePreset(ctx))
        return obj.toString()
    }
}
