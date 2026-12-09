package com.arpit.airajarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import org.json.JSONObject
import java.util.Calendar

object DeviceContextEngine {

    data class Snapshot(
        val hour: Int,
        val period: String,
        val ringer: String,
        val headphones: Boolean,
        val batteryPct: Int,
        val charging: Boolean,
        val studyBlock: Boolean,
        val isNight: Boolean
    )

    fun capture(ctx: Context): Snapshot {
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val period = when {
            hour in 5..11 -> "morning"
            hour in 12..16 -> "afternoon"
            hour in 17..21 -> "evening"
            else -> "night"
        }

        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringer = when (am?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "SILENT"
            AudioManager.RINGER_MODE_VIBRATE -> "VIBRATE"
            else -> "NORMAL"
        }

        val headphones = try {
            am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any { d ->
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET
            } ?: false
        } catch (_: Exception) { false }

        var pct = 100
        var charging = false
        try {
            val batt = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (batt != null) {
                val lvl = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (lvl >= 0 && scale > 0) pct = (lvl * 100) / scale
                val st = batt.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Exception) {}

        val studyBlock = AiraWidgetProvider.focusActive
        val isNight = hour >= 22 || hour < 6
        return Snapshot(hour, period, ringer, headphones, pct, charging, studyBlock, isNight)
    }

    fun shouldPreferHapticOverSpeech(ctx: Context): Boolean {
        val s = capture(ctx)
        if (s.headphones) return false
        return s.ringer == "SILENT" || s.studyBlock
    }

    fun buildCompactContextLine(ctx: Context): String {
        val s = capture(ctx)
        val ch = if (s.charging) "charging" else "battery"
        val hp = if (s.headphones) "ON" else "OFF"
        val sb = if (s.studyBlock) "ACTIVE" else "OFF"
        return "LiveContext: ${s.period}(${s.hour}h) | ringer=${s.ringer} | headphones=$hp | power=${s.batteryPct}%($ch) | studyBlock=$sb"
    }

    fun toJson(ctx: Context): String {
        val s = capture(ctx)
        return JSONObject().apply {
            put("hour", s.hour)
            put("period", s.period)
            put("ringer", s.ringer)
            put("headphones", s.headphones)
            put("batteryPct", s.batteryPct)
            put("charging", s.charging)
            put("studyBlock", s.studyBlock)
            put("isNight", s.isNight)
            put("preferHaptic", shouldPreferHapticOverSpeech(ctx))
        }.toString()
    }
}
