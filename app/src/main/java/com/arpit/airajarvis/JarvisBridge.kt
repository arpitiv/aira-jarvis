package com.arpit.airajarvis

import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.Manifest
import android.content.Intent
import android.webkit.JavascriptInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class JarvisBridge(
    private val ctx: Context,
    private val router: LocalCommandRouter,
    private val scope: CoroutineScope,
    private val coreProvider: () -> AiraCoreService?,
    private val onStatus: (String) -> Unit,
    private val onSpeak: (String) -> Unit,
    private val onMuteBeep: () -> Unit,
    private val onFakeCall: (String) -> Unit,
    private val onOpenPrivacy: () -> Unit,
    private val onOpenExternal: (String) -> Unit,
    private val onOpenWallpaper: () -> Unit,
    private val onOpenAppSettings: () -> Unit,
    private val onOpenBatteryWhitelist: () -> Unit,
    private val onOpenAssistantSettings: () -> Unit,
    private val onGhostChanged: (Boolean) -> Unit
) {
    private val sensitiveBlocklist = listOf(
        "phonepe", "gpay", "tez", "paytm", "bhim", "upi", "sbi", "hdfc",
        "icici", "axis", "kotak", "bank", "wallet", "password", "authenticator"
    )

    @JavascriptInterface fun isJarvisApk(): Boolean = true
    @JavascriptInterface fun isNativeCoreV2(): Boolean = true
    @JavascriptInterface fun getApkVersion(): String = BuildConfig.VERSION_NAME + "-" + (if (BuildConfig.IS_STORE_BUILD) "store" else "direct")

    @JavascriptInterface
    fun getStorePermissionsStatusJson(): String {
        val obj = JSONObject()
        obj.put("isStore", BuildConfig.IS_STORE_BUILD)
        if (!BuildConfig.IS_STORE_BUILD) return obj.toString()
        fun hasP(p: String): Boolean =
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager
        val exactAlarms = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            am?.canScheduleExactAlarms() == true
        } else true
        val accEnabled = try {
            val enabled = android.provider.Settings.Secure.getString(
                ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
            enabled.contains(ctx.packageName, ignoreCase = true)
        } catch (_: Exception) { false }
        obj.put("mic", hasP(android.Manifest.permission.RECORD_AUDIO))
        obj.put("contacts", hasP(android.Manifest.permission.READ_CONTACTS))
        obj.put("call", hasP(android.Manifest.permission.CALL_PHONE))
        obj.put("sms", hasP(android.Manifest.permission.SEND_SMS))
        obj.put("pilot", accEnabled)
        obj.put("dnd", nm?.isNotificationPolicyAccessGranted == true)
        obj.put("alarms", exactAlarms)
        return obj.toString()
    }

    @JavascriptInterface
    fun openPermissionTarget(target: String) {
        scope.launch(Dispatchers.Main) {
            try {
                val intent = when (target) {
                    "pilot" -> Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    "dnd" -> Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    "alarms" -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + ctx.packageName))
                    } else {
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))
                    }
                    "assistant" -> Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS)
                    else -> Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            } catch (_: Exception) {
                try {
                    val fb = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))
                    fb.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(fb)
                } catch (_: Exception) {}
            }
        }
    }
    @JavascriptInterface fun isGuardianActive(): Boolean = false
    @JavascriptInterface fun getLatencyMs(): Long = AiraCoreService.lastLatencyMs
    @JavascriptInterface fun isSafeMode(): Boolean = CrashGuard.isSafeMode(ctx)
    @JavascriptInterface fun getFeatureFlagsJson(): String = FeatureFlags.toJson(ctx)
    @JavascriptInterface fun setFeatureFlag(key: String, on: Boolean) {
        FeatureFlags.setEnabled(ctx, key, on)
        if (key == "proactive_checkin") ProactiveCheckinWorker.syncSchedule(ctx, on)
    }
    @JavascriptInterface fun getRecentErrorsJson(): String = CrashGuard.getRecentErrorsJson(ctx)
    @JavascriptInterface fun runSelfTestJson(): String = coreProvider()?.runSelfTestJson() ?: "{}"
    @JavascriptInterface fun playAoedeAck(id: String): Boolean = coreProvider()?.clipCache?.playOrHaptic(id) ?: false
    @JavascriptInterface fun saveTrustedContact(num: String) { scope.launch(Dispatchers.Main) { coreProvider()?.saveTrustedContact(num) } }
    @JavascriptInterface fun savePorcupineKey(key: String) { scope.launch(Dispatchers.Main) { coreProvider()?.savePorcupineKey(key) } }
    @JavascriptInterface fun testEmergencyRescue() {
        scope.launch(Dispatchers.Main) {
            try { ctx.startActivity(Intent(ctx, EmergencyRescueActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }) } catch (_: Exception) {}
        }
    }
    @JavascriptInterface fun openPilotDisclosure(): String = PilotBridge.openAccessibilitySetup(ctx)
    @JavascriptInterface fun runPilotSelfTest(): String = PilotBridge.runSelfTest(ctx)
    @JavascriptInterface fun runPilotAction(action: String, arg: String): String = PilotBridge.runPilotAction(action, arg)

    @JavascriptInterface
    fun syncNativeKey(key: String, nick: String) {
        scope.launch(Dispatchers.Main) { coreProvider()?.saveApiKeyAndNick(key, nick) }
    }

    @JavascriptInterface
    fun syncNativeBackupKey(backupKey: String) {
        scope.launch(Dispatchers.Main) { coreProvider()?.saveBackupApiKey(backupKey) }
    }



    @JavascriptInterface
    fun runExecutiveSelfTestJson(): String = ExecutiveSelfTest.runAll30Json(ctx, DeviceController(ctx, null))

    @JavascriptInterface
    fun getExecutiveLogJson(): String = ExecutiveEngine.getActionLogJson(ctx)

    @JavascriptInterface
    fun getExecutiveStatsJson(): String = ExecutiveEngine.getStatsJson(ctx)

    @JavascriptInterface
    fun isPilotWatchdogTripped(): Boolean = PilotBridge.isWatchdogTripped(ctx)

    @JavascriptInterface
    fun abortActivePilot() { PilotBridge.abortActivePilot() }

    @JavascriptInterface
    fun executePlanJson(planJson: String): String {
        val r = ExecutiveEngine.executePlanJson(ctx, DeviceController(ctx, null), planJson)
        return JSONObject().apply {
            put("ok", r.ok); put("status", r.status); put("rung", r.rung)
            put("msg", r.message); put("ms", r.durationMs)
        }.toString()
    }

    @JavascriptInterface
    fun getBootStatusJson(): String {
        val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasKey = (coreProvider()?.getActiveApiKey() ?: "").isNotBlank()
        val suggestion = DecisionEngine.getHomeSuggestion(ctx)
        val autoListen = FeatureFlags.isEnabled(ctx, "auto_listen_on_open")
        return JSONObject().apply {
            put("hasMic", hasMic)
            put("hasKey", hasKey)
            put("suggestion", suggestion)
            put("autoListen", autoListen)
        }.toString()
    }

    @JavascriptInterface
    fun triggerLightHaptic() {
        coreProvider()?.clipCache?.vibrateCue(18L)
    }

    @JavascriptInterface
    fun startNativeVoice() {
        scope.launch(Dispatchers.Main) { coreProvider()?.startLiveSession() }
    }

    @JavascriptInterface
    fun stopNativeVoice() {
        scope.launch(Dispatchers.Main) { coreProvider()?.stopLiveSession(keepForeground = false) }
    }

    @JavascriptInterface
    fun toggleNativeMute(): Boolean = coreProvider()?.toggleMute() ?: false

    @JavascriptInterface
    fun sendTextToNativeLive(text: String) {
        scope.launch(Dispatchers.Main) { coreProvider()?.sendTextTurn(text) }
    }

    @JavascriptInterface
    fun logNativeEvent(type: String, key: String, value: String) {
        coreProvider()?.db?.logEvent(type, key, value)
    }

    @JavascriptInterface
    fun runPatternOracleJson(): String = coreProvider()?.oracle?.evaluateNow() ?: "{}"

    @JavascriptInterface
    fun recordPredictionOutcome(predId: Long, outcome: String, actualKey: String) {
        coreProvider()?.db?.recordPredictionOutcome(predId, outcome, actualKey)
    }

    @JavascriptInterface
    fun exportPatternJson(): String = coreProvider()?.db?.exportAllAsJson() ?: "{}"

    @JavascriptInterface fun getProfileJson(): String = coreProvider()?.db?.getProfileJson() ?: "{}"
    @JavascriptInterface fun saveProfileJson(json: String) { coreProvider()?.db?.saveProfileJson(json) }
    @JavascriptInterface fun getAllMemoriesJson(): String = coreProvider()?.db?.getAllMemoriesJson() ?: "[]"
    @JavascriptInterface fun saveMemoryItem(category: String, key: String, value: String): Boolean = coreProvider()?.db?.saveMemory(category, key, value) ?: false
    @JavascriptInterface fun updateMemoryItem(id: Long, category: String, key: String, value: String): Boolean = coreProvider()?.db?.updateMemoryById(id, category, key, value) ?: false
    @JavascriptInterface fun deleteMemoryItem(id: Long) { coreProvider()?.db?.deleteMemoryById(id) }
    @JavascriptInterface fun deleteAllMemories() { coreProvider()?.db?.deleteAllMemories() }
    @JavascriptInterface fun getMemoryCount(): Int = coreProvider()?.db?.getMemoryCount() ?: 0
    @JavascriptInterface fun extractMemoryCandidateJson(text: String): String = coreProvider()?.db?.extractCandidateMemoryJson(text) ?: ""
    @JavascriptInterface fun getDeviceContextJson(): String = DeviceContextEngine.toJson(ctx)
    @JavascriptInterface fun getPhoneHealthJson(): String = PhoneHealthGuardian.captureMetricsJson(ctx)
    @JavascriptInterface fun evaluatePhoneHealth(): String = PhoneHealthGuardian.evaluateAndThrottleIfNeeded(ctx)
    @JavascriptInterface fun enterSafeMode() { PhoneHealthGuardian.triggerSafeMode(ctx) }
    @JavascriptInterface fun getWakePreset(): String = FeatureFlags.getWakePreset(ctx)
    @JavascriptInterface fun setWakePreset(preset: String) { FeatureFlags.setWakePreset(ctx, preset) }
    @JavascriptInterface fun getActiveScheduleJson(): String = ActiveScheduleManager.getScheduleJson(ctx)
    @JavascriptInterface fun saveActiveScheduleJson(json: String) { ActiveScheduleManager.saveScheduleJson(ctx, json) }
    @JavascriptInterface fun isInShutdownWindow(): Boolean = ActiveScheduleManager.isInShutdownWindow(ctx)
    @JavascriptInterface fun getAutonomyStateJson(): String = DecisionEngine.getAutonomyStateJson(ctx)
    @JavascriptInterface fun setAutonomyBehaviour(key: String, on: Boolean) { DecisionEngine.setBehaviourEnabled(ctx, key, on) }
    @JavascriptInterface fun setAutonomyDailyCap(cap: Int) { DecisionEngine.setDailyCap(ctx, cap) }
    @JavascriptInterface fun recordDecisionOutcome(key: String, outcome: String): String = DecisionEngine.recordOutcomeJson(ctx, key, outcome)
    @JavascriptInterface fun snoozeProactive(mins: Int): String = DecisionEngine.snoozeForMinutes(ctx, mins)
    @JavascriptInterface fun stageDelegatedCall(recipient: String, phone: String, triggerAtMs: Long, message: String): String = TaskDelegationManager.stageCallTask(ctx, recipient, phone, triggerAtMs, message)
    @JavascriptInterface fun confirmDelegatedCall(): String = TaskDelegationManager.confirmStagedTask(ctx)
    @JavascriptInterface fun cancelDelegatedCall(query: String): String = TaskDelegationManager.cancelTaskByRecipientOrId(ctx, query)
    @JavascriptInterface fun listDelegatedCallsJson(): String = TaskDelegationManager.listTasksJson(ctx)
    @JavascriptInterface fun getStudentPackDashboardJson(examDateIso: String): String = StudentPackManager.getDashboardJson(ctx, examDateIso)
    @JavascriptInterface fun upsertStudentChapter(subject: String, chapter: String, status: String): String = StudentPackManager.upsertChapter(ctx, subject, chapter, status)
    @JavascriptInterface fun logStudentMockTest(title: String, score: Double, maxScore: Double, accuracyPct: Int, errorType: String): String = StudentPackManager.logMockTest(ctx, title, score, maxScore, accuracyPct, errorType)
    @JavascriptInterface fun setStudentHintsFirst(on: Boolean) { StudentPackManager.setHintsFirstMode(ctx, on) }

    @JavascriptInterface
    fun deletePatternData() {
        coreProvider()?.db?.deleteAllPatternData()
    }

    @JavascriptInterface
    fun getVoiceCoverageJson(): String = coreProvider()?.registry?.getCoverageReportJson() ?: "[]"

    @JavascriptInterface fun setPermissionPref(key: String, enabled: Boolean) { PrivacyPrefs.setEnabled(ctx, key, enabled) }
    @JavascriptInterface fun openAppSettings() { scope.launch(Dispatchers.Main) { onOpenAppSettings() } }
    @JavascriptInterface fun openBatteryWhitelist() { scope.launch(Dispatchers.Main) { onOpenBatteryWhitelist() } }
    @JavascriptInterface fun openAssistantSettings() { scope.launch(Dispatchers.Main) { onOpenAssistantSettings() } }
    @JavascriptInterface fun openDndSettings() { scope.launch(Dispatchers.Main) { try { ctx.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }) } catch (_: Exception) {} } }

    @JavascriptInterface
    fun getInstalledAppsJson(): String {
        return try {
            val pm = ctx.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val apps = pm.queryIntentActivities(mainIntent, android.content.pm.PackageManager.MATCH_ALL).sortedBy { it.loadLabel(pm)?.toString()?.lowercase() ?: "" }
            val arr = JSONArray()
            val seen = HashSet<String>()
            for (ri in apps) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == ctx.packageName || !seen.add(pkg)) continue
                val low = pkg.lowercase()
                if (sensitiveBlocklist.any { low.contains(it) }) continue
                val label = ri.loadLabel(pm)?.toString()?.trim() ?: pkg
                arr.put(JSONObject().put("pkg", pkg).put("label", label))
            }
            arr.toString()
        } catch (_: Exception) { "[]" }
    }

    @JavascriptInterface fun speak(text: String) { scope.launch(Dispatchers.Main) { onSpeak(text) } }
    @JavascriptInterface fun muteBeepBriefly() { scope.launch(Dispatchers.Main) { onMuteBeep() } }
    @JavascriptInterface fun scheduleReminder(minutes: Int, label: String): String = AiraReminderScheduler.scheduleInMinutes(ctx, minutes, label)
    @JavascriptInterface fun getNextReminderSummary(): String = AiraReminderScheduler.getNextReminderSummary(ctx)
    @JavascriptInterface fun syncWidgetWeather(weatherLine: String) {
        ctx.getSharedPreferences("aira_widget_cache", Context.MODE_PRIVATE).edit()
            .putString("weather_line", weatherLine.take(24)).apply()
        AiraWidgetProvider.refreshAll(ctx)
    }
    @JavascriptInterface fun openLiveWallpaper() { scope.launch(Dispatchers.Main) { onOpenWallpaper() } }

    @JavascriptInterface
    fun getClipboardText(): String {
        return try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
        } catch (_: Exception) { "" }
    }

    @JavascriptInterface fun openExternalUrl(url: String) { scope.launch(Dispatchers.Main) { onOpenExternal(url) } }

    @JavascriptInterface
    fun runCommand(commandText: String): Boolean {
        val low = commandText.lowercase()
        if (low.contains("fake call") || low.contains("rescue call")) {
            scope.launch(Dispatchers.Main) { onFakeCall("AIRA") }
            return true
        }
        val res = router.tryHandle(commandText)
        if (res.handled) {
            coreProvider()?.db?.logEvent("command", commandText.take(40), res.reply)
            scope.launch(Dispatchers.Main) {
                onStatus(res.reply)
                onSpeak(res.reply)
            }
        }
        return res.handled
    }

    @JavascriptInterface fun triggerFakeCall(caller: String) { scope.launch(Dispatchers.Main) { onFakeCall(caller.ifBlank { "AIRA" }) } }
    @JavascriptInterface fun openPrivacyCenter() { scope.launch(Dispatchers.Main) { onOpenPrivacy() } }
    @JavascriptInterface fun setGhostMode(on: Boolean) { scope.launch(Dispatchers.Main) { onGhostChanged(on) } }
}
