package com.arpit.airajarvis

import org.json.JSONArray
import org.json.JSONObject

class VoiceCommandRegistry(private val router: LocalCommandRouter) {

    data class VoiceAction(
        val id: String,
        val label: String,
        val category: String,
        val synonyms: List<String>,
        val uiRoute: String = ""
    )

    private val actions = listOf(
        VoiceAction("torch_on", "Torch ON", "Device", listOf("torch on", "flashlight on", "torch jalao", "light on")),
        VoiceAction("torch_off", "Torch OFF", "Device", listOf("torch off", "flashlight off", "torch band", "light off")),
        VoiceAction("study_mode", "25m Deep Focus Lock", "Focus", listOf("study mode", "padhai mode", "focus lock", "deep lock")),
        VoiceAction("sleep_mode", "Sleep Mode", "Device", listOf("sleep mode", "sone ka mode", "night mode")),
        VoiceAction("open_hub", "Open All-in-One Hub", "UI", listOf("open hub", "hub kholo", "tools kholo"), "sfNodeControl"),
        VoiceAction("open_connect", "Open Connect Hub", "UI", listOf("open connect", "connected apps", "apps connect"), "sfNodeBrain"),
        VoiceAction("open_privacy", "Open Privacy & Permissions", "UI", listOf("open privacy", "permissions kholo", "settings kholo"), "sfNodeGuardian"),
        VoiceAction("open_meet3d", "Open 3D Meet Aira", "UI", listOf("meet aira", "3d aira", "meet 3d", "3d mode"), "sfNodeMeet"),
        VoiceAction("open_oracle", "Asur Pattern Oracle", "Oracle", listOf("predict my next move", "pattern oracle", "mera pattern batao"), "sfPredictNextBtn"),
        VoiceAction("open_study", "20 Photos / PDF Scanner", "Study", listOf("scan notes", "pdf scanner", "photo notes"), "sfOpenStudyBtn"),
        VoiceAction("open_link", "Any Link Summary", "Study", listOf("link summary", "video summary", "youtube notes"), "sfOpenLinkBtn"),
        VoiceAction("open_reels_guard", "Insta/YT Reels Block", "Focus", listOf("reels block", "insta block", "shorts block"), "sfOpenReelsBtn"),
        VoiceAction("list_commands", "List Voice Commands", "Help", listOf("kya kya kar sakti ho", "what can you do", "help commands"))
    )

    data class MatchResult(val matched: Boolean, val reply: String, val uiTriggerId: String = "", val actionId: String = "")

    fun resolve(spoken: String): MatchResult {
        val s = spoken.lowercase().trim()
        if (s.isEmpty()) return MatchResult(false, "")

        // 1. Check "kya kya kar sakti ho?"
        if (s.contains("kya kya kar sakti") || s.contains("what can you do")) {
            return MatchResult(
                true,
                "Main torch, volume, alarms, apps open, study lock, 20 photo ya PDF notes, link summary, pattern oracle, aur 3D Meet Aira sab voice se chala sakti hoon!",
                actionId = "list_commands"
            )
        }

        // 2. Fast <30ms native LocalCommandRouter first
        val local = router.tryHandle(s)
        if (local.handled) return MatchResult(true, local.reply, actionId = "local_device")

        // 3. Fuzzy synonym match across registered UI & feature commands
        for (act in actions) {
            if (act.synonyms.any { syn -> s.contains(syn) }) {
                return MatchResult(true, "Opening ${act.label}", uiTriggerId = act.uiRoute, actionId = act.id)
            }
        }
        return MatchResult(false, "")
    }

    fun getCoverageReportJson(): String {
        val arr = JSONArray()
        for (a in actions) {
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("label", a.label)
                put("category", a.category)
                put("synonyms", JSONArray(a.synonyms))
                put("covered", true)
            })
        }
        return arr.toString()
    }
}
