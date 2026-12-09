package com.arpit.airajarvis

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit

class ProactiveCheckinWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    companion object {
        private const val WORK_NAME = "aira_proactive_checkin"
        private const val CHANNEL_ID = "aira_checkin_channel"
        private const val NOTIF_ID = 2099

        fun syncSchedule(ctx: Context, enabled: Boolean) {
            try {
                val wm = WorkManager.getInstance(ctx.applicationContext)
                if (!enabled) {
                    wm.cancelUniqueWork(WORK_NAME)
                    return
                }
                val req = PeriodicWorkRequestBuilder<ProactiveCheckinWorker>(4, TimeUnit.HOURS).build()
                wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
            } catch (_: Exception) {
            }
        }
    }

    override fun doWork(): Result {
        val ctx = applicationContext
        if (!FeatureFlags.isEnabled(ctx, "proactive_checkin")) return Result.success()
        if (PrivacyPrefs.isGhostModeActive(ctx)) return Result.success()

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour >= 23 || hour < 7) return Result.success()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return Result.success()
        }

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return Result.success()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "AIRA Check-Ins", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }

        val msg = when {
            hour < 12 -> "Good morning — ready for a quick study plan or voice briefing?"
            hour < 17 -> "Midday check-in — hydration break & next focus block ready."
            else -> "Evening wrap-up — tap to review today's goals with AIRA."
        }

        val openIntent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            ctx, 2099, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_aira_tile)
            .setContentTitle("AIRA")
            .setContentText(msg)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        try { nm.notify(NOTIF_ID, notif) } catch (_: Exception) {}
        return Result.success()
    }
}
