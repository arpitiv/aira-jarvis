package com.arpit.airajarvis

import android.content.Context

object PrivacyPrefs {
    private const val PREF = "aira_jarvis_privacy"

    // Hardcoded Security Wall: Banking, UPI & Password packages are NEVER touched
    val BLOCKED_SENSITIVE_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user", // GPay
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "in.org.npci.upiapp",                     // BHIM
        "com.sbi.lotusintouch",                   // YONO SBI
        "com.snapwork.hdfc",                      // HDFC
        "com.csam.icici.bank.imobile"             // iMobile
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context, key: String, default: Boolean = true): Boolean =
        sp(ctx).getBoolean(key, default)

    fun setEnabled(ctx: Context, key: String, value: Boolean) {
        sp(ctx).edit().putBoolean(key, value).apply()
    }

    // Master Ghost Mode (Pause Everything with optional auto-resume timestamp)
    fun setGhostMode(ctx: Context, enabled: Boolean, durationMs: Long = 0L) {
        val until = if (enabled && durationMs > 0L) System.currentTimeMillis() + durationMs else 0L
        sp(ctx).edit()
            .putBoolean("ghost_mode", enabled)
            .putLong("ghost_until", until)
            .apply()
    }

    fun isGhostModeActive(ctx: Context): Boolean {
        val active = sp(ctx).getBoolean("ghost_mode", false)
        if (!active) return false
        val until = sp(ctx).getLong("ghost_until", 0L)
        if (until > 0L && System.currentTimeMillis() > until) {
            setGhostMode(ctx, false, 0L)
            return false
        }
        return true
    }

    fun saveOfflineNote(ctx: Context, note: String) {
        val list = getOfflineNotes(ctx).toMutableList()
        list.add(0, note.trim())
        if (list.size > 30) list.removeLast()
        sp(ctx).edit().putString("offline_notes", list.joinToString("\n")).apply()
    }

    fun getOfflineNotes(ctx: Context): List<String> {
        val raw = sp(ctx).getString("offline_notes", "") ?: ""
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }
}
