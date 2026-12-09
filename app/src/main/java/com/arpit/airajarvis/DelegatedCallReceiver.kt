package com.arpit.airajarvis

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class DelegatedCallReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_WARN_30S = "com.arpit.airajarvis.DELEGATE_WARN_30S"
        const val ACTION_EXECUTE_CALL = "com.arpit.airajarvis.DELEGATE_EXEC_CALL"
        const val ACTION_CANCEL_TASK = "com.arpit.airajarvis.DELEGATE_CANCEL_TASK"
        const val ACTION_RETRY_CALL = "com.arpit.airajarvis.DELEGATE_RETRY_CALL"
        const val ACTION_FALLBACK_SMS = "com.arpit.airajarvis.DELEGATE_FALLBACK_SMS"
        private const val CH_ID = "aira_delegation_channel"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("task_id", -1L)
        if (id <= 0L) return

        when (intent.action) {
            ACTION_CANCEL_TASK -> {
                TaskDelegationManager.cancelTaskByRecipientOrId(context, id.toString())
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                try { nm?.cancel((id % 50000L).toInt()) } catch (_: Exception) {}
                postStatus(context, "Call Cancelled", "Scheduled call cancel kar diya gaya.")
            }
            ACTION_WARN_30S -> {
                val task = TaskDelegationManager.getTaskById(context, id) ?: return
                if (task.optString("status") != "scheduled") return
                show30sCancelNotification(context, id, task.optString("recipient"), task.optString("message"))
                TaskDelegationManager.scheduleAlarm(context, task, isWarning = false)
            }
            ACTION_EXECUTE_CALL, ACTION_RETRY_CALL -> {
                val task = TaskDelegationManager.getTaskById(context, id) ?: return
                if (task.optString("status") != "scheduled") return
                val recipient = task.optString("recipient")
                val phone = task.optString("phone")
                val msg = task.optString("message")
                val placed = placeDelegatedCall(context, phone)
                if (placed) {
                    TaskDelegationManager.updateTaskStatus(context, id, "placed", "Call placed via TelecomManager (speakerphone mode; Android blocks direct call-stream injection).")
                    val userName = context.getSharedPreferences("aira_core_secure", Context.MODE_PRIVATE).getString("nick", "") ?: ""
                    val intro = if (userName.isNotBlank()) "Namaste, main Aira hoon, $userName ki AI assistant. Unka message hai: $msg"
                                else "Namaste, main Aira hoon, AI assistant. Message hai: $msg"
                    val svc = Intent(context, AiraCoreService::class.java).apply {
                        action = AiraCoreService.ACTION_SPEAK
                        putExtra("spoken_reminder", intro)
                    }
                    try { ContextCompat.startForegroundService(context, svc) } catch (_: Exception) {}
                    postStatus(context, "AIRA Placed Call to $recipient", "Speakerphone ON. Note: Android call-stream injection block karta hai, isliye speaker playback use ho raha hai.")
                } else {
                    if (intent.action == ACTION_EXECUTE_CALL) {
                        postStatus(context, "Call Blocked / Retrying in 5m", "$recipient ko background call OS ne block ki; 5 min me retry ya SMS fallback hoga.")
                        TaskDelegationManager.scheduleAlarm(context, task, isWarning = false, isRetry = true)
                    } else {
                        val smsOk = sendSmsFallback(context, phone, msg)
                        val note = if (smsOk) "SMS fallback sent to $recipient" else "Background call & SMS permission unavailable — tap to send manually."
                        TaskDelegationManager.updateTaskStatus(context, id, if (smsOk) "sms_fallback" else "failed", note)
                        postStatus(context, "AIRA Task Report ($recipient)", note)
                    }
                }
            }
            ACTION_FALLBACK_SMS -> {
                val task = TaskDelegationManager.getTaskById(context, id) ?: return
                val ok = sendSmsFallback(context, task.optString("phone"), task.optString("message"))
                TaskDelegationManager.updateTaskStatus(context, id, if (ok) "sms_fallback" else "failed")
                postStatus(context, "SMS Fallback", if (ok) "Message bhej diya gaya." else "SEND_SMS permission nahi hai.")
            }
        }
    }

    private fun placeDelegatedCall(ctx: Context, phone: String): Boolean {
        if (phone.isBlank()) return false
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.isSpeakerphoneOn = true
            val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return false
            val uri = Uri.fromParts("tel", phone, null)
            val extras = Bundle().apply { putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true) }
            tm.placeCall(uri, extras)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun sendSmsFallback(ctx: Context, phone: String, msg: String): Boolean {
        if (phone.isBlank()) return false
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return try {
                val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
                    putExtra("sms_body", msg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(i)
                true
            } catch (_: Exception) { false }
        }
        return try {
            val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ctx.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION") SmsManager.getDefault()
            }
            sm?.sendTextMessage(phone, null, "[AIRA Assistant] $msg", null, null)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun show30sCancelNotification(ctx: Context, id: Long, recipient: String, msg: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(nm)
        val cancelIntent = Intent(ctx, DelegatedCallReceiver::class.java).apply {
            action = ACTION_CANCEL_TASK
            putExtra("task_id", id)
        }
        val cancelPi = PendingIntent.getBroadcast(ctx, (id % 50000L).toInt(), cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CH_ID)
            .setSmallIcon(R.drawable.ic_aira_tile)
            .setContentTitle("Calling $recipient in 30s…")
            .setContentText("Message: $msg")
            .addAction(0, "CANCEL CALL", cancelPi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        try { nm.notify((id % 50000L).toInt(), n) } catch (_: Exception) {}
    }

    private fun postStatus(ctx: Context, title: String, msg: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(nm)
        val n = NotificationCompat.Builder(ctx, CH_ID)
            .setSmallIcon(R.drawable.ic_aira_tile)
            .setContentTitle(title)
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setAutoCancel(true)
            .build()
        try { nm.notify(2077, n) } catch (_: Exception) {}
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CH_ID, "AIRA Task Delegation", NotificationManager.IMPORTANCE_HIGH))
        }
    }
}
