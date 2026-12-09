package com.arpit.airajarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

object StudentPackManager {
    private const val PREF = "aira_pack_student"
    private const val KEY_SYLLABUS = "syllabus_json"
    private const val KEY_MOCKS = "mocks_json"
    private const val KEY_HINTS_FIRST = "hints_first_mode"

    fun isEnabled(ctx: Context): Boolean = FeatureFlags.isEnabled(ctx, "pack_student")

    fun setHintsFirstMode(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_HINTS_FIRST, on).apply()
    }

    fun isHintsFirstMode(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_HINTS_FIRST, true)

    fun upsertChapter(ctx: Context, subject: String, chapter: String, status: String): String {
        if (!isEnabled(ctx)) return """{"enabled":false}"""
        val cleanStatus = if (status in listOf("todo", "in_progress", "done", "backlog")) status else "todo"
        val arr = loadArray(ctx, KEY_SYLLABUS)
        val now = System.currentTimeMillis()
        var found = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("subject").equals(subject, true) && o.optString("chapter").equals(chapter, true)) {
                o.put("status", cleanStatus)
                o.put("updatedAt", now)
                if (cleanStatus == "done" && o.optLong("doneAt", 0L) == 0L) o.put("doneAt", now)
                found = true
                break
            }
        }
        if (!found) {
            arr.put(JSONObject().apply {
                put("subject", subject.trim())
                put("chapter", chapter.trim())
                put("status", cleanStatus)
                put("updatedAt", now)
                put("doneAt", if (cleanStatus == "done") now else 0L)
            })
        }
        saveArray(ctx, KEY_SYLLABUS, arr)
        return arr.toString()
    }

    // 1-3-7-21 day spaced revision queue
    fun getDueRevisionsJson(ctx: Context): String {
        if (!isEnabled(ctx)) return "[]"
        val arr = loadArray(ctx, KEY_SYLLABUS)
        val due = JSONArray()
        val now = System.currentTimeMillis()
        val intervals = listOf(1L, 3L, 7L, 21L)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val doneAt = o.optLong("doneAt", 0L)
            if (o.optString("status") == "done" && doneAt > 0L) {
                val days = (now - doneAt) / 86_400_000L
                if (days in intervals) {
                    due.put(JSONObject().apply {
                        put("subject", o.optString("subject"))
                        put("chapter", o.optString("chapter"))
                        put("intervalDay", days)
                    })
                }
            }
        }
        return due.toString()
    }

    fun logMockTest(ctx: Context, title: String, score: Double, maxScore: Double, accuracyPct: Int, errorType: String): String {
        if (!isEnabled(ctx)) return """{"enabled":false}"""
        val arr = loadArray(ctx, KEY_MOCKS)
        arr.put(JSONObject().apply {
            put("ts", System.currentTimeMillis())
            put("title", title.trim())
            put("score", score)
            put("maxScore", maxScore)
            put("accuracyPct", accuracyPct.coerceIn(0, 100))
            put("errorType", errorType.trim())
        })
        saveArray(ctx, KEY_MOCKS, arr)
        return arr.toString()
    }

    fun getDashboardJson(ctx: Context, examDateIso: String): String {
        if (!isEnabled(ctx)) return JSONObject().put("enabled", false).toString()
        val daysLeft = try {
            if (examDateIso.isBlank()) -1L else {
                val target = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(examDateIso)?.time ?: 0L
                ((target - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0L)
            }
        } catch (_: Exception) { -1L }

        return JSONObject().apply {
            put("enabled", true)
            put("hintsFirstMode", isHintsFirstMode(ctx))
            put("daysLeft", daysLeft)
            put("syllabus", loadArray(ctx, KEY_SYLLABUS))
            put("dueRevisions", JSONArray(getDueRevisionsJson(ctx)))
            put("mocks", loadArray(ctx, KEY_MOCKS))
        }.toString()
    }

    private fun loadArray(ctx: Context, key: String): JSONArray {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(key, "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveArray(ctx: Context, key: String, arr: JSONArray) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(key, arr.toString()).apply()
    }
}
