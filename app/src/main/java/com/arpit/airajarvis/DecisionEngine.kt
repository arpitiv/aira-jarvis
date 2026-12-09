package com.arpit.airajarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object DecisionEngine {
    private const val PREF = "aira_decision_engine"
    private const val KEY_LADDER = "trust_ladder_json"
    private const val KEY_LOG = "decision_log_json"
    private const val KEY_SNOOZE_UNTIL = "snooze_until_ms"
    private const val KEY_DAILY_COUNT = "daily_nudge_count"
    private const val KEY_DAILY_DAY = "daily_nudge_day"
    private const val KEY_DAILY_CAP = "daily_nudge_cap"

    // Safety Tier: NEVER list (cannot ever be promoted or executed autonomously)
    private val NEVER_ACTIONS = setOf(
        "payment", "upi", "banking", "password", "delete_all_data", "install_app", "message_unconfirmed"
    )

    // Starter behaviours (individually toggleable)
    val STARTER_BEHAVIOURS = listOf(
        "study_block_dnd",
        "bedtime_wind_down",
        "reels_nudge_focus_lock",
        "break_reminder",
        "morning_brief",
        "low_battery_saver",
        "weekly_voice_review"
    )

    fun snoozeForMinutes(ctx: Context, mins: Int): String {
        val until = System.currentTimeMillis() + mins * 60_000L
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putLong(KEY_SNOOZE_UNTIL, until).apply()
        return "Theek hai, $mins minute tak koi proactive nudge nahi bhejungi."
    }

    fun isSnoozed(ctx: Context): Boolean {
        return System.currentTimeMillis() < ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(KEY_SNOOZE_UNTIL, 0L)
    }

    fun getDailyCap(ctx: Context): Int = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY_DAILY_CAP, 5)
    fun setDailyCap(ctx: Context, cap: Int) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putInt(KEY_DAILY_CAP, cap.coerceIn(1, 15)).apply()
    }

    private fun getTodayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun getTodayCount(ctx: Context): Int {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (sp.getString(KEY_DAILY_DAY, "") != getTodayKey()) return 0
        return sp.getInt(KEY_DAILY_COUNT, 0)
    }

    private fun incrementTodayCount(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val day = getTodayKey()
        val cur = if (sp.getString(KEY_DAILY_DAY, "") == day) sp.getInt(KEY_DAILY_COUNT, 0) else 0
        sp.edit().putString(KEY_DAILY_DAY, day).putInt(KEY_DAILY_COUNT, cur + 1).apply()
    }

    fun isBehaviourEnabled(ctx: Context, actionKey: String): Boolean {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("beh_$actionKey", true)
    }

    fun setBehaviourEnabled(ctx: Context, actionKey: String, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("beh_$actionKey", on).apply()
    }


    fun getHomeSuggestion(ctx: Context): String {
        if (!FeatureFlags.isEnabled(ctx, "decision_engine") || PrivacyPrefs.isGhostModeActive(ctx) || isSnoozed(ctx)) return ""
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val focusOn = FeatureFlags.isEnabled(ctx, "focus_lock")
        return when {
            hour in 17..20 && !focusOn -> "Evening focus ka time hai — Focus Lock on karun?"
            hour in 6..10 -> "Morning focus slot active hai — aaj ka target set karein?"
            hour >= 22 || hour < 5 -> "Late night ho rahi hai — rest aur neend ka dhyan rakho"
            else -> ""
        }
    }

    // Score candidate action (0..100) and check Trust Ladder + caps + quiet hours
    fun evaluateCandidateJson(ctx: Context, actionKey: String, goalAlignment: Int, interruptionCost: Int, kyun: String): String {
        val out = JSONObject().apply {
            put("actionKey", actionKey)
            put("kyun", kyun)
        }
        if (actionKey in NEVER_ACTIONS) {
            return out.put("decision", "BLOCKED_NEVER").put("score", 0).toString()
        }
        if (!FeatureFlags.isEnabled(ctx, "decision_engine") || PrivacyPrefs.isGhostModeActive(ctx) || isSnoozed(ctx)) {
            return out.put("decision", "PAUSED").put("score", 0).toString()
        }
        if (!isBehaviourEnabled(ctx, actionKey)) {
            return out.put("decision", "DISABLED").put("score", 0).toString()
        }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour >= 23 || hour < 7) {
            return out.put("decision", "QUIET_HOURS").put("score", 0).toString()
        }
        if (getTodayCount(ctx) >= getDailyCap(ctx)) {
            return out.put("decision", "DAILY_CAP_REACHED").put("score", 0).toString()
        }

        val ladder = loadLadder(ctx)
        val entry = ladder.optJSONObject(actionKey) ?: JSONObject().apply {
            put("level", "ask_first")
            put("approvals", 0)
            put("rejections", 0)
            put("undos", 0)
            put("promoteOffered", false)
        }
        val approvals = entry.optInt("approvals", 0)
        val rejections = entry.optInt("rejections", 0)
        val acceptRate = if (approvals + rejections == 0) 60 else (approvals * 100) / (approvals + rejections)
        val score = ((goalAlignment * 0.45) + (acceptRate * 0.35) - (interruptionCost * 0.25)).toInt().coerceIn(0, 100)
        val level = entry.optString("level", "ask_first")

        val decision = when {
            score < 45 -> "SKIP_LOW_SCORE"
            level == "auto" -> "AUTO_ACT"
            else -> "ASK_FIRST"
        }

        if (decision == "AUTO_ACT" || decision == "ASK_FIRST") {
            incrementTodayCount(ctx)
            appendLog(ctx, actionKey, decision, score, kyun)
        }
        return out.put("decision", decision).put("score", score).put("level", level).toString()
    }

    // Trust Ladder: 5 approvals without undo -> offer promotion to Auto; 1 undo or 2 rejections -> demote to Ask-first
    fun recordOutcomeJson(ctx: Context, actionKey: String, outcome: String): String {
        val ladder = loadLadder(ctx)
        val entry = ladder.optJSONObject(actionKey) ?: JSONObject().apply {
            put("level", "ask_first")
            put("approvals", 0)
            put("rejections", 0)
            put("undos", 0)
            put("promoteOffered", false)
        }
        var offerPromote = false
        var demoted = false
        when (outcome.lowercase()) {
            "approved" -> {
                val a = entry.optInt("approvals", 0) + 1
                entry.put("approvals", a)
                if (entry.optString("level") == "ask_first" && a >= 5 && entry.optInt("undos", 0) == 0 && !entry.optBoolean("promoteOffered", false)) {
                    entry.put("promoteOffered", true)
                    offerPromote = true
                }
            }
            "rejected" -> {
                val r = entry.optInt("rejections", 0) + 1
                entry.put("rejections", r)
                if (r >= 2 && entry.optString("level") == "auto") {
                    entry.put("level", "ask_first")
                    demoted = true
                }
            }
            "undone" -> {
                entry.put("undos", entry.optInt("undos", 0) + 1)
                if (entry.optString("level") == "auto") {
                    entry.put("level", "ask_first")
                    demoted = true
                }
            }
            "promote_auto" -> {
                if (actionKey !in NEVER_ACTIONS) entry.put("level", "auto")
            }
        }
        ladder.put(actionKey, entry)
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_LADDER, ladder.toString()).apply()
        return JSONObject().apply {
            put("actionKey", actionKey)
            put("level", entry.optString("level"))
            put("offerPromoteToAuto", offerPromote)
            put("demoted", demoted)
        }.toString()
    }

    fun getAutonomyStateJson(ctx: Context): String {
        val beh = JSONObject()
        for (b in STARTER_BEHAVIOURS) beh.put(b, isBehaviourEnabled(ctx, b))
        return JSONObject().apply {
            put("enabled", FeatureFlags.isEnabled(ctx, "decision_engine"))
            put("snoozed", isSnoozed(ctx))
            put("dailyUsed", getTodayCount(ctx))
            put("dailyCap", getDailyCap(ctx))
            put("behaviours", beh)
            put("ladder", loadLadder(ctx))
            put("log", loadLog(ctx))
        }.toString()
    }

    private fun loadLadder(ctx: Context): JSONObject {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_LADDER, "{}") ?: "{}"
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    }

    private fun loadLog(ctx: Context): JSONArray {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_LOG, "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun appendLog(ctx: Context, actionKey: String, decision: String, score: Int, kyun: String) {
        val arr = loadLog(ctx)
        val next = JSONArray()
        next.put(JSONObject().apply {
            put("ts", System.currentTimeMillis())
            put("actionKey", actionKey)
            put("decision", decision)
            put("score", score)
            put("kyun", kyun)
        })
        for (i in 0 until minOf(arr.length(), 29)) next.put(arr.get(i))
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_LOG, next.toString()).apply()
    }
}
