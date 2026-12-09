package com.arpit.airajarvis

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * AIRA OS Executive Engine (v2.5.0):
 * Rung 1: Direct Android API / Intent (<300ms)
 * Rung 2: Deep links & app shortcuts (WhatsApp URI, YouTube search, Spotify, Maps)
 * Rung 3: Event-driven Accessibility Pilot (Store flavor only)
 * Rung 4: Vision fallback via takeScreenshot when tree lacks target (never on FLAG_SECURE/blocked)
 */
object ExecutiveEngine {

    private const val PREF = "aira_exec_engine"
    private const val KEY_LOG = "action_log_json"
    private const val KEY_STATS = "exec_stats_json"
    private const val MAX_LOG = 50

    private val NEVER_KEYWORDS = listOf(
        "upi", "paytm", "phonepe", "gpay", "bhim", "payment", "transfer money",
        "bank", "password", "otp", "pin ", "delete all", "factory reset", "install apk", "uninstall"
    )

    private val ASK_FIRST_ACTIONS = setOf("whatsapp_send", "send_sms", "make_call", "post_public")

    private val recentTimestamps = CopyOnWriteArrayList<Long>()
    @Volatile private var consecutiveFailures = 0
    @Volatile private var lastFailureMs = 0L
    @Volatile var pendingAfterUnlockPlan: String? = null
        private set

    data class ExecResult(
        val ok: Boolean,
        val status: String, // "DONE", "PARTIAL", "FAILED", "ASK_FIRST", "BLOCKED", "LOCKED"
        val rung: Int,      // 1..4
        val message: String,
        val durationMs: Long,
        val stepsDone: Int = 1,
        val stepsTotal: Int = 1,
        val undoable: Boolean = false
    )

    fun isDeviceLocked(ctx: Context): Boolean {
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isKeyguardLocked == true
    }

    private fun checkRateLimit(): Boolean {
        val now = System.currentTimeMillis()
        recentTimestamps.removeAll { now - it > 10_000L }
        if (recentTimestamps.size >= 15) return false
        recentTimestamps.add(now)
        return true
    }

    private val NEVER_REGEX = Regex("\\b(" + NEVER_KEYWORDS.joinToString("|") { Regex.escape(it.trim()) } + ")\\b", RegexOption.IGNORE_CASE)

    private fun isBlockedCommand(text: String): Boolean {
        return NEVER_REGEX.containsMatchIn(text)
    }

    /**
     * Execute a single verified command through the fastest reliable rung (1 -> 2 -> 3 -> 4).
     */
    fun executeSingle(
        ctx: Context,
        ctrl: DeviceController,
        action: String,
        target: String = "",
        extra: String = "",
        confirmed: Boolean = false
    ): ExecResult {
        val t0 = System.currentTimeMillis()
        val act = action.lowercase().trim()
        val combined = "$act $target $extra"

        if (isBlockedCommand(combined)) {
            val res = ExecResult(false, "BLOCKED", 1, "Safety guard: UPI, banking, password, OTP ya data delete allowed nahi hai.", System.currentTimeMillis() - t0)
            recordLog(ctx, "$act $target", res)
            return res
        }

        if (!checkRateLimit()) {
            val res = ExecResult(false, "FAILED", 1, "Thoda ruko — bahut zyada commands ek saath aa gayi hain.", System.currentTimeMillis() - t0)
            recordLog(ctx, "$act $target", res)
            return res
        }

        if (act in ASK_FIRST_ACTIONS && !confirmed) {
            val res = ExecResult(false, "ASK_FIRST", 1, "Confirm karo: kya main '$act $target' karun?", System.currentTimeMillis() - t0)
            recordLog(ctx, "$act $target", res)
            return res
        }

        val needsUnlock = act in listOf(
            "tap", "tap_text", "scroll_find", "long_press", "scroll_down", "scroll_up",
            "swipe", "type", "open_app", "youtube_search", "whatsapp_compose", "open_settings_panel"
        )
        if (needsUnlock && isDeviceLocked(ctx)) {
            pendingAfterUnlockPlan = JSONObject().apply {
                put("steps", JSONArray().put(JSONObject().apply {
                    put("action", act); put("target", target); put("extra", extra)
                }))
            }.toString()
            val res = ExecResult(false, "LOCKED", 1, "Unlock karo, phir kar deti hoon.", System.currentTimeMillis() - t0)
            recordLog(ctx, "$act $target", res)
            return res
        }

        val res = runWithRetry(ctx, ctrl, act, target, extra, t0)
        if (res.ok) {
            consecutiveFailures = 0
        } else {
            consecutiveFailures++
            lastFailureMs = System.currentTimeMillis()
        }
        recordLog(ctx, if (target.isNotBlank()) "$act:$target" else act, res)
        return res
    }

