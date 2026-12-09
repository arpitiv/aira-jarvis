package com.arpit.airajarvis

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class AccessibilityDisclosureActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#040812")
        window.navigationBarColor = Color.parseColor("#040812")

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#040812"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(52, 64, 52, 64)
        }

        val badge = TextView(this).apply {
            text = "PROMINENT DISCLOSURE · ACCESSIBILITY API"
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, 14)
        }

        val title = TextView(this).apply {
            text = "Allow AIRA Phone Pilot?"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 20)
        }

        fun section(heading: String, body: String): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#0D1526"))
                setPadding(36, 28, 36, 28)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 20 }
                layoutParams = lp

                addView(TextView(this@AccessibilityDisclosureActivity).apply {
                    text = heading
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#7DD3FC"))
                    setPadding(0, 0, 0, 8)
                })
                addView(TextView(this@AccessibilityDisclosureActivity).apply {
                    text = body
                    textSize = 13f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setLineSpacing(6f, 1.15f)
                })
            }
        }

        root.addView(badge)
        root.addView(title)
        root.addView(section(
            "1. What AIRA Phone Pilot Does",
            "Uses Android AccessibilityService only when you ask AIRA to perform hands-free voice actions (tap, swipe, scroll, type, Back/Home/Recents) and to detect 3x Volume-Down while the screen is off for Emergency Rescue."
        ))
        root.addView(section(
            "2. What Screen Data Is Read",
            "Reads UI element labels and visible text on the active screen ONLY at the moment you trigger a voice action or ask AIRA to read the screen. Never records video, keystrokes, or background messages."
        ))
        root.addView(section(
            "3. Zero-Server Privacy & Your Own Key",
            "AIRA has zero own-server storage. Nothing from your screen is saved to any AIRA server or shared with third parties. Only the commands you explicitly give are sent directly to Google Gemini via your own API key."
        ))
        root.addView(section(
            "4. Banking, UPI & Password Apps Blocked",
            "PhonePe, GPay, Paytm, BHIM, banking apps, wallets, password managers, authenticators, and FLAG_SECURE screens are hard-blocked. AIRA refuses to read or touch them."
        ))
        root.addView(section(
            "5. How to Turn Off Anytime",
            "You can disable this instantly at Android Settings -> Accessibility -> AIRA Phone Pilot (Store) -> OFF, or pause all actions with Ghost Mode inside AIRA."
        ))

        val agreeBtn = Button(this).apply {
            text = "I UNDERSTAND & CONTINUE TO ACCESSIBILITY"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#040812"))
            setBackgroundColor(Color.parseColor("#00E5FF"))
            setPadding(36, 36, 36, 36)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16; bottomMargin = 16 }
            layoutParams = lp
            setOnClickListener {
                getSharedPreferences("aira_core_secure", MODE_PRIVATE).edit()
                    .putLong("pilot_disclosure_accepted_ms", System.currentTimeMillis())
                    .apply()
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) { try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {} }
                finish()
            }
        }

        val cancelBtn = Button(this).apply {
            text = "NOT NOW — KEEP PILOT OFF"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(36, 28, 36, 28)
            gravity = Gravity.CENTER
            setOnClickListener { finish() }
        }

        root.addView(agreeBtn)
        root.addView(cancelBtn)
        scroll.addView(root)
        setContentView(scroll)
    }
}
