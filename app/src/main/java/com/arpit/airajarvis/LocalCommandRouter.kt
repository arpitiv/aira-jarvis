package com.arpit.airajarvis

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale

class LocalCommandRouter(private val ctx: Context, private val ctrl: DeviceController) {

    data class RouteResult(val handled: Boolean, val reply: String)

    fun tryHandle(rawText: String): RouteResult {
        val s = rawText.lowercase(Locale.ROOT).trim()
        if (s.isEmpty()) return RouteResult(false, "")

        // 0. GHOST MODE VOICE TOGGLE
        if (s.contains("ghost mode on") || s.contains("pause everywhere") || s.contains("aira band")) {
            PrivacyPrefs.setGhostMode(ctx, true, 0L)
            return RouteResult(true, "⏸️ Ghost Mode ON — Aira paused everywhere")
        }
        if (s.contains("ghost mode off") || s.contains("resume aira")) {
            PrivacyPrefs.setGhostMode(ctx, false, 0L)
            return RouteResult(true, "✨ Welcome back! AIRA OS Active")
        }
        // 0B. PHONE HEALTH GUARDIAN HONEST VOICE QUERY
        if (Regex("(phone slow|slow kar rahi|battery kha rahi|phone health|garam ho raha)").containsMatchIn(s)) {
            return RouteResult(true, PhoneHealthGuardian.getHonestVoiceReport(ctx))
        }

        // 0C. DECISION ENGINE SNOOZE ("Aira, 1 ghante ruk jao")
        if (Regex("(1 ghante ruk|ek ghante ruk|pause nudges|ruk jao)").containsMatchIn(s)) {
            return RouteResult(true, DecisionEngine.snoozeForMinutes(ctx, 60))
        }

        // 0D. DELEGATED CALL CONFIRM / CANCEL
        if (Regex("(?:call|task)\\s*cancel|cancel\\s*(?:call|task)").containsMatchIn(s)) {
            val who = s.replace(Regex("aira|wala|call|task|cancel|kar|do"), "").trim()
            return RouteResult(true, TaskDelegationManager.cancelTaskByRecipientOrId(ctx, who.ifBlank { "all" }))
        }

        // 0E. CLASS / COMPLETE SHUTDOWN VOICE TOGGLE
        if (Regex("(class mode on|complete shutdown|full shutdown)").containsMatchIn(s)) {
            PrivacyPrefs.setGhostMode(ctx, true, 0L)
            return RouteResult(true, "⏻ Complete Shutdown ON — AIRA ab bilkul chup rahegi.")
        }
        if (Regex("(class mode off|room mode on)").containsMatchIn(s)) {
            PrivacyPrefs.setGhostMode(ctx, false, 0L)
            return RouteResult(true, "✨ Room Mode ON — AIRA lock screen par bhi active hai.")
        }

        // 0F. SHUTDOWN SCHEDULE & LOCK-SCREEN POLICY
        if (ActiveScheduleManager.isInShutdownWindow(ctx)) {
            return RouteResult(true, "⏻ Shutdown schedule active hai (Settings ya Widget se resume kar sakte ho).")
        }
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isLocked = km?.isKeyguardLocked == true
        if (isLocked) {
            // Sensitive financial/auth/delete actions are ALWAYS blocked when locked
            if (Regex("(upi|paytm|phonepe|gpay|bank|password|otp|delete all|wipe)").containsMatchIn(s)) {
                return RouteResult(true, "🔒 Sensitive action locked screen par allowed nahi hai.")
            }
            if (!ActiveScheduleManager.shouldAllowLockScreenResponse(ctx) && Regex("(call|dial|message|whatsapp|send|open|kholo)").containsMatchIn(s)) {
                return RouteResult(true, "🔒 Lock-screen response abhi OFF hai — pehle unlock karo.")
            }
        }

        if (PrivacyPrefs.isGhostModeActive(ctx)) {
            return RouteResult(true, "⏸️ Ghost Mode is ON (Tap ⏸️ to resume)")
        }

        // 1. 1-WORD MULTI-ACTION MACROS (0.1s!)
        if (s.contains("study mode") || s.contains("padhai mode")) {
            ctrl.setWindowBrightness(0.55f)
            val dnd = ctrl.setDnd(true)
            ctrl.setTimer(25, "AIRA Study Pomodoro")
            return RouteResult(true, "📚 Study Mode ON! ($dnd + 25m Timer + 55% Brightness)")
        }
        if (s.contains("sleep mode") || s.contains("sone ka mode")) {
            ctrl.setWindowBrightness(0.08f)
            ctrl.adjustVolume("mute")
            ctrl.setDnd(true)
            return RouteResult(true, "🌙 Sleep Mode ON! (Muted + 8% Brightness + DND)")
        }

        // 2. TORCH / FLASHLIGHT
        if (Regex("(torch|flashlight|flash|light).*(on|jala|chalu|open)|(on|jala|chalu).*(torch|flashlight)").containsMatchIn(s)) {
            return RouteResult(true, ctrl.setTorch(true))
        }
        if (Regex("(torch|flashlight|flash|light).*(off|band|bujha|close)|(off|band).*(torch|flashlight)").containsMatchIn(s)) {
            return RouteResult(true, ctrl.setTorch(false))
        }

        // 3. VOLUME
        if (Regex("(volume|awaz|sound).*(up|badha|zyada|high|increase)").containsMatchIn(s)) return RouteResult(true, ctrl.adjustVolume("up"))
        if (Regex("(volume|awaz|sound).*(down|kam|low|decrease)").containsMatchIn(s)) return RouteResult(true, ctrl.adjustVolume("down"))
        if (Regex("(volume|awaz|sound).*(full|max|100)").containsMatchIn(s)) return RouteResult(true, ctrl.adjustVolume("max"))
        if (Regex("(volume|awaz|sound).*(half|50)").containsMatchIn(s)) return RouteResult(true, ctrl.adjustVolume("half"))
        if (Regex("\\b(mute|silent|chup)\\b").containsMatchIn(s)) return RouteResult(true, ctrl.adjustVolume("mute"))

        // 4. BRIGHTNESS
        if (Regex("brightness.*(full|max|high|100|badha)").containsMatchIn(s)) return RouteResult(true, ctrl.setWindowBrightness(1.0f))
        if (Regex("brightness.*(low|kam|dim|min)").containsMatchIn(s)) return RouteResult(true, ctrl.setWindowBrightness(0.15f))
        if (Regex("brightness.*(half|50|medium)").containsMatchIn(s)) return RouteResult(true, ctrl.setWindowBrightness(0.5f))

        // 5. BACKGROUND MEDIA CONTROL
        if (Regex("(next song|agla gana|next track|skip song)").containsMatchIn(s)) return RouteResult(true, ctrl.mediaControl("next"))
        if (Regex("(previous song|pichla gana|prev track)").containsMatchIn(s)) return RouteResult(true, ctrl.mediaControl("prev"))
        if (Regex("(pause music|gana rok|music band|stop music)").containsMatchIn(s)) return RouteResult(true, ctrl.mediaControl("pause"))
        if (Regex("(play music|gana chala|resume music)").containsMatchIn(s)) return RouteResult(true, ctrl.mediaControl("play"))

        // 5B. EXACT SPOKEN REMINDERS (<50ms local scheduler, speaks when app closed!)
        val remMinMatch = Regex("(?:(\\d{1,3})\\s*(?:min|minute|minutes)\\s*(?:baad|me|later)?\\s*(?:yaad dilana|remind(?:\\s+me)?|reminder)(?:\\s+(?:to|ki|ka|for))?\\s*(.*))|(?:(?:remind(?:\\s+me)?|yaad dilana)\\s*(?:in\\s*)?(\\d{1,3})\\s*(?:min|minute|minutes)\\s*(?:to|ki|ka|for)?\\s*(.*))").find(s)
        if (remMinMatch != null) {
            val mins = (remMinMatch.groupValues[1].ifEmpty { remMinMatch.groupValues[3] }).toIntOrNull() ?: 10
            val label = (remMinMatch.groupValues[2].ifEmpty { remMinMatch.groupValues[4] }).trim().ifBlank { "AIRA Reminder" }
            return RouteResult(true, AiraReminderScheduler.scheduleInMinutes(ctx, mins, label))
        }

        // 6. ALARMS & TIMERS
        val timerMatch = Regex("(\\d{1,3})\\s*(min|minute|minutes).*timer|timer.*(\\d{1,3})\\s*(min|minute)").find(s)
        if (timerMatch != null) {
            val mins = (timerMatch.groupValues[1].ifEmpty { timerMatch.groupValues[3] }).toIntOrNull() ?: 25
            return RouteResult(true, ctrl.setTimer(mins))
        }
        val alarmMatch = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|baje)?\\s*(ka)?\\s*alarm|alarm\\s*(for|at)?\\s*(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?").find(s)
        if (alarmMatch != null) {
            var hr = (alarmMatch.groupValues[1].ifEmpty { alarmMatch.groupValues[6] }).toIntOrNull() ?: 6
            val min = (alarmMatch.groupValues[2].ifEmpty { alarmMatch.groupValues[7] }).toIntOrNull() ?: 0
            val ap = alarmMatch.groupValues[3].ifEmpty { alarmMatch.groupValues[8] }
            if (ap == "pm" && hr < 12) hr += 12
            if (ap == "am" && hr == 12) hr = 0
            return RouteResult(true, ctrl.setAlarm(hr, min))
        }

        // 7. BATTERY & TIME
        if (Regex("battery|charge kitna").containsMatchIn(s)) return RouteResult(true, ctrl.getBatteryStatus())
        if (Regex("time kya|what time|kitne baje").containsMatchIn(s)) return RouteResult(true, ctrl.getCurrentTime())

        // 8. OFFLINE VOICE NOTES VAULT
        val noteMatch = Regex("(?:yaad rakhna|note kar|remember that|save note)\\s+(.+)").find(s)
        if (noteMatch != null) {
            val note = noteMatch.groupValues[1].trim()
            PrivacyPrefs.saveOfflineNote(ctx, note)
            return RouteResult(true, "📝 Saved offline: $note")
        }
        if (Regex("mere notes|show notes|kya yaad rakha").containsMatchIn(s)) {
            val notes = PrivacyPrefs.getOfflineNotes(ctx)
            val txt = if (notes.isEmpty()) "No offline notes yet" else "📝 Last note: ${notes.first()}"
            return RouteResult(true, txt)
        }

        // 8B. DIRECT VOICE-DIAL (100% Safe ACTION_DIAL)
        val dialMatch = Regex("(?:call|dial|phone lagao)\\s+([+0-9][0-9\\s-]{5,15})").find(s)
        if (dialMatch != null) {
            val num = dialMatch.groupValues[1].replace(" ", "")
            try {
                val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num")).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                ctx.startActivity(i)
                return RouteResult(true, "📞 Dialing $num")
            } catch (_: Exception) {}
        }

        // 9. OPEN ANY APP
        val openMatch = Regex("(?:open|kholo|khol|launch)\\s+([a-z0-9 ]{2,20})").find(s)
        if (openMatch != null) {
            val appName = openMatch.groupValues[1].replace("app", "").trim()
            if (appName.isNotEmpty()) return RouteResult(true, ctrl.openAppByName(appName))
        }

        return RouteResult(false, "")
    }
}
