package com.arpit.airajarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CopyOnWriteArrayList

class AiraPilotService : AccessibilityService() {

    companion object {
        @Volatile var instance: AiraPilotService? = null
        val actionLog = CopyOnWriteArrayList<String>()

        private val BANK_BLOCKLIST = listOf(
            "phonepe", "gpay", "tez", "paytm", "bhim", "upi", "sbi", "hdfc",
            "icici", "axis", "kotak", "bank", "wallet", "password", "authenticator", "1password", "bitwarden"
        )
    }

    private var volCount = 0
    private var lastVolMs = 0L
    @Volatile private var currentPkg = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()?.lowercase() ?: return
        currentPkg = pkg
    }

    // Background & Screen-Off 3x Volume-Down Emergency Rescue Trigger (Power Flavor!)
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.repeatCount == 0) {
            val now = System.currentTimeMillis()
            if (now - lastVolMs < 750L) volCount++ else volCount = 1
            lastVolMs = now
            if (volCount >= 3) {
                volCount = 0
                val i = Intent(this, EmergencyRescueActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(i)
                return true
            }
        }
        return super.onKeyEvent(event)
    }

    private fun isBlockedScreen(): Boolean = BANK_BLOCKLIST.any { currentPkg.contains(it) }

    fun runHarmlessSelfTest(): String {
        if (isBlockedScreen()) return "BLOCKED: Sensitive banking/password screen protected."
        val root = rootInActiveWindow ?: return "FAIL: Active window unavailable (may be secure screen)."
        val count = root.childCount
        actionLog.add(0, "SelfTest: read $count root nodes on $currentPkg")
        return "PASS: Pilot active on $currentPkg ($count UI nodes visible)."
    }

    fun executeAction(action: String, arg: String): String {
        if (!FeatureFlags.isEnabled(this, "accessibility_pilot")) return "Screen Pilot is OFF in AIRA Privacy Settings."
        if (PrivacyPrefs.isGhostModeActive(this)) return "Paused (Ghost Mode ON)"
        if (isBlockedScreen()) return "BLOCKED: Banking/UPI/Password screen — AIRA never touches sensitive apps."
        val root = rootInActiveWindow ?: return "Yeh screen protected hai (FLAG_SECURE), isliye Android AIRA ko ise read ya touch karne nahi deta."

        return when (action.lowercase()) {
            "back" -> { performGlobalAction(GLOBAL_ACTION_BACK); log("back"); "Pressed Back" }
            "home" -> { performGlobalAction(GLOBAL_ACTION_HOME); log("home"); "Went Home" }
            "recents" -> { performGlobalAction(GLOBAL_ACTION_RECENTS); log("recents"); "Opened Recents" }
            "lock_screen" -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); log("lock_screen"); "Locked screen"
                } else "Lock screen requires Android 9+"
            }
            "screenshot" -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT); log("screenshot"); "Took screenshot"
                } else "Screenshot requires Android 9+"
            }
            "scroll_down" -> { swipe(540f, 1500f, 540f, 500f); log("scroll_down"); "Scrolled down" }
            "scroll_up" -> { swipe(540f, 500f, 540f, 1500f); log("scroll_up"); "Scrolled up" }
            "swipe" -> {
                when (arg.lowercase().trim()) {
                    "left" -> { swipe(900f, 1000f, 180f, 1000f); log("swipe_left"); "Swiped left" }
                    "right" -> { swipe(180f, 1000f, 900f, 1000f); log("swipe_right"); "Swiped right" }
                    "up" -> { swipe(540f, 1500f, 540f, 500f); log("swipe_up"); "Swiped up" }
                    else -> { swipe(540f, 500f, 540f, 1500f); log("swipe_down"); "Swiped down" }
                }
            }
            "undo" -> {
                val last = actionLog.firstOrNull() ?: ""
                when {
                    last == "scroll_down" || last == "swipe_up" -> { swipe(540f, 500f, 540f, 1500f); log("undo"); "Undid scroll" }
                    last == "scroll_up" || last == "swipe_down" -> { swipe(540f, 1500f, 540f, 500f); log("undo"); "Undid scroll" }
                    else -> { performGlobalAction(GLOBAL_ACTION_BACK); log("undo_back"); "Pressed Back to undo" }
                }
            }
            "whatsapp_send" -> {
                if (!arg.startsWith("CONFIRMED:")) {
                    "ASK_FIRST: WhatsApp message bhejne se pehle user confirmation zaroori hai."
                } else {
                    val sendNode = findNodeSmart(root, "Send")
                    if (sendNode != null && sendNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        log("whatsapp_confirmed_send"); "WhatsApp message sent (confirmed)."
                    } else "Could not find WhatsApp Send button."
                }
            }
            "tap_text" -> {
                val target = findNodeSmart(root, arg)
                if (target != null) {
                    var clickTarget: AccessibilityNodeInfo? = target
                    var hops = 0
                    while (clickTarget != null && !clickTarget.isClickable && hops < 4) {
                        clickTarget = clickTarget.parent
                        hops++
                    }
                    if (clickTarget != null && clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        log("tap:$arg"); "Tapped $arg"
                    } else {
                        val r = Rect()
                        target.getBoundsInScreen(r)
                        if (!r.isEmpty) {
                            tapCoords(r.centerX().toFloat(), r.centerY().toFloat())
                            log("tap_xy:$arg"); "Tapped $arg"
                        } else "Could not tap '$arg'"
                    }
                } else "Could not find '$arg' on screen"
            }
            "type" -> {
                val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focused != null) {
                    val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, arg) }
                    focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
                    log("type"); "Typed text"
                } else "No active text field found"
            }
            "read_screen" -> {
                val sb = StringBuilder()
                collectText(root, sb, 0)
                sb.toString().take(400).ifBlank { "No readable text on screen" }
            }
            else -> "Unknown pilot action: $action"
        }
    }

    private fun findNodeSmart(root: AccessibilityNodeInfo?, query: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (root == null || depth > 12 || query.isBlank()) return null
        val q = query.trim().lowercase()
        val t = root.text?.toString()?.lowercase() ?: ""
        val d = root.contentDescription?.toString()?.lowercase() ?: ""
        if ((t.isNotEmpty() && t.contains(q)) || (d.isNotEmpty() && d.contains(q))) return root
        for (i in 0 until root.childCount) {
            val hit = findNodeSmart(root.getChild(i), query, depth + 1)
            if (hit != null) return hit
        }
        return null
    }

    private fun tapCoords(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (node == null || depth > 8 || sb.length > 420) return
        val txt = node.text?.toString()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        if (txt != null) sb.append(txt).append(" · ")
        for (i in 0 until node.childCount) collectText(node.getChild(i), sb, depth + 1)
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun log(entry: String) {
        actionLog.add(0, entry)
        if (actionLog.size > 30) actionLog.removeAt(actionLog.size - 1)
    }

    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }
}
