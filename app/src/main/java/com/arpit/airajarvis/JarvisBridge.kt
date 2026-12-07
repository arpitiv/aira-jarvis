package com.arpit.airajarvis

import android.webkit.JavascriptInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class JarvisBridge(
    private val router: LocalCommandRouter,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onFakeCall: (String) -> Unit,
    private val onOpenPrivacy: () -> Unit,
    private val onOpenGuardian: () -> Unit,
    private val onGhostChanged: (Boolean) -> Unit
) {
    @JavascriptInterface
    fun isJarvisApk(): Boolean = true

    @JavascriptInterface
    fun getApkVersion(): String = "1.0.0"

    @JavascriptInterface
    fun isGuardianActive(): Boolean = AiraGuardianService.isRunning

    @JavascriptInterface
    fun runCommand(commandText: String): Boolean {
        val low = commandText.lowercase()
        if (low.contains("fake call") || low.contains("rescue call")) {
            scope.launch(Dispatchers.Main) { onFakeCall("Mom") }
            return true
        }
        val res = router.tryHandle(commandText)
        if (res.handled) {
            scope.launch(Dispatchers.Main) { onStatus(res.reply) }
        }
        return res.handled
    }

    @JavascriptInterface
    fun triggerFakeCall(caller: String) {
        scope.launch(Dispatchers.Main) { onFakeCall(caller.ifBlank { "Mom" }) }
    }

    @JavascriptInterface
    fun openPrivacyCenter() {
        scope.launch(Dispatchers.Main) { onOpenPrivacy() }
    }

    @JavascriptInterface
    fun openGuardianSettings() {
        scope.launch(Dispatchers.Main) { onOpenGuardian() }
    }

    @JavascriptInterface
    fun setGhostMode(on: Boolean) {
        scope.launch(Dispatchers.Main) { onGhostChanged(on) }
    }
}
