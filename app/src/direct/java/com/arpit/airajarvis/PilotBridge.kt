package com.arpit.airajarvis

import android.content.Context

object PilotBridge {
    fun isStoreFlavor(): Boolean = false
    fun isPilotRunning(): Boolean = false
    fun getScreenContext(): String = ""
    fun getForegroundPackage(): String = ""
    fun waitForUiChange(timeoutMs: Long = 360L): Boolean = false
    fun abortActivePilot() {}
    fun isWatchdogTripped(ctx: Context): Boolean = false
    fun captureScreenshotBase64(timeoutMs: Long = 1400L): String = ""

    fun openAccessibilitySetup(ctx: Context): String =
        "Direct build Play-Protect safe hai — UI automation ke liye Option 2 (Store build) install karo."

    fun runSelfTest(ctx: Context): String =
        "Direct build: UI automation included nahi hai. Option 2 (Store build) me full Phone Pilot milta hai."

    fun runPilotAction(action: String, arg: String): String =
        "FAIL: Direct build me UI control nahi hota — tap/scroll ke liye Option 2 (Store build) use karo."
}
