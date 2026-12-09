package com.arpit.airajarvis

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class AiraLiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = IrisEngine()

    inner class IrisEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private var visible = false
        private var t = 0f

        private val pArc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
        }
        private val pCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val pTick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }

        private val drawRunner = object : Runnable {
            override fun run() {
                if (!visible) return
                drawFrame()
                handler.postDelayed(this, 33L)
            }
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(drawRunner)
            if (visible) handler.post(drawRunner)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(drawRunner)
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(drawRunner)
            super.onDestroy()
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            var c: Canvas? = null
            try {
                c = holder.lockCanvas() ?: return
                val w = c.width.toFloat()
                val h = c.height.toFloat()
                val cx = w * 0.5f
                val cy = h * 0.56f
                val r = min(w, h) * 0.27f
                t += 0.032f

                c.drawColor(Color.parseColor("#010308"))

                // Radial Quantum Plasma Core
                pCore.shader = RadialGradient(
                    cx, cy, r * 1.35f,
                    intArrayOf(
                        Color.argb(235, 224, 252, 255),
                        Color.argb(140, 0, 229, 255),
                        Color.argb(55, 124, 58, 237),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.26f, 0.62f, 1f),
                    Shader.TileMode.CLAMP
                )
                c.drawCircle(cx, cy, r * 1.35f, pCore)

                // 48 Radial Corona Bars
                for (i in 0 until 48) {
                    val ang = (i / 48f) * (Math.PI * 2).toFloat() + t * 0.15f
                    val pulse = (sin(i * 0.6f + t * 2.5f) * 0.5f + 0.5f) * (r * 0.28f)
                    val r0 = r * 0.54f
                    val r1 = r0 + r * 0.09f + pulse
                    pTick.color = if (i % 3 == 0) Color.argb(165, 168, 85, 247) else Color.argb(175, 0, 229, 255)
                    c.drawLine(
                        cx + cos(ang) * r0, cy + sin(ang) * r0,
                        cx + cos(ang) * r1, cy + sin(ang) * r1,
                        pTick
                    )
                }

                // Counter-Rotating Orbital Stark Arcs
                pArc.color = Color.argb(170, 0, 229, 255)
                val deg1 = (t * 24f) % 360f
                for (k in 0 until 4) {
                    c.drawArc(cx - r * 1.18f, cy - r * 1.18f, cx + r * 1.18f, cy + r * 1.18f, deg1 + k * 90f, 48f, false, pArc)
                }
                pArc.color = Color.argb(140, 139, 92, 246)
                val deg2 = (-t * 18f) % 360f
                for (k in 0 until 3) {
                    c.drawArc(cx - r * 0.96f, cy - r * 0.96f, cx + r * 0.96f, cy + r * 0.96f, deg2 + k * 120f, 65f, false, pArc)
                }
            } catch (_: Exception) {
            } finally {
                if (c != null) try { holder.unlockCanvasAndPost(c) } catch (_: Exception) {}
            }
        }
    }
}
