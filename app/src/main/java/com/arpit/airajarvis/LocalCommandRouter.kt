package com.arpit.airajarvis

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale

class LocalCommandRouter(private val ctx: Context, private val ctrl: DeviceController) {

    data class RouteResult(val handled: Boolean, val reply: String)

    fun tryHandle(rawText: String): RouteResult {
        val s = rawText.lowercase(Locale.ROOT).replace(Regex("[.,!?।]+$"), "").replace(Regex("[.,!?।]+(?=\\s)"), "").trim()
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
            if (Regex("\\b(upi|paytm|phonepe|gpay|bank|password|otp|delete all|wipe)\\b").containsMatchIn(s)) {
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

        // 2. TORCH / FLASHLIGHT (Latin + Devanagari)
        if (Regex("(torch|flashlight|flash|light|टॉर्च|फ्लैश|लाइट).*(on|jala|chalu|open|चालू|ऑन|जला)|(on|jala|chalu|चालू|ऑन|जला).*(torch|flashlight|टॉर्च|फ्लैश)").containsMatchIn(s)) {
            return RouteResult(true, ctrl.setTorch(true))
        }
        if (Regex("(torch|flashlight|flash|light|टॉर्च|फ्लैश|लाइट).*(off|band|bujha|close|बंद|ऑफ|बुझा)|(off|band|बंद|ऑफ).*(torch|flashlight|टॉर्च|फ्लैश)").containsMatchIn(s)) {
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

        // 8B. INSTANT YOUTUBE AUTO-PLAY (<50ms, Latin + Devanagari Hindi)
        val hasYt = s.contains("youtube") || s.contains("yt ") || s.contains("यूट्यूब") || s.contains("यूटूब")
        if (hasYt) {
            val ytMatch = Regex("(?:youtube|yt|यूट्यूब|यूटूब)\\s*(?:pe|par|me|on|पे|पर|में)?\\s*(.+?)(?:\\s*(?:chalao|play|lagao|bajao|sunao|चलाओ|लगाओ|बजाओ|सुनाओ|प्ले))?$|(?:play|chalao|lagao|चलाओ|लगाओ|बजाओ)\\s+(.+?)\\s+(?:on\\s+)?(?:youtube|yt|यूट्यूब|यूटूब)").find(s)
            if (ytMatch != null) {
                val q = (ytMatch.groupValues[1].ifEmpty { ytMatch.groupValues[2] })
                    .replace(Regex("(chalao|play|lagao|bajao|sunao|karo|please|aira|youtube|yt|यूट्यूब|यूटूब|चलाओ|लगाओ|बजाओ|सुनाओ|करो|दो|पे|पर|में|प्लिज|आयरा)"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (q.length >= 2) return RouteResult(true, ctrl.playYouTube(q))
            }
        }

        // 8C. INSTANT WHATSAPP MESSAGE (<50ms, Latin + Devanagari Hindi)
        val waMatch = Regex("(?:whatsapp|whats app|व्हाट्सएप|व्हाट्सऐप|वाट्सएप)\\s*(?:pe|par|me|to|पे|पर|में)?\\s*([^\\n]{2,25}?)\\s*(?:ko|को|saying|message|msg|मैसेज|bol|bhejo|भेजो|likho|लिखो)\\s+(.+)").find(s)
        if (waMatch != null) {
            val target = waMatch.groupValues[1].trim()
            val msg = waMatch.groupValues[2]
                .replace(Regex("^(?:ki|कि|that|karo|करो|do|दो|मैसेज|message|msg|भेजो|bhejo)\\s+"), "")
                .replace(Regex("\\s+(?:bhejo|भेजो|karo|करो|kar do|कर दो)$"), "")
                .trim()
            if (msg.isNotEmpty()) return RouteResult(true, ctrl.openWhatsAppMessage(target, msg))
        }

        // 8D. INSTANT DIRECT CALL BY PHONE NUMBER OR CONTACT NAME (<50ms, Latin + Devanagari)
        val numCallMatch = Regex("(?:call|dial|phone\\s*lagao|ring|कॉल|फोन)\\s*(?:on|to|at|करो|लगाओ|पर)?\\s*([+0-9][0-9\\s-]{5,15})").find(s)
        if (numCallMatch != null) {
            val num = numCallMatch.groupValues[1].replace(" ", "")
            return RouteResult(true, ctrl.dialNumber(num))
        }
        val nameCallMatch = Regex("(?:call|phone\\s*lagao|कॉल\\s*करो|फोन\\s*लगाओ)\\s+([a-z0-9\\u0900-\\u097F ]{2,24})|([a-z0-9\\u0900-\\u097F ]{2,24})\\s+(?:ko|को)\\s+(?:call|phone|कॉल|फोन)\\s*(?:karo|laga|lagao|kar|करो|लगाओ|लगा)").find(s)
        if (nameCallMatch != null) {
            val target = (nameCallMatch.groupValues[1].ifEmpty { nameCallMatch.groupValues[2] })
                .replace(Regex("(karo|lagao|kar|please|aira|phone|करो|लगाओ|लगा|दो|आयरा|कॉल|फोन|को)"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (target.length >= 2 && target != "back" && target != "cancel") {
                return RouteResult(true, ctrl.dialNumber(target))
            }
        }

        // 9. OPEN ANY APP (Latin + Devanagari aliases)
        val openMatch = Regex("(?:open|kholo|khol|launch|chalao|खोलो|ओपन|चलाओ)\\s+([a-z0-9\\u0900-\\u097F ]{2,22})|([a-z0-9\\u0900-\\u097F ]{2,22})\\s+(?:kholo|open\\s*karo|chalao|खोलो|ओपन\\s*करो)").find(s)
        if (openMatch != null) {
            val rawApp = (openMatch.groupValues[1].ifEmpty { openMatch.groupValues[2] })
                .replace(Regex("(app|ऐप|एप्प|करो|दो|आयरा|aira)"), "")
                .trim()
            val appAliases = mapOf(
                "यूट्यूब" to "youtube", "यूटूब" to "youtube",
                "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp", "वाट्सएप" to "whatsapp",
                "इंस्टाग्राम" to "instagram", "इंस्टा" to "instagram",
                "स्पॉटिफाई" to "spotify", "कैमरा" to "camera",
                "क्रोम" to "chrome", "गैलरी" to "gallery",
                "सेटिंग्स" to "settings", "टेलीग्राम" to "telegram", "मैप्स" to "maps"
            )
            val appName = appAliases[rawApp] ?: rawApp
            if (appName.isNotEmpty()) return RouteResult(true, ctrl.openAppByName(appName))
        }

        // 9B. EXECUTIVE SELF-TEST VOICE COMMAND ("Aira, apna test chalao")
        if (Regex("(apna test chalao|executive test|run self test|self test chalao|अपना टेस्ट चलाओ)").containsMatchIn(s)) {
            val raw = ExecutiveSelfTest.runAll30Json(ctx, ctrl)
            val obj = org.json.JSONObject(raw)
            val p = obj.optInt("passed", 0)
            val tot = obj.optInt("total", 30)
            val ms = obj.optLong("durationMs", 0L)
            return RouteResult(true, "Executive Self-Test complete: $p/$tot pass (${ms}ms). Details Debug screen me hain.")
        }

        // 9C. INSTANT VERIFIED PHONE PILOT ACTIONS (<50ms, Hinglish + Devanagari, via ExecutiveEngine)
        if (Regex("(scroll down|neeche scroll|niche scroll|नीचे स्क्रॉल|नीचे करो)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "scroll_down").message)
        }
        if (Regex("(scroll up|upar scroll|ऊपर स्क्रॉल|ऊपर करो)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "scroll_up").message)
        }
        if (Regex("\\b(go back|back karo|peeche jao|piche jao)\\b|(पीछे जाओ|बैक करो)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "back").message)
        }
        if (Regex("\\b(go home|home screen|home jao)\\b|(होम स्क्रीन|होम पर जाओ)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "home").message)
        }
        if (Regex("\\b(recents|recent apps|recent kholo)\\b|(रीसेंट ऐप्स)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "recents").message)
        }
        if (Regex("(quick settings|notification shade|control center)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "quick_settings").message)
        }
        if (Regex("\\b(undo karo|undo last|wapas karo)\\b").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "undo").message)
        }
        if (Regex("(take screenshot|screenshot lo|स्क्रीनशॉट)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "screenshot").message)
        }
        if (Regex("(lock screen|phone lock|screen lock|फोन लॉक|स्क्रीन लॉक)").containsMatchIn(s)) {
            return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "lock_screen").message)
        }
        val longMatch = Regex("(?:long press|hold)\\s+(?:on\\s+)?([a-z0-9\\u0900-\\u097F ]{2,28})").find(s)
        if (longMatch != null) {
            val target = longMatch.groupValues[1].replace(Regex("(karo|do|please|aira)"), "").trim()
            if (target.length >= 2) return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "long_press", target).message)
        }
        val tapMatch = Regex("(?:tap|click|touch|टैप|क्लिक)\\s+(?:on\\s+)?([a-z0-9\\u0900-\\u097F ]{2,28})|([a-z0-9\\u0900-\\u097F ]{2,28})\\s+(?:pe|par|पर)\\s+(?:tap|click|टैप|क्लिक)\\s*(?:karo|करो)?").find(s)
        if (tapMatch != null) {
            val target = (tapMatch.groupValues[1].ifEmpty { tapMatch.groupValues[2] })
                .replace(Regex("(karo|करो|do|दो|please|aira|आयरा)"), "")
                .trim()
            if (target.length >= 2) return RouteResult(true, ExecutiveEngine.executeSingle(ctx, ctrl, "tap_text", target).message)
        }

        return RouteResult(false, "")
    }
}
