package com.arpit.airajarvis

import android.graphics.Color
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class FakeCallActivity : AppCompatActivity() {

    private var ringtone: Ringtone? = null
    private val handler = Handler(Looper.getMainLooper())
    private var sec = 0
    private var answered = false
    private lateinit var subTxt: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) { setShowWhenLocked(true); setTurnScreenOn(true) }
        window.statusBarColor = Color.parseColor("#050810")
        window.navigationBarColor = Color.parseColor("#050810")

        val caller = intent.getStringExtra("caller") ?: "AIRA"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#050810"))
            setPadding(48, 180, 48, 120)
        }

        val nameTxt = TextView(this).apply {
            text = caller
            textSize = 34f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        subTxt = TextView(this).apply {
            text = "Incoming mobile call…"
            textSize = 15f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        }

        val spacer = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val declineBtn = Button(this).apply {
            text = "Decline"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#DC2626"))
            setPadding(48, 28, 48, 28)
            setOnClickListener { finish() }
        }

        val acceptBtn = Button(this).apply {
            text = "Accept"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#16A34A"))
            setPadding(48, 28, 48, 28)
            setOnClickListener {
                if (!answered) {
                    answered = true
                    stopRing()
                    text = "End Call"
                    setBackgroundColor(Color.parseColor("#DC2626"))
                    startTimer()
                } else {
                    finish()
                }
            }
        }

        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = 28
            marginEnd = 28
        }
        btnRow.addView(declineBtn, lp)
        btnRow.addView(acceptBtn, lp)

        root.addView(nameTxt)
        root.addView(subTxt)
        root.addView(spacer)
        root.addView(btnRow)
        setContentView(root)

        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(this, uri)
            ringtone?.play()
        } catch (_: Exception) {}
    }

    private fun startTimer() {
        handler.post(object : Runnable {
            override fun run() {
                if (!answered) return
                val m = sec / 60
                val s = sec % 60
                subTxt.text = String.format("%02d:%02d", m, s)
                sec++
                handler.postDelayed(this, 1000L)
            }
        })
    }

    private fun stopRing() {
        try { ringtone?.stop() } catch (_: Exception) {}
    }

    override fun onDestroy() {
        answered = false
        handler.removeCallbacksAndMessages(null)
        stopRing()
        super.onDestroy()
    }
}
