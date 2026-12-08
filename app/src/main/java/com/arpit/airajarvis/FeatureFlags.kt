package com.arpit.airajarvis

import android.content.Context
import org.json.JSONObject

object FeatureFlags {
    private const val PREF = "aira_feature_flags"
    private val DEFAULTS = mapOf(
        "wake_word" to true,
        "oracle" to true,
        "life_map" to true,
        "parallel_world" to true,
        "overlay" to true,
        "accessibility_pilot" to false
    )

    fun isEnabled(ctx: Context, key: String): Boolean {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (CrashGuard.isSafeMode(ctx) && key in listOf("wake_word", "overlay", "accessibility_pilot")) {
            return false
        }
        return sp.getBoolean(key, DEFAULTS[key] ?: true)
    }

    fun setEnabled(ctx: Context, key: String, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(key, on).apply()
        if (on && CrashGuard.isSafeMode(ctx)) CrashGuard.clearSafeMode(ctx)
    }

    fun toJson(ctx: Context): String {
        val obj = JSONObject()
        for (k in DEFAULTS.keys) obj.put(k, isEnabled(ctx, k))
        return obj.toString()
    }
}
