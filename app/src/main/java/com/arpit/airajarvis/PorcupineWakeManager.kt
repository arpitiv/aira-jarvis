package com.arpit.airajarvis

import android.graphics.Path
import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineManager
import android.content.Context
import android.util.Log
import java.io.File

class PorcupineWakeManager(
    private val ctx: Context,
    private val onWakeDetected: () -> Unit
) {
    private var manager: PorcupineManager? = null
    @Volatile var isRunning = false
        private set

    fun start(accessKey: String, customPpnPath: String = ""): String {
        stop()
        if (accessKey.isBlank()) return "Add free Picovoice AccessKey in Privacy settings"
        return try {
            val builder = PorcupineManager.Builder().setAccessKey(accessKey.trim())
            val ppn = File(customPpnPath)
            if (customPpnPath.isNotBlank() && ppn.exists()) {
                builder.setKeywordPath(ppn.absolutePath)
            } else {
                builder.setKeyword(Porcupine.BuiltInKeyword.JARVIS)
            }
            manager = builder.build(ctx) { _ ->
                Log.i("AIRA_LAT", "Porcupine wake-word triggered!")
                onWakeDetected()
            }
            manager?.start()
            isRunning = true
            "Wake-word active"
        } catch (e: Exception) {
            CrashGuard.recordError(ctx, "Porcupine start error: ${e.message}")
            isRunning = false
            "Wake-word failed: ${e.message}"
        }
    }

    fun stop() {
        try { manager?.stop(); manager?.delete() } catch (_: Exception) {}
        manager = null
        isRunning = false
    }
}
