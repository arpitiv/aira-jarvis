package com.arpit.airajarvis

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class AiraWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE_GHOST = "com.arpit.airajarvis.ACTION_TOGGLE_GHOST"

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, AiraWidgetProvider::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                updateWidget(ctx, mgr, id)
            }
        }

        private fun updateWidget(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_aira)
            val paused = PrivacyPrefs.isGhostModeActive(ctx)
            val lat = AiraCoreService.lastLatencyMs; val st = when { paused -> "GHOST MODE"; AiraCoreService.isLiveActive -> "LIVE · ${lat}MS"; lat > 0 -> "READY · ${lat}MS"; else -> "ONLINE · 0MS" }; rv.setTextViewText(R.id.wStatus, st)
            rv.setTextViewText(R.id.wBtnGhost, if (paused) "▶" else "⏸")

            val speakIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("aira_action", "speak")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val meetIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("aira_action", "meet3d")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val ghostIntent = Intent(ctx, AiraWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_GHOST
            }

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            rv.setOnClickPendingIntent(R.id.wBtnSpeak, PendingIntent.getActivity(ctx, 11, speakIntent, flags))
            rv.setOnClickPendingIntent(R.id.wBtnMeet, PendingIntent.getActivity(ctx, 12, meetIntent, flags))
            rv.setOnClickPendingIntent(R.id.wBtnGhost, PendingIntent.getBroadcast(ctx, 13, ghostIntent, flags))
            mgr.updateAppWidget(id, rv)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) updateWidget(context, appWidgetManager, id)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE_GHOST) {
            val cur = PrivacyPrefs.isGhostModeActive(context)
            PrivacyPrefs.setGhostMode(context, !cur, 0L)
            refreshAll(context)
        }
    }
}
