package com.arpit.airajarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

class AoedeClipCache(private val ctx: Context) {

    private val dir = File(ctx.filesDir, "aoede_clips").apply { mkdirs() }
    private val client = OkHttpClient.Builder().readTimeout(12, TimeUnit.SECONDS).build()

    private val clipPrompts = mapOf(
        "haan" to "Say only one warm word: Haan.",
        "haan_bolo" to "Say only two warm Hinglish words: Haan, bolo.",
        "subah" to "Say one short warm Hinglish line: Good morning, batao kya karna hai?",
        "shaam" to "Say one short warm Hinglish line: Shaam ho gayi, Focus Lock on karun?",
        "raat" to "Say one short warm Hinglish line: Raat ho gayi, bolo kya help karun?",
        "ho_gaya" to "Say only two short words: Ho gaya.",
        "ek_second" to "Say only two short words: Ek second.",
        "theek_hai" to "Say only two short words: Theek hai.",
        "alarm" to "Say shortly: Alarm baj raha hai, uth jao.",
        "reminder" to "Say shortly: AIRA reminder time."
    )

    fun pickContextGreetingId(hour: Int): String = when {
        hour in 5..11 -> "subah"
        hour in 17..20 -> "shaam"
        hour >= 21 || hour <= 4 -> "raat"
        else -> "haan_bolo"
    }

    fun getGreetingText(id: String): String = when (id) {
        "subah" -> "Good morning, batao kya karna hai?"
        "shaam" -> "Shaam ho gayi, Focus Lock on karun?"
        "raat" -> "Raat ho gayi, bolo kya help karun?"
        else -> "Haan, bolo."
    }

    fun hasClip(id: String): Boolean {
        val f = File(dir, "$id.pcm")
        return f.exists() && f.length() > 1600L
    }

    fun playOrHaptic(id: String): Boolean {
        val f = File(dir, "$id.pcm")
        if (!f.exists() || f.length() < 1600L) {
            vibrateCue()
            return false
        }
        Thread {
            var track: AudioTrack? = null
            try {
                val bytes = f.readBytes()
                val minBuf = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(24000)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf.coerceAtLeast(4800))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track.play()
                track.write(bytes, 0, bytes.size)
                Thread.sleep((bytes.size / 48L).coerceIn(150L, 2800L))
            } catch (_: Exception) {
                vibrateCue()
            } finally {
                try { track?.stop() } catch (_: Exception) {}
                try { track?.release() } catch (_: Exception) {}
            }
        }.start()
        return true
    }

    fun warmMissingClips(apiKey: String) {
        if (apiKey.isBlank()) return
        val missing = clipPrompts.keys.filter { !hasClip(it) }
        if (missing.isEmpty()) return
        Thread {
            for (id in missing.take(3)) {
                generateSingleClip(apiKey, id, clipPrompts[id] ?: continue)
            }
        }.start()
    }

    private fun generateSingleClip(apiKey: String, id: String, promptText: String) {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val req = Request.Builder().url(url).build()
        val buf = ByteArrayOutputStream()
        var done = false
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setup = JSONObject().apply {
                    put("setup", JSONObject().apply {
                        put("model", "models/gemini-2.5-flash-native-audio-preview-12-2025")
                        put("generationConfig", JSONObject().apply {
                            put("responseModalities", JSONArray().put("AUDIO"))
                            put("speechConfig", JSONObject().apply {
                                put("voiceConfig", JSONObject().apply {
                                    put("prebuiltVoiceConfig", JSONObject().put("voiceName", "Aoede"))
                                })
                            })
                        })
                    })
                }
                webSocket.send(setup.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                parse(webSocket, text)
            }
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                parse(webSocket, bytes.utf8())
            }
            private fun parse(webSocket: WebSocket, raw: String) {
                try {
                    val m = JSONObject(raw)
                    if (m.has("setupComplete")) {
                        val turn = JSONObject().apply {
                            put("clientContent", JSONObject().apply {
                                put("turns", JSONArray().put(JSONObject().apply {
                                    put("role", "user")
                                    put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                                }))
                                put("turnComplete", true)
                            })
                        }
                        webSocket.send(turn.toString())
                        return
                    }
                    val sc = m.optJSONObject("serverContent") ?: return
                    val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val b64 = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data", "") ?: ""
                            if (b64.isNotEmpty()) buf.write(Base64.decode(b64, Base64.DEFAULT))
                        }
                    }
                    if (sc.optBoolean("turnComplete", false)) {
                        if (buf.size() > 1600) File(dir, "$id.pcm").writeBytes(buf.toByteArray())
                        done = true
                        webSocket.close(1000, "cached")
                    }
                } catch (_: Exception) {}
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { done = true }
        })
        val deadline = System.currentTimeMillis() + 9000L
        while (!done && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(150L) } catch (_: Exception) { break }
        }
        try { ws.close(1000, "done") } catch (_: Exception) {}
    }

    fun vibrateCue(ms: Long = 22L) {
        try {
            @Suppress("DEPRECATION")
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try { v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
            } else {
                @Suppress("DEPRECATION")
                try { v.vibrate(ms) } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }
}
