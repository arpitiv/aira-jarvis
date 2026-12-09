package com.arpit.airajarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AiraBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!FeatureFlags.isEnabled(context, "wake_boot_restore")) return
        if (FeatureFlags.getWakePreset(context) == "off") return
        if (PrivacyPrefs.isGhostModeActive(context)) return
        val svc = Intent(context, AiraCoreService::class.java)
        try { ContextCompat.startForegroundService(context, svc) } catch (_: Exception) {}
    }
}
