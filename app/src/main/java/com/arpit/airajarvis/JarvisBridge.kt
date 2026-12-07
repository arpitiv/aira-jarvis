package com.arpit.airajarvis

import android.content.ClipboardManager
import android.content.Context
import android.webkit.JavascriptInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class JarvisBridge(
    private val ctx: Context,
    private val router: LocalCommandRouter,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onSpeak: (String) -> Unit,
    private val onMuteBeep: () -> Unit,
    private val onFakeCall: (String) -> Unit,
    private val onOpenPrivacy: () -> Unit,
    private val onOpenExternal: (String) -> Unit,
    private val onOpenWallpaper: () -> Unit,
    private val onGhostChanged: (Boolean) -> Unit
) {
    @JavascriptInterface
    fun isJarvisApk(): Boolean = true

    @JavascriptInterface
    fun getApkVersion(): String = "1.1.0"

    @JavascriptInterface
    fun isGuardianActive(): Boolean = false

    @JavascriptInterface
    fun speak(text: String) {
        scope.launch(Dispatchers.Main) { onSpeak(text) }
    }

    @JavascriptInterface
    fun muteBeepBriefly() {
        scope.launch(Dispatchers.Main) { onMuteBeep() }
    }

    @JavascriptInterface
    fun openLiveWallpaper() {
        scope.launch(Dispatchers.Main) { onOpenWallpaper() }
    }

    @JavascriptInterface
    fun getClipboardText(): String {
        return try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    @JavascriptInterface
    fun openExternalUrl(url: String) {
        scope.launch(Dispatchers.Main) { onOpenExternal(url) }
    }

    @JavascriptInterface
    fun runCommand(commandText: String): Boolean {
        val low = commandText.lowercase()
        if (low.contains("fake call") || low.contains("rescue call")) {
            scope.launch(Dispatchers.Main) { onFakeCall("Mom") }
            return true
        }
        val res = router.tryHandle(commandText)
        if (res.handled) {
            scope.launch(Dispatchers.Main) {
                onStatus(res.reply)
                onSpeak(res.reply)
            }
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
    fun setGhostMode(on: Boolean) {
        scope.launch(Dispatchers.Main) { onGhostChanged(on) }
    }
}
