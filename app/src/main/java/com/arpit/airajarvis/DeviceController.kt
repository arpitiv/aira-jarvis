package com.arpit.airajarvis

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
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
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(net) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun setTorch(on: Boolean): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_torch")) return "Torch toggle is OFF in Privacy Center"
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return "Camera unavailable"
            val id = cm.cameraIdList.firstOrNull() ?: return "No flash found"
            cm.setTorchMode(id, on)
            if (on) "🔦 Torch ON!" else "🔦 Torch OFF!"
        } catch (e: Exception) {
            "Torch unavailable on this device"
        }
    }

    fun adjustVolume(action: String): String {
        if (!PrivacyPrefs.isEnabled(ctx, "perm_volume")) return "Volume control is OFF in Privacy Center"
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Audio unavailable"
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
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Audio unavailable"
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
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return "DND service unavailable"
        if (!nm.isNotificationPolicyAccessGranted) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(intent) } catch (_: Exception) {}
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
        return try {
            ctx.startActivity(launch)
            "🚀 Opening ${match.loadLabel(pm)}"
        } catch (_: Exception) { "Could not open ${match.loadLabel(pm)}" }
    }

    fun getBatteryStatus(): String {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        return if (pct >= 0) "🔋 Battery: $pct%" else "Battery status unavailable"
    }

    fun getCurrentTime(): String {
        val fmt = SimpleDateFormat("hh:mm a, EEEE", Locale.getDefault())
        return "🕒 ${fmt.format(Date())}"
    }

    fun playYouTube(query: String): String {
        val q = query.trim()
        return try {
            val autoPlay = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra(android.app.SearchManager.QUERY, q)
                putExtra("query", q)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            ctx.startActivity(autoPlay)
            "Playing $q on YouTube"
        } catch (_: Exception) {
            try {
                val yt = Intent(Intent.ACTION_SEARCH).apply {
                    setPackage("com.google.android.youtube")
                    putExtra("query", q)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                ctx.startActivity(yt)
                "Searching YouTube for $q"
            } catch (_: Exception) {
                try {
                    val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    ctx.startActivity(web)
                    "Opened YouTube for $q"
                } catch (_: Exception) { "Could not open YouTube" }
            }
        }
    }

    fun playSpotify(query: String): String {
        val q = query.trim()
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(q))).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            ctx.startActivity(i)
            "Searching Spotify for $q"
        } catch (_: Exception) {
            openAppByName("spotify")
        }
    }

    fun googleSearch(query: String): String {
        val q = query.trim()
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            ctx.startActivity(i)
            "Searching Google for $q"
        } catch (_: Exception) { "Could not open search" }
    }

    private fun lookupContactPhone(nameQuery: String): String {
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return ""
        }
        val q = nameQuery.trim().lowercase()
        if (q.isEmpty()) return ""
        return try {
            val cursor = ctx.contentResolver.query(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null, null, null
            )
            cursor?.use { c ->
                while (c.moveToNext()) {
                    val dn = (c.getString(0) ?: "").lowercase()
                    val num = c.getString(1) ?: ""
                    if (dn.contains(q) && num.isNotBlank()) return num.replace(Regex("[^0-9+]"), "")
                }
            }
            ""
        } catch (_: Exception) { "" }
    }

    fun dialNumber(phone: String): String {
        var clean = phone.replace(Regex("[^0-9+]"), "")
        if (clean.length < 3 && phone.isNotBlank()) {
            clean = lookupContactPhone(phone)
        }
        return try {
            val canDirectCall = clean.isNotEmpty() && androidx.core.content.ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.CALL_PHONE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val action = if (canDirectCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
            val i = Intent(action, Uri.parse("tel:$clean")).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            ctx.startActivity(i)
            when {
                clean.isNotEmpty() -> "Opening dialer for $phone ($clean)"
                phone.isNotBlank() -> "Allow Contacts permission in App Info to call $phone by name; opened dialer"
                else -> "Opened phone dialer"
            }
        } catch (_: Exception) { "Could not open dialer" }
    }

    fun openWhatsAppMessage(phoneOrName: String, message: String): String {
        var digits = phoneOrName.replace(Regex("[^0-9]"), "")
        if (digits.length < 10 && phoneOrName.isNotBlank()) {
            digits = lookupContactPhone(phoneOrName).replace(Regex("[^0-9]"), "")
        }
        return try {
            val i = if (digits.length >= 10) {
                val full = if (digits.length == 10) "91$digits" else digits
                Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$full?text=" + Uri.encode(message)))
            } else {
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(Intent.EXTRA_TEXT, message)
                }
            }
            i.flags = Intent.FLAG_ACTIVITY_NEW_TASK
            ctx.startActivity(i)
            "Opened WhatsApp with your message ready"
        } catch (_: Exception) {
            openAppByName("whatsapp")
        }
    }

    fun openSettingsPanel(panel: String): String {
        val p = panel.lowercase()
        val action = when {
            p.contains("wifi") || p.contains("internet") ->
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
            p.contains("blue") -> Settings.ACTION_BLUETOOTH_SETTINGS
            p.contains("bright") || p.contains("display") -> Settings.ACTION_DISPLAY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            ctx.startActivity(Intent(action).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
            "Opened $panel controls"
        } catch (_: Exception) {
            val fallback = if (p.contains("wifi") || p.contains("internet")) Settings.ACTION_WIFI_SETTINGS else Settings.ACTION_SETTINGS
            try {
                ctx.startActivity(Intent(fallback).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
                "Opened $panel settings"
            } catch (_: Exception) { "Could not open $panel settings" }
        }
    }
}