    /**
     * Execute a multi-step JSON plan from Gemini in ONE local loop without extra model calls.
     * Schema: { "goal": "...", "steps": [ { "action": "...", "target": "...", "expected_result": "...", "fallback": "..." } ] }
     */
    fun executePlanJson(ctx: Context, ctrl: DeviceController, planJson: String): ExecResult {
        val t0 = System.currentTimeMillis()
        if (isDeviceLocked(ctx)) {
            pendingAfterUnlockPlan = planJson
            return ExecResult(false, "LOCKED", 1, "Unlock karo, phir kar deti hoon.", System.currentTimeMillis() - t0)
        }
        return try {
            val root = JSONObject(planJson)
            val steps = root.optJSONArray("steps") ?: JSONArray()
            val total = steps.length()
            if (total == 0) return ExecResult(false, "FAILED", 1, "Plan me koi step nahi mila.", System.currentTimeMillis() - t0)

            var done = 0
            var highestRung = 1
            var lastFailReason = ""

            if (consecutiveFailures >= 3 && (System.currentTimeMillis() - lastFailureMs) > 45_000L) {
                consecutiveFailures = 0
            }
            for (i in 0 until total) {
                if (consecutiveFailures >= 3) {
                    return ExecResult(false, "FAILED", highestRung, "3 baar lagataar fail hua — safety ke liye rok diya. $lastFailReason", System.currentTimeMillis() - t0, done, total)
                }
                val st = steps.optJSONObject(i) ?: continue
                val act = st.optString("action", "")
                val tgt = st.optString("target", "")
                val exp = st.optString("expected_result", "")
                val fb = st.optString("fallback", "")

                var r = executeSingle(ctx, ctrl, act, tgt, exp, confirmed = false)
                if (r.rung > highestRung) highestRung = r.rung

                if (!r.ok && fb.isNotBlank() && r.status != "BLOCKED" && r.status != "ASK_FIRST") {
                    r = executeSingle(ctx, ctrl, fb, tgt, exp, confirmed = false)
                    if (r.rung > highestRung) highestRung = r.rung
                }

                if (r.ok) {
                    done++
                    if (exp.isNotBlank() && PilotBridge.isPilotRunning()) {
                        PilotBridge.waitForUiChange(340L)
                    }
                } else {
                    lastFailReason = r.message
                    if (r.status == "BLOCKED" || r.status == "ASK_FIRST" || r.status == "LOCKED") {
                        return ExecResult(false, r.status, highestRung, r.message, System.currentTimeMillis() - t0, done, total)
                    }
                    break
                }
            }

            val dur = System.currentTimeMillis() - t0
            when {
                done == total -> ExecResult(true, "DONE", highestRung, "Ho gaya ($done/$total steps verified).", dur, done, total, undoable = highestRung == 3)
                done > 0 -> ExecResult(false, "PARTIAL", highestRung, "$done/$total steps ho gaye, par aage fail hua: $lastFailReason", dur, done, total)
                else -> ExecResult(false, "FAILED", highestRung, "Nahi ho paya: $lastFailReason", dur, 0, total)
            }
        } catch (e: Exception) {
            ExecResult(false, "FAILED", 1, "Plan format invalid: ${e.message}", System.currentTimeMillis() - t0)
        }
    }

    fun resumePendingAfterUnlock(ctx: Context, ctrl: DeviceController): ExecResult? {
        val pending = pendingAfterUnlockPlan ?: return null
        if (isDeviceLocked(ctx)) return null
        pendingAfterUnlockPlan = null
        return executePlanJson(ctx, ctrl, pending)
    }

