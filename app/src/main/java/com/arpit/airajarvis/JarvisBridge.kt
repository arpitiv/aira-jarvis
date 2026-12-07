package com.arpit.airajarvis

import android.webkit.JavascriptInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class JarvisBridge(
    private val router: LocalCommandRouter,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit
) {
    @JavascriptInterface
    fun isJarvisApk(): Boolean = true

    @JavascriptInterface
    fun runCommand(commandText: String): Boolean {
        val res = router.tryHandle(commandText)
        if (res.handled) {
            scope.launch(Dispatchers.Main) { onStatus(res.reply) }
        }
        return res.handled
    }
}
