package com.arpit.airajarvis

import android.content.Context

object PilotBridge {
    fun isStoreFlavor(): Boolean = false
    fun isPilotRunning(): Boolean = false

    fun openAccessibilitySetup(ctx: Context): String =
        "Direct build has no Accessibility code (Play-Protect-safe for WhatsApp/link sharing). Use Store build for Phone Pilot."

    fun runSelfTest(ctx: Context): String =
        "Direct build (sideload-safe): Accessibility Pilot not included. Install Store build (Indus/Play or ADB) for Full Phone Pilot."

    fun runPilotAction(action: String, arg: String): String =
        "Requires Store build"
}
