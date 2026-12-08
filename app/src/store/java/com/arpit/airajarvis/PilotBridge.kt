package com.arpit.airajarvis

import android.content.Context
import android.content.Intent

object PilotBridge {
    fun isStoreFlavor(): Boolean = true
    fun isPilotRunning(): Boolean = AiraPilotService.instance != null

    fun openAccessibilitySetup(ctx: Context): String {
        val i = Intent(ctx, AccessibilityDisclosureActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        ctx.startActivity(i)
        return "Opened Accessibility Prominent Disclosure"
    }

    fun runSelfTest(ctx: Context): String {
        val svc = AiraPilotService.instance
            ?: return "FAIL: Enable AIRA Phone Pilot first via Privacy -> Enable Phone Pilot (Disclosure)."
        return svc.runHarmlessSelfTest()
    }

    fun runPilotAction(action: String, arg: String): String {
        val svc = AiraPilotService.instance
            ?: return "Pilot not enabled. Open Prominent Disclosure to enable Accessibility."
        return svc.executeAction(action, arg)
    }
}
