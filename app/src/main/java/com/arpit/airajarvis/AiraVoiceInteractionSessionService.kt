package com.arpit.airajarvis

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

class AiraVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AiraSession(this)

    private class AiraSession(private val ctx: Context) : VoiceInteractionSession(ctx) {
        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            try {
                val i = Intent(ctx, AiraAssistActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                ctx.startActivity(i)
            } catch (_: Exception) {
            } finally {
                hide()
            }
        }
    }
}
