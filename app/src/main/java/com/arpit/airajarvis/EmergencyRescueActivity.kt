package com.arpit.airajarvis

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class EmergencyRescueActivity : AppCompatActivity() {

    private var timer: CountDownTimer? = null
    private lateinit var countTxt: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) { setShowWhenLocked(true); setTurnScreenOn(true) }
        window.statusBarColor = Color.parseColor("#18050A")
        window.navigationBarColor = Color.parseColor("#18050A")

        val trustedNum = getSharedPreferences("aira_core_secure", MODE_PRIVATE)
            .getString("trusted_sos_num", "")?.trim() ?: ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#18050A"))
            setPadding(56, 80, 56, 80)
        }

        val title = TextView(this).apply {
            text = "🆘 AIRA EMERGENCY RESCUE"
            textSize = 20f
            setTextColor(Color.parseColor("#FDA4AF"))
            gravity = Gravity.CENTER
        }

        countTxt = TextView(this).apply {
            text = "5"
            textSize = 64f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 24)
        }

        val info = TextView(this).apply {
            text = if (trustedNum.isNotEmpty())
                "Launching Rescue Call + Trusted Contact ($trustedNum)…"
            else
                "Launching Incoming Call (AIRA)…"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }

        val cancelBtn = Button(this).apply {
            text = "✕ CANCEL (I AM SAFE)"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#334155"))
            setPadding(48, 30, 48, 30)
            setOnClickListener {
                timer?.cancel()
                finish()
            }
        }

        root.addView(title)
        root.addView(countTxt)
        root.addView(info)
        root.addView(cancelBtn)
        setContentView(root)

        vibratePulse()
        timer = object : CountDownTimer(5000L, 1000L) {
            override fun onTick(ms: Long) {
                countTxt.text = ((ms / 1000L) + 1L).toString()
                vibratePulse()
            }
            override fun onFinish() {
                if (trustedNum.isNotEmpty()) {
                    try {
                        val sms = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$trustedNum")).apply {
                            putExtra("sms_body", "SOS from AIRA: Please call me right now, I need help.")
                        }
                        startActivity(sms)
                    } catch (_: Exception) {}
                }
                startActivity(Intent(this@EmergencyRescueActivity, FakeCallActivity::class.java).putExtra("caller", "AIRA"))
                finish()
            }
        }.start()
    }

    private fun vibratePulse() {
        try {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try { v.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
            } else {
                @Suppress("DEPRECATION")
                try { v.vibrate(120) } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }
}
