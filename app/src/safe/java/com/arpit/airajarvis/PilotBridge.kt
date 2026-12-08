package com.arpit.airajarvis

import android.content.Context

object PilotBridge {
    fun isPowerFlavor(): Boolean = false
    fun isPilotRunning(): Boolean = false
    fun runSelfTest(ctx: Context): String = "Safe build (Play-Protect-safe): Accessibility Pilot disabled. Use Power build via ADB for background phone pilot."
    fun runPilotAction(action: String, arg: String): String = "Requires Power build"
}
