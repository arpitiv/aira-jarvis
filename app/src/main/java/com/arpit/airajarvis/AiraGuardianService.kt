package com.arpit.airajarvis

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class AiraGuardianService : AccessibilityService() {

    companion object {
        @Volatile var isRunning = false

        // HARDCODED ZERO-ACCESS SENSITIVE APP BLOCKLIST (Never monitored!)
        private val SENSITIVE_KEYWORDS = listOf(
            "phonepe", "gpay", "tez", "paytm", "bhim", "upi", "sbi", "hdfc",
            "icici", "axis", "kotak", "bank", "wallet", "password", "keepass",
            "authenticator", "1password", "bitwarden", "settings"
        )

        private val WATCHED_SOCIAL = setOf(
            "com.instagram.android",
            "com.google.android.youtube",
            "com.zhiliaoapp.musically",
            "com.snapchat.android"
        )
    }

    private var currentPkg = ""
    private var sessionStartMs = 0L
    private var lastNudgeMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (PrivacyPrefs.isGhostModeActive(this)) return

        val pkg = event.packageName?.toString()?.lowercase() ?: return
        // Immediately ignore banking, UPI, password & system apps
        if (SENSITIVE_KEYWORDS.any { pkg.contains(it) }) return

        val now = System.currentTimeMillis()
        if (pkg in WATCHED_SOCIAL) {
            if (pkg != currentPkg) {
                currentPkg = pkg
                sessionStartMs = now
            } else {
                val mins = (now - sessionStartMs) / 60000L
                val limitMins = 15L
                if (mins >= limitMins && (now - lastNudgeMs) > 120_000L) {
                    lastNudgeMs = now
                    vibrateGentle()
                    Toast.makeText(this, "⛨ AIRA Guardian: ${mins}m scrolling — time to refocus!", Toast.LENGTH_LONG).show()
                    if (PrivacyPrefs.isEnabled(this, "guard_strict", false)) {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                    }
                }
            }
        } else {
            currentPkg = ""
            sessionStartMs = 0L
        }
    }

    private fun vibrateGentle() {
        try {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(140)
            }
        } catch (_: Exception) {}
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }
}
