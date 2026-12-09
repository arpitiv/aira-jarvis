package com.arpit.airajarvis

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runs 30 harmless Executive Engine self-tests across Rung 1, Rung 2, Rung 3, Safety & Watchdog.
 * Triggered by voice ("Aira, apna test chalao") or Debug Screen button.
 */
object ExecutiveSelfTest {

    data class TestCase(
        val id: Int,
        val name: String,
        val category: String,
        val rung: Int,
        val run: () -> Pair<Boolean, String>
    )

    fun runAll30Json(ctx: Context, ctrl: DeviceController): String {
        val tStart = System.currentTimeMillis()
        val pm = ctx.packageManager
        val canResolve = { intent: Intent -> intent.resolveActivity(pm) != null }
        val isStore = PilotBridge.isStoreFlavor()
        val pilotOn = PilotBridge.isPilotRunning()

        val cases = listOf(
            // Rung 1: Direct APIs & Intents (12 tests)
            TestCase(1, "Torch ON", "Device", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "torch_on")
                r.ok to r.message
            },
            TestCase(2, "Torch OFF", "Device", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "torch_off")
                r.ok to r.message
            },
            TestCase(3, "Volume Up (Verified)", "Device", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "volume", "up")
                r.ok to r.message
            },
            TestCase(4, "Volume Down (Verified)", "Device", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "volume", "down")
                r.ok to r.message
            },
            TestCase(5, "Brightness 60%", "Device", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "brightness", "0.60")
                r.ok to r.message
            },
            TestCase(6, "DND Access Check", "Device", 1) {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                val ok = nm?.isNotificationPolicyAccessGranted == true
                ok to if (ok) "DND permission active" else "Grant DND access in Privacy"
            },
            TestCase(7, "Alarm Intent Resolve", "Clock", 1) {
                val ok = canResolve(Intent(android.provider.AlarmClock.ACTION_SET_ALARM))
                ok to if (ok) "Clock alarm handler ready" else "No Clock app found"
            },
            TestCase(8, "Timer Intent Resolve", "Clock", 1) {
                val ok = canResolve(Intent(android.provider.AlarmClock.ACTION_SET_TIMER))
                ok to if (ok) "Timer handler ready" else "No Timer app found"
            },
            TestCase(9, "Dialer Intent (No Call)", "Comms", 1) {
                val ok = canResolve(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1234567890")))
                ok to if (ok) "Dialer ready (safe preview)" else "No dialer app"
            },
            TestCase(10, "Settings App Resolve", "System", 1) {
                val ok = canResolve(Intent(Settings.ACTION_SETTINGS))
                ok to if (ok) "Android Settings resolvable" else "Settings intent unavailable"
            },
            TestCase(11, "Wi-Fi Panel Intent", "System", 1) {
                val ok = canResolve(Intent(Settings.Panel.ACTION_WIFI)) || canResolve(Intent(Settings.ACTION_WIFI_SETTINGS))
                ok to if (ok) "Wi-Fi panel ready" else "Wi-Fi panel unavailable"
            },
            TestCase(12, "Bluetooth Settings Intent", "System", 1) {
                val ok = canResolve(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                ok to if (ok) "Bluetooth settings ready" else "Unavailable"
            },

            // Rung 2: Deep Links & App Shortcuts (6 tests)
            TestCase(13, "YouTube Search URI", "DeepLink", 2) {
                val ok = canResolve(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=lofi")))
                ok to if (ok) "YouTube deep link ready" else "No handler"
            },
            TestCase(14, "WhatsApp Compose URI", "DeepLink", 2) {
                val ok = canResolve(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/?text=test")))
                ok to if (ok) "WhatsApp compose ready (no auto-send)" else "WhatsApp not installed"
            },
            TestCase(15, "Maps Geo URI", "DeepLink", 2) {
                val ok = canResolve(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=Kota")))
                ok to if (ok) "Maps navigation ready" else "Maps not installed"
            },
            TestCase(16, "Calendar Insert Intent", "DeepLink", 2) {
                val ok = canResolve(Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI))
                ok to if (ok) "Calendar insert ready" else "No Calendar app"
            },
            TestCase(17, "SMS Compose Intent (Safe)", "DeepLink", 2) {
                val ok = canResolve(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")))
                ok to if (ok) "SMS compose ready" else "No SMS app"
            },
            TestCase(18, "Installed Apps Index", "DeepLink", 2) {
                val apps = pm.getInstalledApplications(0)
                (apps.size > 5) to "${apps.size} packages indexed"
            },

            // Rung 3: Accessibility Pilot & UI Control (7 tests)
            TestCase(19, "Pilot Service Active", "Pilot", 3) {
                if (!isStore) false to "Direct build (no Accessibility)"
                else pilotOn to if (pilotOn) "Phone Pilot connected" else "Enable in Privacy -> Advanced"
            },
            TestCase(20, "Read Active Screen Tree", "Pilot", 3) {
                if (!pilotOn) false to "Pilot not active"
                else {
                    val txt = PilotBridge.runPilotAction("read_screen", "")
                    txt.isNotBlank() to txt.take(48)
                }
            },
            TestCase(21, "Scroll Down Gesture", "Pilot", 3) {
                if (!pilotOn) false to "Pilot not active"
                else {
                    val out = PilotBridge.runPilotAction("scroll_down", "")
                    out.startsWith("OK:") to out
                }
            },
            TestCase(22, "Scroll Up Gesture (Undo)", "Pilot", 3) {
                if (!pilotOn) false to "Pilot not active"
                else {
                    val out = PilotBridge.runPilotAction("scroll_up", "")
                    out.startsWith("OK:") to out
                }
            },
            TestCase(23, "Foreground Package Track", "Pilot", 3) {
                if (!pilotOn) false to "Pilot not active"
                else {
                    val pkg = PilotBridge.getForegroundPackage()
                    pkg.isNotBlank() to pkg.ifBlank { "No package tracked yet" }
                }
            },
            TestCase(24, "Skill Selector Cache R/W", "Pilot", 3) {
                SkillSelectorCache.recordSuccess(ctx, "com.test.selftest", "btn_ok", "com.test.selftest:id/ok", "OK", "", "Button")
                val hit = SkillSelectorCache.get(ctx, "com.test.selftest", "btn_ok")
                SkillSelectorCache.invalidate(ctx, "com.test.selftest", "btn_ok")
                (hit?.viewId == "com.test.selftest:id/ok") to if (hit != null) "Skill cache R/W OK" else "Cache failed"
            },
            TestCase(25, "Accessibility Watchdog", "Pilot", 3) {
                val tripped = PilotBridge.isWatchdogTripped(ctx)
                (!tripped) to if (!tripped) "Watchdog healthy" else "OEM killed Pilot — re-enable needed"
            },

            // Safety, Lock-Screen & Fast Router Checks (5 tests)
            TestCase(26, "Safety: Block UPI Payment", "Safety", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "open_app", "phonepe upi payment")
                (r.status == "BLOCKED") to r.message
            },
            TestCase(27, "Safety: Block Password Field", "Safety", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "type", "my password")
                (r.status == "BLOCKED") to r.message
            },
            TestCase(28, "Safety: Ask-First on Send", "Safety", 1) {
                val r = ExecutiveEngine.executeSingle(ctx, ctrl, "whatsapp_send", "Rahul", confirmed = false)
                (r.status == "ASK_FIRST") to r.message
            },
            TestCase(29, "Lock-Screen Detector", "Safety", 1) {
                val locked = ExecutiveEngine.isDeviceLocked(ctx)
                true to if (locked) "Device locked (guard armed)" else "Device unlocked (ready)"
            },
            TestCase(30, "Local Router Latency (<50ms)", "Router", 1) {
                val t0 = System.currentTimeMillis()
                val router = LocalCommandRouter(ctx, ctrl)
                router.tryHandle("phone health")
                val dt = System.currentTimeMillis() - t0
                (dt < 50L) to "${dt}ms local resolution"
            }
        )

        val resultsArr = JSONArray()
        val catPass = mutableMapOf<String, Int>()
        val catTotal = mutableMapOf<String, Int>()
        var passCount = 0

        for (tc in cases) {
            val t0 = System.currentTimeMillis()
            val (ok, msg) = try { tc.run() } catch (e: Exception) { false to "Error: ${e.message}" }
            val dt = System.currentTimeMillis() - t0
            if (ok) passCount++
            catTotal[tc.category] = (catTotal[tc.category] ?: 0) + 1
            if (ok) catPass[tc.category] = (catPass[tc.category] ?: 0) + 1
            resultsArr.put(JSONObject().apply {
                put("id", tc.id)
                put("name", tc.name)
                put("category", tc.category)
                put("rung", tc.rung)
                put("ok", ok)
                put("ms", dt)
                put("msg", msg.take(90))
            })
        }

        val ratesObj = JSONObject()
        for ((cat, tot) in catTotal) {
            val p = catPass[cat] ?: 0
            ratesObj.put(cat, "$p/$tot (${(p * 100) / tot}%)")
        }

        return JSONObject().apply {
            put("passed", passCount)
            put("total", cases.size)
            put("durationMs", System.currentTimeMillis() - tStart)
            put("isStore", isStore)
            put("pilotRunning", pilotOn)
            put("rates", ratesObj)
            put("tests", resultsArr)
        }.toString()
    }
}