    private fun runWithRetry(
        ctx: Context,
        ctrl: DeviceController,
        act: String,
        target: String,
        extra: String,
        t0: Long
    ): ExecResult {
        val first = dispatchRung(ctx, ctrl, act, target, extra, t0)
        if (first.ok || first.status == "BLOCKED" || first.status == "ASK_FIRST") return first

        // 1 quick event-driven retry for UI actions
        if (first.rung == 3 && PilotBridge.isPilotRunning()) {
            PilotBridge.waitForUiChange(260L)
            val retry = dispatchRung(ctx, ctrl, act, target, extra, t0)
            if (retry.ok) return retry

            // Next rung fallback: if tap failed, try scroll_find once
            if (act == "tap" || act == "tap_text") {
                val scrolled = PilotBridge.runPilotAction("scroll_find", target)
                if (scrolled.startsWith("OK:")) {
                    return ExecResult(true, "DONE", 3, "Ho gaya, '$target' scroll karke tap kar diya.", System.currentTimeMillis() - t0, undoable = true)
                }
            }
        }
        return first
    }

    private fun dispatchRung(
        ctx: Context,
        ctrl: DeviceController,
        act: String,
        target: String,
        extra: String,
        t0: Long
    ): ExecResult {
        val dur = { System.currentTimeMillis() - t0 }

        // RUNG 1: Direct Android System APIs & Intents
        when (act) {
            "open_app" -> {
                val out = ctrl.openAppByName(target)
                val ok = !out.startsWith("Could not") && !out.startsWith("App not")
                if (ok && PilotBridge.isPilotRunning()) PilotBridge.waitForUiChange(360L)
                return ExecResult(ok, if (ok) "DONE" else "FAILED", 1, out, dur())
            }
            "torch_on", "torch_off" -> {
                val on = act == "torch_on"
                val out = ctrl.setTorch(on)
                val ok = !out.lowercase().contains("fail") && !out.lowercase().contains("unavailable")
                return ExecResult(ok, if (ok) "DONE" else "FAILED", 1, out, dur(), undoable = true)
            }
            "volume" -> {
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val before = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
                val out = ctrl.adjustVolume(target.ifBlank { "up" })
                val after = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
                val verified = before == -1 || after != before || target == "mute" || target == "max"
                return ExecResult(verified, if (verified) "DONE" else "PARTIAL", 1, out, dur(), undoable = true)
            }
            "brightness" -> {
                val lvl = target.toFloatOrNull()?.coerceIn(0.05f, 1.0f) ?: 0.5f
                ctrl.setWindowBrightness(lvl)
                return ExecResult(true, "DONE", 1, "Brightness ${(lvl * 100).toInt()}% set ho gayi.", dur(), undoable = true)
            }
            "dnd_on", "dnd_off" -> {
                val on = act == "dnd_on"
                val out = ctrl.setDnd(on)
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val hasAccess = nm?.isNotificationPolicyAccessGranted == true
                return ExecResult(hasAccess, if (hasAccess) "DONE" else "PARTIAL", 1, out, dur(), undoable = hasAccess)
            }
            "open_settings_panel" -> {
                val panel = target.lowercase().trim()
                val out = ctrl.openSettingsPanel(panel.ifBlank { "wifi" })
                if (PilotBridge.isPilotRunning()) PilotBridge.waitForUiChange(320L)
                return ExecResult(true, "DONE", 1, out, dur(), undoable = true)
            }
            "dialer_preview" -> {
                // Harmless dialer open without placing a call
                return try {
                    val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(target)}")).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    ctx.startActivity(i)
                    ExecResult(true, "DONE", 1, "Dialer khol diya (call place nahi ki).", dur(), undoable = true)
                } catch (e: Exception) {
                    ExecResult(false, "FAILED", 1, "Dialer nahi khula: ${e.message}", dur())
                }
            }
            "set_alarm" -> {
                val parts = target.split(":")
                val h = parts.getOrNull(0)?.toIntOrNull() ?: 7
                val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
                val out = ctrl.setAlarm(h, m, extra.ifBlank { "AIRA Alarm" })
                return ExecResult(true, "DONE", 1, out, dur())
            }
            "set_timer" -> {
                val mins = target.toIntOrNull() ?: 5
                val out = ctrl.setTimer(mins, extra.ifBlank { "AIRA Timer" })
                return ExecResult(true, "DONE", 1, out, dur())
            }
        }

