package com.arpit.airajarvis

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.core.content.ContextCompat

class WidgetVoiceTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PrivacyPrefs.setGhostMode(this, false)
        AiraWidgetProvider.lastWidgetStatus = ""
        val svc = Intent(this, AiraCoreService::class.java).apply {
            action = if (AiraCoreService.isLiveActive) AiraCoreService.ACTION_STOP else AiraCoreService.ACTION_SPEAK
        }
        try {
            ContextCompat.startForegroundService(this, svc)
        } catch (_: Exception) {}
        AiraWidgetProvider.refreshAll(this)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
