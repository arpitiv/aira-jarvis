package com.arpit.airajarvis

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import org.json.JSONObject

object PhoneHealthGuardian {
    private const val PREF = "aira_health_guardian"
    private const val CH_ID = "aira_health_channel"
    private const val NOTIF_ID = 2088

    @Volatile var liveSessionCount: Int = 0
    @Volatile var wakeWordStartedAtMs: Long = 0L
    @Volatile var totalWakeLockMs: Long = 0L
    @Volatile var lastThrottleReason: String = ""
    @Volatile var renderQuality: String = "high" // "high" | "med" | "low"

    fun recordLiveSessionStarted() { liveSessionCount++ }

    fun captureMetricsJson(ctx: Context): String {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return "{}"
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return "{}"
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        var battPct = 100
        var battTempC = 30.0
        var charging = false
        try {
            val batt = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (batt != null) {
                val lvl = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (lvl >= 0 && scale > 0) battPct = (lvl * 100) / scale
                battTempC = batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) / 10.0
                val st = batt.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Exception) {}

        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pm.currentThermalStatus else 0
        val thermalLabel = when (thermalStatus) {
            0 -> "NONE"
            1 -> "LIGHT"
            2 -> "MODERATE"
            3 -> "SEVERE"
            4 -> "CRITICAL"
            else -> "HIGH"
        }

        val powerSave = pm.isPowerSaveMode
        val cpuMs = Process.getElapsedCpuTime()
        val rt = Runtime.getRuntime()
        val javaHeapMb = ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)).toInt()
        val nativeHeapMb = (Debug.getNativeHeapAllocatedSize() / (1024 * 1024)).toInt()
        val availRamMb = (mi.availMem / (1024 * 1024)).toInt()
        val wakeUptimeSec = if (wakeWordStartedAtMs > 0L) (System.currentTimeMillis() - wakeWordStartedAtMs) / 1000L else 0L

        return JSONObject().apply {
            put("airaCpuMs", cpuMs)
            put("javaHeapMb", javaHeapMb)
            put("nativeHeapMb", nativeHeapMb)
            put("availRamMb", availRamMb)
            put("wakeLockMs", totalWakeLockMs)
            put("wakeUptimeSec", wakeUptimeSec)
            put("liveSessions", liveSessionCount)
            put("thermalStatus", thermalStatus)
            put("thermalLabel", thermalLabel)
            put("batteryTempC", battTempC)
            put("batteryPct", battPct)
            put("charging", charging)
            put("powerSaveMode", powerSave)
            put("renderQuality", renderQuality)
            put("lastThrottleReason", lastThrottleReason)
            put("safeMode", CrashGuard.isSafeMode(ctx))
            put("voiceMatchAvailable", false)
            put("cannotMeasure", "Android does not expose other apps' CPU usage or exact per-app battery percentage to third-party apps.")
        }.toString()
    }

    // Event-driven check (called on Live session start/stop or battery/thermal event — NEVER a polling loop!)
    fun evaluateAndThrottleIfNeeded(ctx: Context, onStopWakeWord: (() -> Unit)? = null): String {
        if (!FeatureFlags.isEnabled(ctx, "health_guardian")) return ""
        val m = JSONObject(captureMetricsJson(ctx))
        val thermal = m.optInt("thermalStatus", 0)
        val tempC = m.optDouble("batteryTempC", 30.0)
        val battPct = m.optInt("batteryPct", 100)
        val powerSave = m.optBoolean("powerSaveMode", false)

        val reason = when {
            thermal >= 2 || tempC >= 41.0 -> "Phone garam ho gaya tha (${tempC}°C), maine wake-word aur heavy rendering band kar diya. Thanda hone par Settings me ON kar sakte ho."
            powerSave -> "Battery Saver ON hai, isliye maine wake-word aur heavy graphics Low mode me kar diye. Settings me kabhi bhi ON kar sakte ho."
            battPct <= 15 && !m.optBoolean("charging", false) -> "Battery ${battPct}% hai, isliye maine wake-word pause aur quality Low kar di. Charge hone par Settings me ON kar lena."
            else -> ""
        }

        if (reason.isNotEmpty()) {
            renderQuality = "low"
            lastThrottleReason = reason
            FeatureFlags.setEnabled(ctx, "wake_word", false)
            onStopWakeWord?.invoke()
            postHealthNotif(ctx, "AIRA Phone Health Guard", reason)
        } else if (renderQuality == "low" && tempC < 37.0 && battPct > 25 && !powerSave) {
            renderQuality = "high"
        }
        return reason
    }

    fun getHonestVoiceReport(ctx: Context): String {
        val m = JSONObject(captureMetricsJson(ctx))
        val mem = m.optInt("javaHeapMb") + m.optInt("nativeHeapMb")
        val temp = m.optDouble("batteryTempC")
        val thermal = m.optString("thermalLabel")
        val avail = m.optInt("availRamMb")
        val cpuSec = m.optLong("airaCpuMs") / 1000L
        return "Seedhi baat: AIRA abhi ${mem}MB RAM aur total ${cpuSec}s CPU use kar chuki hai, phone temp ${temp}°C ($thermal), free RAM ${avail}MB hai. Main doosre apps ka CPU ya exact battery % nahi dekh sakti — uske liye Android Battery Settings khol sakti hoon."
    }

    fun triggerSafeMode(ctx: Context) {
        CrashGuard.forceSafeMode(ctx)
        renderQuality = "low"
        lastThrottleReason = "Safe Mode ON: wake-word, rendering, proactive nudges, and pilot paused."
        val svc = Intent(ctx, AiraCoreService::class.java).setAction(AiraCoreService.ACTION_SHUTDOWN_ALL)
        try { ctx.startService(svc) } catch (_: Exception) {}
    }

    private fun postHealthNotif(ctx: Context, title: String, msg: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(NotificationChannel(CH_ID, "AIRA Phone Health", NotificationManager.IMPORTANCE_LOW))
            }
            val pi = PendingIntent.getActivity(
                ctx, 2088,
                Intent(ctx, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(ctx, CH_ID)
                .setSmallIcon(R.drawable.ic_aira_tile)
                .setContentTitle(title)
                .setContentText(msg)
                .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            try { nm.notify(NOTIF_ID, n) } catch (_: Exception) {}
        } catch (_: Exception) {}
    }
}
