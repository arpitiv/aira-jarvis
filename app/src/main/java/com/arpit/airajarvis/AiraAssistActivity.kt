package com.arpit.airajarvis

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlin.math.sin

class AiraAssistActivity : AppCompatActivity() {

    private var irisView: MiniIrisView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        if (PrivacyPrefs.isGhostModeActive(this) || ActiveScheduleManager.isInShutdownWindow(this)) {
            finish()
            return
        }
        if (FeatureFlags.isEnabled(this, "overlay") && ActiveScheduleManager.shouldAllowLockScreenResponse(this)) {
            val svc = Intent(this, AiraCoreService::class.java).setAction(AiraCoreService.ACTION_SPEAK)
            try { ContextCompat.startForegroundService(this, svc) } catch (_: Exception) {}
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(Color.parseColor("#AA02060D"))
            setPadding(28, 28, 28, 56)
            setOnClickListener { finish() }
        }

        val cardBg = GradientDrawable().apply {
            setColor(Color.parseColor("#08101E"))
            cornerRadius = 44f
            setStroke(2, Color.parseColor("#3800E5FF"))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(36, 30, 36, 28)
            setOnClickListener { /* consume */ }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val iris = MiniIrisView(this).apply {
            layoutParams = LinearLayout.LayoutParams(92, 92).apply { marginEnd = 24 }
        }
        irisView = iris

        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "✦ AIRA · LIVE"
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 13f
            letterSpacing = 0.14f
        }
        val subtitle = TextView(this).apply {
            text = "Listening hands-free… say 'bas' to stop"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11f
        }
        titleCol.addView(title)
        titleCol.addView(subtitle)
        headerRow.addView(iris)
        headerRow.addView(titleCol)

        val input = EditText(this).apply {
            hint = "Or type quick command…"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine(true)
        }

        fun submitQuickText() {
            val q = input.text?.toString()?.trim() ?: return
            if (q.isEmpty()) return
            val router = LocalCommandRouter(this, DeviceController(this, null))
            val local = router.tryHandle(q)
            if (local.handled) {
                subtitle.text = local.reply
                input.setText("")
            } else {
                val svc = Intent(this, AiraCoreService::class.java).apply {
                    action = AiraCoreService.ACTION_TEXT_TURN
                    putExtra("text_turn", q)
                }
                try { ContextCompat.startForegroundService(this, svc) } catch (_: Exception) {}
                subtitle.text = "Sent to AIRA Live…"
                input.setText("")
            }
        }

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { submitQuickText(); true } else false
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 14, 0, 0)
        }
        val sendBtn = Button(this).apply {
            text = "Send"
            setOnClickListener { submitQuickText() }
        }
        val openFull = Button(this).apply {
            text = "Open AIRA"
            setOnClickListener {
                try { startActivity(Intent(this@AiraAssistActivity, MainActivity::class.java)) } catch (_: Exception) {}
                finish()
            }
        }
        val closeBtn = Button(this).apply {
            text = "Close"
            setOnClickListener { finish() }
        }
        row.addView(sendBtn)
        row.addView(openFull)
        row.addView(closeBtn)

        card.addView(headerRow)
        card.addView(input)
        card.addView(row)
        root.addView(card)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        irisView?.setActive(true)
    }

    override fun onPause() {
        irisView?.setActive(false)
        super.onPause()
    }

    private class MiniIrisView(ctx: Context) : View(ctx) {
        private val h = Handler(Looper.getMainLooper())
        private var phase = 0f
        private var active = false
        private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.parseColor("#00E5FF")
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#5500E5FF")
        }
        private val tick = object : Runnable {
            override fun run() {
                if (!active) return
                phase += 0.14f
                invalidate()
                h.postDelayed(this, 33L)
            }
        }

        fun setActive(on: Boolean) {
            active = on
            h.removeCallbacks(tick)
            if (on) h.post(tick)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val baseR = (minOf(width, height) / 2f) - 8f
            val pulse = (sin(phase.toDouble()).toFloat() * 4f)
            canvas.drawCircle(cx, cy, (baseR * 0.52f) + pulse * 0.5f, corePaint)
            canvas.drawCircle(cx, cy, baseR + pulse, outerPaint)
        }
    }
}
