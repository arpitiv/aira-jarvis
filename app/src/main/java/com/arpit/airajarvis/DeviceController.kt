package com.arpit.airajarvis

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.Window
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DeviceController(private val ctx: Context, private val window: Window?) {

    fun isOffline(): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(net) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun setTorch(on: Boolean): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_torch")) return "Torch toggle is OFF in Privacy Center"
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull() ?: return "No flash found"
            cm.setTorchMode(id, on)
            if (on) "🔦 Torch ON!" else "🔦 Torch OFF!"
        } catch (e: Exception) {
            "Torch unavailable on this device"
        }
    }

    fun adjustVolume(action: String): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_volume")) return "Volume control is OFF in Privacy Center"
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return when (action) {
            "up" -> { am.setStreamVolume(AudioManager.STREAM_MUSIC, (cur + 2).coerceAtMost(max), AudioManager.FLAG_SHOW_UI); "🔊 Volume Up" }
            "down" -> { am.setStreamVolume(AudioManager.STREAM_MUSIC, (cur - 2).coerceAtLeast(0), AudioManager.FLAG_SHOW_UI); "🔉 Volume Down" }
            "mute" -> { am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI); "🔇 Muted" }
            "max" -> { am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI); "🔊 Volume Max" }
            "half" -> { am.setStreamVolume(AudioManager.STREAM_MUSIC, max / 2, AudioManager.FLAG_SHOW_UI); "🔊 Volume 50%" }
            else -> "Volume unchanged"
        }
    }

    fun setWindowBrightness(level: Float): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_brightness")) return "Brightness control is OFF in Privacy Center"
        window?.let { w ->
            val lp = w.attributes
            lp.screenBrightness = level.coerceIn(0.05f, 1.0f)
            w.attributes = lp
        }
        return "☀️ Brightness ${(level * 100).toInt()}%"
    }

    fun mediaControl(action: String): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_media")) return "Media control is OFF in Privacy Center"
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val code = when (action) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "🎵 Media: $action"
    }

    fun setDnd(enable: Boolean): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_dnd")) return "DND is OFF in Privacy Center"
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            return "Allow Do Not Disturb access once for Study Mode"
        }
        nm.setInterruptionFilter(
            if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return if (enable) "🔕 DND ON" else "🔔 DND OFF"
    }

    fun setAlarm(hour: Int, minute: Int, label: String = "AIRA Wake-Up"): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_alarm")) return "Alarm control is OFF in Privacy Center"
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(intent)
            String.format(Locale.US, "⏰ Alarm set for %02d:%02d", hour, minute)
        } catch (e: Exception) {
            "Could not set alarm"
        }
    }

    fun setTimer(minutes: Int, label: String = "AIRA Focus Timer"): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_alarm")) return "Timer control is OFF in Privacy Center"
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, (minutes.coerceIn(1, 180)) * 60)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(intent)
            "⏱️ ${minutes}m Timer started!"
        } catch (e: Exception) {
            "Could not start timer"
        }
    }

    fun openAppByName(query: String): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_apps")) return "App launcher is OFF in Privacy Center"
        val q = query.lowercase(Locale.ROOT).trim()
        val pm = ctx.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { ri ->
            val pkg = ri.activityInfo.packageName
            if (pkg in PrivacyPrefs.BLOCKED_SENSITIVE_PACKAGES) return@firstOrNull false
            val lbl = ri.loadLabel(pm).toString().lowercase(Locale.ROOT)
            lbl == q || lbl.contains(q)
        } ?: return "App '$query' not found"

        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return "Cannot open $query"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(launch)
        return "🚀 Opening ${match.loadLabel(pm)}"
    }

    fun getBatteryStatus(): String {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0) (level * 100) / scale else -1
        return if (pct >= 0) "🔋 Battery: $pct%" else "Battery status unavailable"
    }

    fun getCurrentTime(): String {
        val fmt = SimpleDateFormat("hh:mm a, EEEE", Locale.getDefault())
        return "🕒 ${fmt.format(Date())}"
    }
}
