package com.arpit.airajarvis

import android.content.Context

object PilotBridge {
    fun isPowerFlavor(): Boolean = true
    fun isPilotRunning(): Boolean = AiraPilotService.instance != null
    fun runSelfTest(ctx: Context): String {
        val svc = AiraPilotService.instance ?: return "FAIL: Enable AIRA Phone Pilot in Android Accessibility Settings first."
        return svc.runHarmlessSelfTest()
    }
    fun runPilotAction(action: String, arg: String): String {
        val svc = AiraPilotService.instance ?: return "Pilot not enabled in Accessibility Settings"
        return svc.executeAction(action, arg)
    }
}
