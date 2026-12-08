package com.arpit.airajarvis

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AiraWidgetProvider : AppWidgetProvider() {

    companion object {
        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, AiraWidgetProvider::class.java))
            if (ids.isEmpty()) return
            for (id in ids) updateWidget(ctx, mgr, id)
        }

        private fun updateWidget(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_aira)
            val nowStr = SimpleDateFormat("hh:mm a · EEE d MMM", Locale.getDefault()).format(Date())
            rv.setTextViewText(R.id.wTimeDate, nowStr)

            val paused = PrivacyPrefs.isGhostModeActive(ctx)
            val statusLine = if (paused) {
                "Ghost Mode ON · Mic Paused"
            } else {
                try {
                    val db = AiraMemoryDb(ctx)
                    val o = JSONObject(PatternOracleEngine(db).evaluateNow())
                    db.close()
                    val days = o.optInt("daysObserved", 0)
                    if (days < 7) "Learning · Day ${days.coerceAtLeast(1)} of 7" else o.optString("prediction", "AIRA Ready")
                } catch (_: Exception) {
                    "Learning · Day 1 of 7"
                }
            }
            rv.setTextViewText(R.id.wStatus, statusLine)

            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val speakIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("aira_action", "speak")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val meetIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("aira_action", "meet3d")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            rv.setOnClickPendingIntent(R.id.wBtnSpeak, PendingIntent.getActivity(ctx, 11, speakIntent, piFlags))
            rv.setOnClickPendingIntent(R.id.wBtnMeet, PendingIntent.getActivity(ctx, 12, meetIntent, piFlags))
            mgr.updateAppWidget(id, rv)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) updateWidget(context, appWidgetManager, id)
    }
}