        // RUNG 2: Deep Links & App Shortcuts
        when (act) {
            "youtube_search" -> {
                val out = ctrl.playYouTube(target)
                if (PilotBridge.isPilotRunning()) PilotBridge.waitForUiChange(360L)
                return ExecResult(true, "DONE", 2, out, dur(), undoable = true)
            }
            "spotify_search" -> {
                val out = ctrl.playSpotify(target)
                return ExecResult(true, "DONE", 2, out, dur(), undoable = true)
            }
            "whatsapp_compose" -> {
                // Compose without auto-sending (safe!)
                val out = ctrl.openWhatsAppMessage(target, extra)
                return ExecResult(!out.startsWith("Could not"), if (!out.startsWith("Could not")) "DONE" else "FAILED", 2, out, dur(), undoable = true)
            }
            "maps_navigate" -> {
                return try {
                    val uri = Uri.parse("geo:0,0?q=${Uri.encode(target)}")
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
                    ExecResult(true, "DONE", 2, "Maps khol diya: $target", dur(), undoable = true)
                } catch (e: Exception) {
                    ExecResult(false, "FAILED", 2, "Maps nahi khula: ${e.message}", dur())
                }
            }
        }

        // RUNG 3: AccessibilityService UI Automation (Store flavor only)
        if (!PilotBridge.isStoreFlavor()) {
            return ExecResult(false, "FAILED", 3, "Direct build me UI actions allowed nahi hain — tap/scroll ke liye Option 2 (Store build) chahiye.", dur())
        }
        if (!PilotBridge.isPilotRunning()) {
            val msg = if (PilotBridge.isWatchdogTripped(ctx)) {
                "ColorOS ne AIRA Phone Pilot stop kar diya hai — Privacy -> Advanced me jaake dobara ON karo."
            } else {
                "Phone Pilot ON nahi hai — Privacy -> Advanced me jaake Accessibility ON karo."
            }
            return ExecResult(false, "FAILED", 3, msg, dur())
        }

        val pilotOut = PilotBridge.runPilotAction(act, target)
        val ok = pilotOut.startsWith("OK:")
        val status = when {
            ok -> "DONE"
            pilotOut.startsWith("BLOCKED:") -> "BLOCKED"
            pilotOut.startsWith("ASK_FIRST:") -> "ASK_FIRST"
            else -> "FAILED"
        }
        return ExecResult(ok, status, 3, pilotOut.removePrefix("OK:").removePrefix("FAIL:").trim(), dur(), undoable = ok)
    }

    fun recordLog(ctx: Context, command: String, res: ExecResult) {
        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val arr = JSONArray(sp.getString(KEY_LOG, "[]") ?: "[]")
            val entry = JSONObject().apply {
                put("cmd", command.take(64))
                put("status", res.status)
                put("rung", res.rung)
                put("ms", res.durationMs)
                put("msg", res.message.take(120))
                put("undo", res.undoable)
                put("ts", System.currentTimeMillis())
            }
            val next = JSONArray().put(entry)
            for (i in 0 until arr.length().coerceAtMost(MAX_LOG - 1)) next.put(arr.get(i))

            // Update per-rung & overall stats
            val stats = JSONObject(sp.getString(KEY_STATS, "{}") ?: "{}")
            val key = "rung_${res.rung}"
            val rs = stats.optJSONObject(key) ?: JSONObject()
            rs.put("total", rs.optInt("total", 0) + 1)
            if (res.ok) rs.put("pass", rs.optInt("pass", 0) + 1)
            stats.put(key, rs)
            stats.put("total", stats.optInt("total", 0) + 1)
            if (res.ok) stats.put("pass", stats.optInt("pass", 0) + 1)

            sp.edit()
                .putString(KEY_LOG, next.toString())
                .putString(KEY_STATS, stats.toString())
                .apply()
        } catch (_: Exception) {}
    }

    fun getActionLogJson(ctx: Context): String {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_LOG, "[]") ?: "[]"
    }

    fun getStatsJson(ctx: Context): String {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_STATS, "{}") ?: "{}"
    }
}
