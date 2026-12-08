package com.arpit.airajarvis

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class AiraAssistActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT

        // Immediately wake AiraCoreService live voice!
        if (FeatureFlags.isEnabled(this, "overlay")) {
            val svc = Intent(this, AiraCoreService::class.java).setAction(AiraCoreService.ACTION_SPEAK)
            try { ContextCompat.startForegroundService(this, svc) } catch (_: Exception) {}
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(Color.parseColor("#AA050A14"))
            setPadding(32, 32, 32, 64)
            setOnClickListener { finish() }
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A1324"))
            setPadding(36, 32, 36, 32)
            setOnClickListener { /* consume */ }
        }

        val title = TextView(this).apply {
            text = "✦ AIRA ASSISTANT · LISTENING"
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 13f
        }

        val input = EditText(this).apply {
            hint = "Speak or type quick command…"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val openFull = Button(this).apply {
            text = "Open AIRA OS"
            setOnClickListener {
                startActivity(Intent(this@AiraAssistActivity, MainActivity::class.java))
                finish()
            }
        }
        val closeBtn = Button(this).apply {
            text = "Close"
            setOnClickListener { finish() }
        }
        row.addView(openFull)
        row.addView(closeBtn)

        card.addView(title)
        card.addView(input)
        card.addView(row)
        root.addView(card)
        setContentView(root)
    }
}
