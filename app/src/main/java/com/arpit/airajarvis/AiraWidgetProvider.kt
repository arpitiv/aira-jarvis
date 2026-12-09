package com.arpit.airajarvis

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AiraWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_W_TALK = "com.arpit.airajarvis.WIDGET_TALK"
        const val ACTION_W_SHUTDOWN = "com.arpit.airajarvis.WIDGET_SHUTDOWN"
        const val ACTION_W_STUDY = "com.arpit.airajarvis.WIDGET_STUDY"

        @Volatile var focusActive = false
        @Volatile var lastWidgetStatus = ""

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, AiraWidgetProvider::class.java))
            if (ids.isEmpty()) return
            for (id in ids) updateWidget(ctx, mgr, id)
        }

        private fun updateWidget(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_aira)
            val nowStr = SimpleDateFormat("hh:mm a · EEE", Locale.getDefault()).format(Date()).uppercase(Locale.getDefault())
            rv.setTextViewText(R.id.wTimeDate, nowStr)
            val cachedWeather = ctx.getSharedPreferences("aira_widget_cache", Context.MODE_PRIVATE)
                .getString("weather_line", "☀ --°C") ?: "☀ --°C"
            rv.setTextViewText(R.id.wWeather, cachedWeather)
            rv.setTextViewText(R.id.wNextAlarm, AiraReminderScheduler.getNextReminderSummary(ctx))

            val live = AiraCoreService.isLiveActive
            rv.setTextViewText(R.id.wBtnSpeak, if (live) "■ STOP LIVE" else "◉ TALK")
            rv.setTextViewText(R.id.wBtnStudy, if (focusActive) "◈ FOCUS · ON" else "◈ STUDY FOCUS")

            val statusLine = when {
                live && AiraCoreService.isMuted -> "● LIVE MUTED · HOME CORE"
                live -> "● LIVE · LISTENING ON HOME"
                lastWidgetStatus.isNotBlank() -> lastWidgetStatus
                PrivacyPrefs.isGhostModeActive(ctx) -> "⏻ ALL SYSTEMS SHUT DOWN"
                else -> try {
                    val db = AiraMemoryDb(ctx)
                    val o = JSONObject(PatternOracleEngine(db).evaluateNow())
                    db.close()
                    val days = o.optInt("daysObserved", 0)
                    if (days < 7) "● STANDBY · LEARNING DAY ${days.coerceAtLeast(1)}/7" else "● ${o.optString("prediction", "AIRA READY")}"
                } catch (_: Exception) {
                    "● STANDBY · LEARNING DAY 1/7"
                }
            }
            rv.setTextViewText(R.id.wStatus, statusLine)

            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            fun broadcastPi(reqCode: Int, act: String): PendingIntent {
                val i = Intent(ctx, AiraWidgetProvider::class.java).apply { action = act }
                return PendingIntent.getBroadcast(ctx, reqCode, i, piFlags)
            }

            // ZERO-OPEN direct home-screen actions
            val talkIntent = Intent(ctx, WidgetVoiceTrampolineActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
            }
            rv.setOnClickPendingIntent(R.id.wBtnSpeak, PendingIntent.getActivity(ctx, 21, talkIntent, piFlags))
            rv.setOnClickPendingIntent(R.id.wBtnShutdown, broadcastPi(22, ACTION_W_SHUTDOWN))
            rv.setOnClickPendingIntent(R.id.wBtnStudy, broadcastPi(23, ACTION_W_STUDY))

            // Opens 3D Meet Aira
            val meetIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("aira_action", "meet3d")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            rv.setOnClickPendingIntent(R.id.wBtnMeet, PendingIntent.getActivity(ctx, 25, meetIntent, piFlags))

            mgr.updateAppWidget(id, rv)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) updateWidget(context, appWidgetManager, id)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_W_TALK -> {
                PrivacyPrefs.setGhostMode(context, false)
                lastWidgetStatus = ""
                val svc = Intent(context, AiraCoreService::class.java).apply {
                    action = if (AiraCoreService.isLiveActive) AiraCoreService.ACTION_STOP else AiraCoreService.ACTION_SPEAK
                }
                try { ContextCompat.startForegroundService(context, svc) } catch (_: Exception) {}
                refreshAll(context)
            }
            ACTION_W_SHUTDOWN -> {
                focusActive = false
                lastWidgetStatus = "⏻ ALL SYSTEMS SHUT DOWN"
                PrivacyPrefs.setGhostMode(context, true)
                try { DeviceController(context, null).setDnd(false) } catch (_: Exception) {}
                val svc = Intent(context, AiraCoreService::class.java).apply {
                    action = AiraCoreService.ACTION_SHUTDOWN_ALL
                }
                try { context.startService(svc) } catch (_: Exception) {}
                refreshAll(context)
            }
            ACTION_W_STUDY -> {
                focusActive = !focusActive
                try { DeviceController(context, null).setDnd(focusActive) } catch (_: Exception) {}
                if (focusActive) {
                    lastWidgetStatus = "◈ STUDY FOCUS ON · DND ACTIVE"
                    try {
                        val db = AiraMemoryDb(context)
                        db.logEvent("study", "widget_focus", "25m")
                        db.close()
                    } catch (_: Exception) {}
                } else {
                    lastWidgetStatus = "● STUDY FOCUS OFF"
                }
                refreshAll(context)
            }
        }
    }
}
