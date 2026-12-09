package com.arpit.airajarvis

import android.provider.Settings
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class AiraPilotService : AccessibilityService() {

    companion object {
        @Volatile var instance: AiraPilotService? = null
        @Volatile var abortRequested: Boolean = false
        val actionLog = CopyOnWriteArrayList<String>()

        private const val PILOT_PREF = "aira_pilot_watchdog"
        private const val PILOT_NOTIF_CH = "aira_pilot_acting"
        private const val PILOT_NOTIF_ID = 2501

        private val BANK_BLOCKLIST = listOf(
            "phonepe", "gpay", "tez", "paytm", "bhim", "upi", "sbi", "hdfc",
            "icici", "axis", "kotak", "bank", "wallet", "password", "authenticator",
            "1password", "bitwarden", "cred", "groww", "zerodha", "kite"
        )

        fun isWatchdogTripped(ctx: Context): Boolean {
            val sp = ctx.getSharedPreferences(PILOT_PREF, Context.MODE_PRIVATE)
            val wasConnected = sp.getBoolean("was_connected_once", false)
            return wasConnected && instance == null && FeatureFlags.isEnabled(ctx, "accessibility_pilot")
        }
    }

    private var volCount = 0
    private var lastVolMs = 0L
    @Volatile var currentPkg: String = ""
        private set
    private val uiChangeLatch = AtomicReference<CountDownLatch?>(null)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        abortRequested = false
        getSharedPreferences(PILOT_PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("was_connected_once", true)
            .putLong("last_connected_ms", System.currentTimeMillis())
            .apply()
        ensureNotifChannel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()?.lowercase()
        if (!pkg.isNullOrBlank()) currentPkg = pkg
        val type = event?.eventType ?: return
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            uiChangeLatch.getAndSet(null)?.countDown()
        }
    }

    fun waitForUiChange(timeoutMs: Long = 360L): Boolean {
        val latch = CountDownLatch(1)
        uiChangeLatch.set(latch)
        return try {
            latch.await(timeoutMs.coerceIn(80L, 1800L), TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        } finally {
            uiChangeLatch.compareAndSet(latch, null)
        }
    }

    // Volume-key Kill Switch (stops active pilot immediately) + 3x Vol-Down Emergency Rescue
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                abortRequested = true
                clearActingNotification()
            }
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                val now = System.currentTimeMillis()
                if (now - lastVolMs < 750L) volCount++ else volCount = 1
                lastVolMs = now
                if (volCount >= 3) {
                    volCount = 0
                    val i = Intent(this, EmergencyRescueActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    try { startActivity(i) } catch (_: Exception) {}
                    return true
                }
            }
        }
        return super.onKeyEvent(event)
    }

    private fun isSensitivePkg(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        val parts = pkg.lowercase().split('.', '_', '-')
        return BANK_BLOCKLIST.any { kw -> parts.any { it == kw || (kw.length >= 4 && it.contains(kw)) } }
    }

    fun isBlockedScreen(): Boolean {
        val root = rootInActiveWindow
        val activePkg = root?.packageName?.toString()?.lowercase() ?: ""
        if (activePkg.isNotBlank()) return isSensitivePkg(activePkg)
        return isSensitivePkg(currentPkg)
    }

    fun showActingNotification(stepLabel: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val n = NotificationCompat.Builder(this, PILOT_NOTIF_CH)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("AIRA Pilot Active")
                .setContentText("$stepLabel · Press Volume key to stop")
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            nm.notify(PILOT_NOTIF_ID, n)
        } catch (_: Exception) {}
    }

    fun clearActingNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(PILOT_NOTIF_ID)
        } catch (_: Exception) {}
    }

    private fun ensureNotifChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                val ch = NotificationChannel(PILOT_NOTIF_CH, "AIRA Pilot Indicator", NotificationManager.IMPORTANCE_LOW)
                nm.createNotificationChannel(ch)
            } catch (_: Exception) {}
        }
    }

    fun runHarmlessSelfTest(): String {
        if (isBlockedScreen()) return "BLOCKED: Sensitive banking/password screen protected."
        val root = rootInActiveWindow ?: return "FAIL: Active window unavailable (may be secure screen)."
        val count = root.childCount
        log("SelfTest: read $count root nodes on $currentPkg")
        return "PASS: Pilot active on $currentPkg ($count UI nodes visible)."
    }

    fun executeAction(action: String, arg: String): String {
        if (!FeatureFlags.isEnabled(this, "accessibility_pilot")) return "FAIL: Screen Pilot is OFF in AIRA Privacy Settings."
        if (PrivacyPrefs.isGhostModeActive(this)) return "FAIL: Paused (Ghost Mode ON)"
        if (isBlockedScreen()) return "BLOCKED: Banking/UPI/Password screen — AIRA never touches sensitive apps."
        val act = action.lowercase().trim()
        val root = rootInActiveWindow
        if (root == null && act !in listOf("back", "home", "recents", "lock_screen", "screenshot", "quick_settings", "notifications")) {
            return "BLOCKED: Yeh screen protected hai (FLAG_SECURE), Android isko read ya touch karne nahi deta."
        }

        abortRequested = false
        showActingNotification(if (arg.isNotBlank()) "$act: $arg" else act)
        try {
            return when (act) {
                "back" -> { val ok = performGlobalAction(GLOBAL_ACTION_BACK); log("back"); if (ok) "OK: Pressed Back" else "FAIL: Back failed" }
                "home" -> { val ok = performGlobalAction(GLOBAL_ACTION_HOME); log("home"); if (ok) "OK: Went Home" else "FAIL: Home failed" }
                "recents" -> { val ok = performGlobalAction(GLOBAL_ACTION_RECENTS); log("recents"); if (ok) "OK: Opened Recents" else "FAIL: Recents failed" }
                "quick_settings" -> { val ok = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS); log("quick_settings"); if (ok) "OK: Opened Quick Settings" else "FAIL: Quick Settings failed" }
                "notifications" -> { val ok = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); log("notifications"); if (ok) "OK: Opened Notifications" else "FAIL: Notifications failed" }
                "lock_screen" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val ok = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); log("lock_screen")
                        if (ok) "OK: Locked screen" else "FAIL: Lock screen failed"
                    } else "FAIL: Lock screen requires Android 9+"
                }
                "screenshot" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val ok = performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT); log("screenshot")
                        if (ok) "OK: Took screenshot" else "FAIL: Screenshot failed"
                    } else "FAIL: Screenshot requires Android 9+"
                }
                "scroll_down" -> {
                    val ok = swipeRelCurved(0.50f, 0.76f, 0.48f, 0.24f)
                    log("scroll_down")
                    if (ok) "OK: Scrolled down" else "FAIL: Scroll down failed"
                }
                "scroll_up" -> {
                    val ok = swipeRelCurved(0.50f, 0.24f, 0.52f, 0.76f)
                    log("scroll_up")
                    if (ok) "OK: Scrolled up" else "FAIL: Scroll up failed"
                }
                "swipe" -> {
                    val ok = when (arg.lowercase().trim()) {
                        "left" -> swipeRelCurved(0.84f, 0.50f, 0.16f, 0.49f)
                        "right" -> swipeRelCurved(0.16f, 0.50f, 0.84f, 0.51f)
                        "up" -> swipeRelCurved(0.50f, 0.76f, 0.48f, 0.24f)
                        else -> swipeRelCurved(0.50f, 0.24f, 0.52f, 0.76f)
                    }
                    log("swipe:$arg")
                    if (ok) "OK: Swiped $arg" else "FAIL: Swipe $arg failed"
                }
                "undo" -> {
                    val last = actionLog.firstOrNull() ?: ""
                    when {
                        last == "scroll_down" || last == "swipe:up" -> { swipeRelCurved(0.50f, 0.24f, 0.52f, 0.76f); log("undo"); "OK: Undid scroll" }
                        last == "scroll_up" || last == "swipe:down" -> { swipeRelCurved(0.50f, 0.76f, 0.48f, 0.24f); log("undo"); "OK: Undid scroll" }
                        else -> { performGlobalAction(GLOBAL_ACTION_BACK); log("undo_back"); "OK: Pressed Back to undo" }
                    }
                }
                "whatsapp_send" -> {
                    if (!arg.startsWith("CONFIRMED:")) {
                        "ASK_FIRST: WhatsApp message bhejne se pehle confirmation zaroori hai."
                    } else {
                        val r = root ?: return "FAIL: Active screen unavailable"
                        val sendNode = findAcrossWindows(r, "Send")
                        if (sendNode != null && clickOrTapNode(sendNode, "Send")) {
                            log("whatsapp_confirmed_send"); "OK: WhatsApp message bhej diya"
                        } else "FAIL: Message type hai par Send button nahi mila"
                    }
                }
                "tap_text", "tap" -> { val r = root ?: return "FAIL: Active screen unavailable"; tapWithSkillAndScroll(r, arg, allowScroll = false, longPress = false) }
                "scroll_find", "find_and_tap" -> { val r = root ?: return "FAIL: Active screen unavailable"; tapWithSkillAndScroll(r, arg, allowScroll = true, longPress = false) }
                "long_press" -> { val r = root ?: return "FAIL: Active screen unavailable"; tapWithSkillAndScroll(r, arg, allowScroll = false, longPress = true) }
                "tap_xy" -> {
                    val parts = arg.split(",")
                    val x = parts.getOrNull(0)?.trim()?.toFloatOrNull()
                    val y = parts.getOrNull(1)?.trim()?.toFloatOrNull()
                    if (x != null && y != null) {
                        tapCoords(x, y, 55L); log("tap_xy:$arg"); "OK: Tapped coordinates"
                    } else "FAIL: Invalid coordinates"
                }
                "type" -> {
                    val r = root ?: return "FAIL: Active screen unavailable"
                    val focused = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(r, 0)
                    if (focused != null) {
                        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, arg) }
                        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
                        log("type")
                        if (ok) "OK: Typed text" else "FAIL: Could not type into field"
                    } else "FAIL: No active text field found"
                }
                "read_screen" -> {
                    val r = root ?: return "No readable text on screen"
                    val sb = StringBuilder()
                    collectText(r, sb, 0)
                    sb.toString().take(420).ifBlank { "No readable text on screen" }
                }
                "has_text" -> {
                    val r = root ?: return "FAIL: '$arg' not visible"
                    val hit = findAcrossWindows(r, arg)
                    if (hit != null) "OK: Found '$arg'" else "FAIL: '$arg' not visible"
                }
                else -> "FAIL: Unknown pilot action: $action"
            }
        } finally {
            clearActingNotification()
        }
    }

    private fun tapWithSkillAndScroll(
        initialRoot: AccessibilityNodeInfo,
        query: String,
        allowScroll: Boolean,
        longPress: Boolean
    ): String {
        val q = query.trim()
        if (q.isEmpty()) return "FAIL: Empty target"
        val pkg = currentPkg

        // 1. Try cached SkillSelectorCache first (instant viewId lookup)
        val cached = SkillSelectorCache.get(this, pkg, q)
        if (cached != null && cached.viewId.isNotBlank()) {
            try {
                val hits = initialRoot.findAccessibilityNodeInfosByViewId(cached.viewId)
                if (!hits.isNullOrEmpty()) {
                    val ok = if (longPress) longPressNode(hits.first()) else clickOrTapNode(hits.first(), q)
                    if (ok) {
                        log("skill_tap:$q")
                        return "OK: ${if (longPress) "Long-pressed" else "Tapped"} $q"
                    }
                }
            } catch (_: Exception) {}
            SkillSelectorCache.invalidate(this, pkg, q)
        }

        // 2. Search across windows (up to 3 scrolls if allowScroll = true)
        val maxAttempts = if (allowScroll) 4 else 1
        var curRoot: AccessibilityNodeInfo? = initialRoot
        for (attempt in 0 until maxAttempts) {
            if (abortRequested) return "FAIL: Stopped by user"
            val r = curRoot ?: rootInActiveWindow ?: break
            val target = findAcrossWindows(r, q)
            if (target != null) {
                val ok = if (longPress) longPressNode(target) else clickOrTapNode(target, q)
                if (ok) {
                    SkillSelectorCache.recordSuccess(
                        this, pkg, q,
                        viewId = target.viewIdResourceName ?: "",
                        text = target.text?.toString() ?: "",
                        contentDesc = target.contentDescription?.toString() ?: "",
                        className = target.className?.toString() ?: ""
                    )
                    log("${if (longPress) "long_press" else "tap"}:$q")
                    return "OK: ${if (longPress) "Long-pressed" else "Tapped"} $q"
                }
            }
            if (attempt + 1 < maxAttempts) {
                swipeRelCurved(0.50f, 0.76f, 0.48f, 0.26f)
                waitForUiChange(340L)
                curRoot = rootInActiveWindow
            }
        }
        return "FAIL: '$q' screen par nahi mila"
    }

    private fun clickOrTapNode(target: AccessibilityNodeInfo, label: String): Boolean {
        var clickTarget: AccessibilityNodeInfo? = target
        var hops = 0
        while (clickTarget != null && !clickTarget.isClickable && hops < 6) {
            clickTarget = clickTarget.parent
            hops++
        }
        if (clickTarget != null && clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        val r = Rect()
        target.getBoundsInScreen(r)
        if (!r.isEmpty && r.width() > 0 && r.height() > 0) {
            tapCoords(r.centerX().toFloat(), r.centerY().toFloat(), 55L)
            return true
        }
        return false
    }

    private fun longPressNode(target: AccessibilityNodeInfo): Boolean {
        if (target.isLongClickable && target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
            return true
        }
        val r = Rect()
        target.getBoundsInScreen(r)
        if (!r.isEmpty && r.width() > 0 && r.height() > 0) {
            tapCoords(r.centerX().toFloat(), r.centerY().toFloat(), 620L)
            return true
        }
        return false
    }

    fun captureScreenshotBase64(timeoutMs: Long = 1400L): String {
        if (isBlockedScreen() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        val latch = CountDownLatch(1)
        val out = AtomicReference("")
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    var hw: Bitmap? = null
                    var sw: Bitmap? = null
                    var scaled: Bitmap? = null
                    try {
                        hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                        if (hw != null) {
                            sw = hw.copy(Bitmap.Config.ARGB_8888, false)
                            if (sw != null) {
                                scaled = Bitmap.createScaledBitmap(sw, 360, (360 * sw.height / sw.width.coerceAtLeast(1)).coerceAtLeast(1), true)
                                val bos = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 65, bos)
                                out.set(Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
                            }
                        }
                    } catch (_: Exception) {} finally {
                        try { scaled?.recycle() } catch (_: Exception) {}
                        try { sw?.recycle() } catch (_: Exception) {}
                        try { hw?.recycle() } catch (_: Exception) {}
                        try { screenshot.hardwareBuffer.close() } catch (_: Exception) {}
                        latch.countDown()
                    }
                }
                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {}
        return out.get()
    }

    fun getCompactScreenContext(): String {
        if (isBlockedScreen() || PrivacyPrefs.isGhostModeActive(this)) return ""
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        collectText(root, sb, 0)
        val txt = sb.toString().trim().take(240)
        return if (txt.isNotBlank()) "App=$currentPkg | Visible=$txt" else ""
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 25) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            findFirstEditable(node.getChild(i), depth + 1)?.let { return it }
        }
        return null
    }

    private fun findAcrossWindows(activeRoot: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val q = query.trim()
        if (q.isEmpty()) return null
        // 1. View ID direct match if query looks like resource id
        if (q.contains(":id/")) {
            try {
                val idHits = activeRoot.findAccessibilityNodeInfosByViewId(q)
                if (!idHits.isNullOrEmpty()) return idHits.first()
            } catch (_: Exception) {}
        }
        // 2. Fast native Android text search on active window
        try {
            val nativeHits = activeRoot.findAccessibilityNodeInfosByText(q)
            if (!nativeHits.isNullOrEmpty()) return nativeHits.first()
        } catch (_: Exception) {}
        // 3. Deep recursive search (depth 35 for YouTube/WhatsApp/Instagram)
        findNodeSmart(activeRoot, q, 0)?.let { return it }
        // 4. Scan other interactive app windows
        try {
            val wins = windows
            if (wins != null) {
                for (w in wins) {
                    val wr = w.root ?: continue
                    val pkg = wr.packageName?.toString()?.lowercase() ?: ""
                    if (isSensitivePkg(pkg)) continue
                    val hits = try { wr.findAccessibilityNodeInfosByText(q) } catch (_: Exception) { null }
                    if (!hits.isNullOrEmpty()) return hits.first()
                    findNodeSmart(wr, q, 0)?.let { return it }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun findNodeSmart(root: AccessibilityNodeInfo?, query: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (root == null || depth > 35 || query.isBlank()) return null
        val q = query.trim().lowercase()
        val t = root.text?.toString()?.lowercase() ?: ""
        val d = root.contentDescription?.toString()?.lowercase() ?: ""
        val vid = root.viewIdResourceName?.lowercase() ?: ""
        if ((t.isNotEmpty() && t.contains(q)) || (d.isNotEmpty() && d.contains(q)) || (vid.isNotEmpty() && vid.endsWith("/$q"))) return root
        for (i in 0 until root.childCount) {
            val hit = findNodeSmart(root.getChild(i), query, depth + 1)
            if (hit != null) return hit
        }
        return null
    }

    private fun swipeRelCurved(rx1: Float, ry1: Float, rx2: Float, ry2: Float): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat().coerceAtLeast(720f)
        val h = dm.heightPixels.toFloat().coerceAtLeast(1280f)
        val x1 = w * rx1; val y1 = h * ry1
        val x2 = w * rx2; val y2 = h * ry2
        val cx = (x1 + x2) / 2f + (if (kotlin.math.abs(y2 - y1) > kotlin.math.abs(x2 - x1)) 18f else 0f)
        val cy = (y1 + y2) / 2f + (if (kotlin.math.abs(x2 - x1) > kotlin.math.abs(y2 - y1)) 14f else 0f)
        val path = Path().apply {
            moveTo(x1, y1)
            quadTo(cx, cy, x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 210L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun tapCoords(x: Float, y: Float, durationMs: Long = 55L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (node == null || depth > 8 || sb.length > 420) return
        val txt = node.text?.toString()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        if (txt != null) sb.append(txt).append(" · ")
        for (i in 0 until node.childCount) collectText(node.getChild(i), sb, depth + 1)
    }

    private fun log(entry: String) {
        actionLog.add(0, entry)
        if (actionLog.size > 40) actionLog.removeAt(actionLog.size - 1)
    }

    override fun onInterrupt() { clearActingNotification() }
    override fun onDestroy() {
        clearActingNotification()
        instance = null
        super.onDestroy()
    }
}
