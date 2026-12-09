package com.arpit.airajarvis

import android.content.Context
import android.content.Intent

object PilotBridge {
    fun isStoreFlavor(): Boolean = true
    fun isPilotRunning(): Boolean = AiraPilotService.instance != null
    fun getScreenContext(): String = AiraPilotService.instance?.getCompactScreenContext() ?: ""
    fun getForegroundPackage(): String = AiraPilotService.instance?.currentPkg ?: ""
    fun waitForUiChange(timeoutMs: Long = 360L): Boolean = AiraPilotService.instance?.waitForUiChange(timeoutMs) ?: false
    fun abortActivePilot() { AiraPilotService.abortRequested = true; AiraPilotService.instance?.clearActingNotification() }
    fun isWatchdogTripped(ctx: Context): Boolean = AiraPilotService.isWatchdogTripped(ctx)
    fun captureScreenshotBase64(timeoutMs: Long = 1400L): String = AiraPilotService.instance?.captureScreenshotBase64(timeoutMs) ?: ""

    fun openAccessibilitySetup(ctx: Context): String {
        val i = Intent(ctx, AccessibilityDisclosureActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        ctx.startActivity(i)
        return "Opened Accessibility Prominent Disclosure"
    }

    fun runSelfTest(ctx: Context): String {
        val svc = AiraPilotService.instance
            ?: return "FAIL: Enable AIRA Phone Pilot first via Privacy -> Advanced & System -> Phone Pilot."
        return svc.runHarmlessSelfTest()
    }

    fun runPilotAction(action: String, arg: String): String {
        val svc = AiraPilotService.instance
            ?: return "FAIL: Phone Pilot ON nahi hai — Privacy me jaake Accessibility ON karo."
        return svc.executeAction(action, arg)
    }
}
