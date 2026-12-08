package com.arpit.airajarvis

import android.content.ClipboardManager
import android.content.Context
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
    @JavascriptInterface fun getApkVersion(): String = "2.2.1-" + (if (BuildConfig.IS_STORE_BUILD) "store" else "direct")
    @JavascriptInterface fun isGuardianActive(): Boolean = false
    @JavascriptInterface fun getLatencyMs(): Long = AiraCoreService.lastLatencyMs
    @JavascriptInterface fun isSafeMode(): Boolean = CrashGuard.isSafeMode(ctx)
    @JavascriptInterface fun getFeatureFlagsJson(): String = FeatureFlags.toJson(ctx)
    @JavascriptInterface fun setFeatureFlag(key: String, on: Boolean) { FeatureFlags.setEnabled(ctx, key, on) }
    @JavascriptInterface fun getRecentErrorsJson(): String = CrashGuard.getRecentErrorsJson(ctx)
    @JavascriptInterface fun runSelfTestJson(): String = coreProvider()?.runSelfTestJson() ?: "{}"
    @JavascriptInterface fun playAoedeAck(id: String): Boolean = coreProvider()?.clipCache?.playOrHaptic(id) ?: false
    @JavascriptInterface fun saveTrustedContact(num: String) { scope.launch(Dispatchers.Main) { coreProvider()?.saveTrustedContact(num) } }
    @JavascriptInterface fun savePorcupineKey(key: String) { scope.launch(Dispatchers.Main) { coreProvider()?.savePorcupineKey(key) } }
    @JavascriptInterface fun testEmergencyRescue() {
        scope.launch(Dispatchers.Main) {
            ctx.startActivity(Intent(ctx, EmergencyRescueActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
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
            val apps = pm.queryIntentActivities(mainIntent, 0)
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
