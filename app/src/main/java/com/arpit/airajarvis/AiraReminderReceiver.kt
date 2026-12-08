package com.arpit.airajarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AiraReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val msg = intent.getStringExtra("reminder_text") ?: "AIRA reminder time!"
        val svc = Intent(context, AiraCoreService::class.java).apply {
            action = AiraCoreService.ACTION_SPEAK
            putExtra("spoken_reminder", msg)
        }
        try { ContextCompat.startForegroundService(context, svc) } catch (_: Exception) {}
    }
}
