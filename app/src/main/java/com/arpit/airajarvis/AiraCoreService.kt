package com.arpit.airajarvis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

class AiraCoreService : Service() {

    companion object {
        const val TAG_LAT = "AIRA_LAT"
        const val CHANNEL_ID = "aira_core_live_channel"
        const val NOTIF_ID = 2050
        const val ACTION_SPEAK = "com.arpit.airajarvis.CORE_SPEAK"
        const val ACTION_MUTE = "com.arpit.airajarvis.CORE_MUTE"
        const val ACTION_STOP = "com.arpit.airajarvis.CORE_STOP"

        private val LIVE_MODELS = listOf(
            "gemini-2.5-flash-native-audio-preview-12-2025",
            "gemini-live-2.5-flash-native-audio",
            "gemini-2.5-flash-native-audio-preview-09-2025"
        )

        @Volatile var lastLatencyMs: Long = 0L
        @Volatile var isLiveActive: Boolean = false
        @Volatile var isMuted: Boolean = false
        @Volatile var wsConnected: Boolean = false
    }

    interface CoreStateListener {
        fun onStateUpdate(state: String, amplitude: Float, caption: String, latencyMs: Long, uiTrigger: String)
    }

    inner class LocalBinder : Binder() {
        fun getService(): AiraCoreService = this@AiraCoreService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(18, TimeUnit.SECONDS)
        .build()

    lateinit var db: AiraMemoryDb
    lateinit var oracle: PatternOracleEngine
    lateinit var registry: VoiceCommandRegistry
    lateinit var clipCache: AoedeClipCache
    private var porcupine: PorcupineWakeManager? = null
    private lateinit var ctrl: DeviceController
    private lateinit var router: LocalCommandRouter

    private var listener: CoreStateListener? = null
    private var ws: WebSocket? = null
    private var resumptionHandle: String = ""
    private var modelIdx = 0
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var audioTrack: AudioTrack? = null
    private var micThread: Thread? = null
    @Volatile private var recording = false
    @Volatile private var airaSpeaking = false

    private var userSpeechEndMs = 0L
    private var firstAudioLogged = false
    private var lastActivityMs = System.currentTimeMillis()
    private var inBuf = StringBuilder()
    private var outBuf = StringBuilder()

    // Exact 60-second silence timeout (was 35s!)
    private val idleWatchdog = object : Runnable {
        override fun run() {
            if (isLiveActive && !airaSpeaking && (System.currentTimeMillis() - lastActivityMs) > 60_000L) {
                Log.i(TAG_LAT, "60s silence timeout — closing Live WS cleanly")
                stopLiveSession(keepForeground = false)
                return
            }
            if (isLiveActive) mainHandler.postDelayed(this, 4000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        db = AiraMemoryDb(this)
        oracle = PatternOracleEngine(db)
        clipCache = AoedeClipCache(this)
        ctrl = DeviceController(this, null)
        router = LocalCommandRouter(this, ctrl)
        registry = VoiceCommandRegistry(router)
        porcupine = PorcupineWakeManager(this) {
            mainHandler.post { startLiveSession() }
        }
        createNotifChannel()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun setStateListener(l: CoreStateListener?) { listener = l }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SPEAK -> {
                val rem = intent.getStringExtra("spoken_reminder")
                if (!rem.isNullOrBlank()) {
                    clipCache.playOrHaptic("reminder")
                    startLiveSession()
                } else {
                    startLiveSession()
                }
            }
            ACTION_MUTE -> toggleMute()
            ACTION_STOP -> {
                stopLiveSession(keepForeground = false)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    fun saveApiKeyAndNick(key: String, nick: String) {
        getSharedPreferences("aira_core_secure", MODE_PRIVATE).edit()
            .putString("api_key", key.trim())
            .putString("nick", nick.trim())
            .apply()
        clipCache.warmMissingClips(key.trim())
    }

    fun savePorcupineKey(accessKey: String) {
        getSharedPreferences("aira_core_secure", MODE_PRIVATE).edit().putString("pico_key", accessKey.trim()).apply()
        if (accessKey.isNotBlank() && FeatureFlags.isEnabled(this, "wake_word")) {
            porcupine?.start(accessKey.trim())
        } else {
            porcupine?.stop()
        }
    }

    fun saveTrustedContact(num: String) {
        getSharedPreferences("aira_core_secure", MODE_PRIVATE).edit().putString("trusted_sos_num", num.trim()).apply()
    }

    fun getApiKey(): String = getSharedPreferences("aira_core_secure", MODE_PRIVATE).getString("api_key", "") ?: ""
    fun getNick(): String = getSharedPreferences("aira_core_secure", MODE_PRIVATE).getString("nick", "Arpit") ?: "Arpit"

    fun runSelfTestJson(): String {
        val checks = JSONArray()
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val key = getApiKey()
        val hasKey = key.startsWith("AIza") && key.length >= 20
        val trackOk = audioTrack != null || !isLiveActive

        checks.put(if (hasMic) "✓ Mic permission granted" else "❌ Mic permission missing")
        checks.put(if (hasKey) "✓ Gemini API key valid format" else "❌ Gemini API key missing/invalid")
        checks.put(if (wsConnected) "✓ Gemini Live Aoede WS connected" else "⚠ Live WS idle (tap mic to connect)")
        checks.put(if (clipCache.hasClip("ho_gaya")) "✓ Aoede ack clips cached" else "⚠ Caching Aoede clips on first run")
        checks.put(if (porcupine?.isRunning == true) "✓ Porcupine wake-word active" else "○ Wake-word off (add Picovoice key)")

        val status = when {
            !hasMic || !hasKey -> "red"
            wsConnected && trackOk -> "green"
            else -> "amber"
        }
        val label = when (status) {
            "green" -> "LIVE"
            "red" -> "FIX"
            else -> "READY"
        }
        return JSONObject().apply {
            put("status", status)
            put("label", label)
            put("checks", checks)
            put("isStoreBuild", PilotBridge.isStoreFlavor())
            put("isPowerBuild", PilotBridge.isStoreFlavor())
            put("pilotRunning", PilotBridge.isPilotRunning())
        }.toString()
    }

    fun startLiveSession() {
        val t0 = System.currentTimeMillis()
        val key = getApiKey()
        if (key.isBlank()) {
            emitState("need_key", 0f, "Connect Google AI Studio key first", 0L)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            emitState("need_mic", 0f, "Allow microphone permission", 0L)
            return
        }
        if (isLiveActive && ws != null && wsConnected) {
            isMuted = false
            lastActivityMs = System.currentTimeMillis()
            updateNotification("AIRA Live · Listening")
            emitState("listening", 0.25f, "", lastLatencyMs)
            return
        }

        isLiveActive = true
        isMuted = false
        lastActivityMs = System.currentTimeMillis()
        startForeground(NOTIF_ID, buildNotification("AIRA Live · Connecting…"))
        clipCache.playOrHaptic("haan")
        initAudioTrack()
        connectWebSocket(key, t0)
        mainHandler.removeCallbacks(idleWatchdog)
        mainHandler.postDelayed(idleWatchdog, 4000L)
    }

    fun toggleMute(): Boolean {
        isMuted = !isMuted
        updateNotification(if (isMuted) "AIRA Muted" else "AIRA Live · Listening")
        emitState(if (isMuted) "muted" else "listening", 0f, "", lastLatencyMs)
        return isMuted
    }

    fun sendTextTurn(text: String) {
        val t0 = System.currentTimeMillis()
        val res = registry.resolve(text)
        if (res.matched) {
            val dt = System.currentTimeMillis() - t0
            lastLatencyMs = dt
            Log.i(TAG_LAT, "local_cmd_ms=$dt cmd=$text")
            db.logEvent("command", res.actionId.ifBlank { text.take(40) }, text)
            clipCache.playOrHaptic("ho_gaya")
            emitState("executed", 0.4f, res.reply, dt, res.uiTriggerId)
            AiraWidgetProvider.refreshAll(this)
            return
        }
        if (!isLiveActive || !wsConnected) startLiveSession()
        userSpeechEndMs = System.currentTimeMillis()
        firstAudioLogged = false
        lastActivityMs = userSpeechEndMs
        db.logTurn("User", text)
        val payload = JSONObject().apply {
            put("clientContent", JSONObject().apply {
                put("turns", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", text)))
                }))
                put("turnComplete", true)
            })
        }
        ws?.send(payload.toString())
    }

    fun stopLiveSession(keepForeground: Boolean = false) {
        isLiveActive = false
        wsConnected = false
        recording = false
        airaSpeaking = false
        mainHandler.removeCallbacks(idleWatchdog)
        try { ws?.close(1000, "stopped") } catch (_: Exception) {}
        ws = null
        releaseMic()
        try { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.release() } catch (_: Exception) {}
        audioTrack = null
        if (!keepForeground) stopForeground(STOP_FOREGROUND_REMOVE)
        emitState("idle", 0f, "", lastLatencyMs)
    }

    private fun releaseMic() {
        try { aec?.release(); ns?.release(); agc?.release() } catch (_: Exception) {}
        aec = null; ns = null; agc = null
        try { audioRecord?.stop(); audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
    }

    private fun initAudioTrack() {
        try { audioTrack?.release() } catch (_: Exception) {}
        val minBuf = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val b = AudioTrack.Builder()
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
            .setBufferSizeInBytes(minBuf.coerceAtLeast(3840))
            .setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        audioTrack = b.build()
        audioTrack?.play()
    }

    private fun startMicCapture() {
        if (recording) return
        val minBuf = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        try {
            val ar = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                16000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf.coerceAtLeast(1920)
            )
            val sid = ar.audioSessionId
            if (AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
            if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(sid)?.apply { enabled = true }
            if (AutomaticGainControl.isAvailable()) agc = AutomaticGainControl.create(sid)?.apply { enabled = true }
            ar.startRecording()
            audioRecord = ar
            recording = true
        } catch (e: Exception) {
            CrashGuard.recordError(this, "AudioRecord fail: ${e.message}")
            return
        }

        micThread = Thread {
            val chunk = ByteArray(1280) // 40ms @ 16kHz mono
            while (recording && isLiveActive) {
                val read = audioRecord?.read(chunk, 0, chunk.size) ?: 0
                if (read > 0 && !isMuted && wsConnected) {
                    val rms = computeRms(chunk, read)
                    if (rms > 0.08f) {
                        lastActivityMs = System.currentTimeMillis()
                        if (airaSpeaking && rms > 0.22f) {
                            try { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.play() } catch (_: Exception) {}
                            airaSpeaking = false
                        }
                        userSpeechEndMs = System.currentTimeMillis()
                        firstAudioLogged = false
                        emitState("listening", (rms * 2.2f).coerceIn(0f, 1f), "", lastLatencyMs)
                    }
                    val b64 = Base64.encodeToString(chunk, 0, read, Base64.NO_WRAP)
                    val msg = JSONObject().apply {
                        put("realtimeInput", JSONObject().apply {
                            put("mediaChunks", JSONArray().put(JSONObject().apply {
                                put("mimeType", "audio/pcm;rate=16000")
                                put("data", b64)
                            }))
                        })
                    }
                    ws?.send(msg.toString())
                }
            }
        }.apply { start() }
    }

    private fun computeRms(buf: ByteArray, len: Int): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < len) {
            val sample = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toDouble() / 32768.0
            sum += sample * sample
            i += 2
        }
        return sqrt(sum / (len / 2).coerceAtLeast(1)).toFloat()
    }

    private fun connectWebSocket(apiKey: String, startMs: Long) {
        val model = LIVE_MODELS[modelIdx % LIVE_MODELS.size]
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val req = Request.Builder().url(url).build()

        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val recentCtx = db.getRecentHistory(4).joinToString(" | ") { "${it.first}: ${it.second}" }
                val sysPrompt = db.buildUnifiedSystemPrompt(getNick()) +
                    if (recentCtx.isNotBlank()) "\nRecent turns: $recentCtx" else ""
                val setupObj = JSONObject().apply {
                    put("model", "models/$model")
                    put("generationConfig", JSONObject().apply {
                        put("responseModalities", JSONArray().put("AUDIO"))
                        put("speechConfig", JSONObject().apply {
                            put("voiceConfig", JSONObject().apply {
                                put("prebuiltVoiceConfig", JSONObject().put("voiceName", "Aoede"))
                            })
                        })
                    })
                    put("inputAudioTranscription", JSONObject())
                    put("outputAudioTranscription", JSONObject())
                    put("sessionResumption", JSONObject().apply {
                        if (resumptionHandle.isNotBlank()) put("handle", resumptionHandle)
                    })
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", sysPrompt)))
                    })
                }
                webSocket.send(JSONObject().put("setup", setupObj).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) { handleServerJson(text, startMs) }
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) { handleServerJson(bytes.utf8(), startMs) }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                wsConnected = false
                if (isLiveActive) {
                    mainHandler.postDelayed({ if (isLiveActive) connectWebSocket(getApiKey(), System.currentTimeMillis()) }, 600L)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                wsConnected = false
                CrashGuard.recordError(this@AiraCoreService, "Live WS error: ${t.message}")
                if (isLiveActive) {
                    modelIdx++
                    mainHandler.postDelayed({ if (isLiveActive) connectWebSocket(getApiKey(), System.currentTimeMillis()) }, 1200L)
                }
            }
        })
    }

    private fun handleServerJson(raw: String, connectStartMs: Long) {
        try {
            val msg = JSONObject(raw)
            msg.optJSONObject("sessionResumptionUpdate")?.optString("newHandle", "")?.let {
                if (it.isNotBlank()) resumptionHandle = it
            }
            if (msg.has("goAway")) {
                Log.i(TAG_LAT, "Received goAway — silently reconnecting with resumption handle")
                wsConnected = false
                try { ws?.close(1000, "goAway") } catch (_: Exception) {}
                return
            }
            if (msg.has("setupComplete")) {
                wsConnected = true
                val wakeMs = System.currentTimeMillis() - connectStartMs
                lastLatencyMs = wakeMs
                Log.i(TAG_LAT, "wake_to_live_ms=$wakeMs")
                updateNotification("AIRA Live · Listening")
                emitState("listening", 0.25f, "", wakeMs)
                startMicCapture()
                return
            }
            val sc = msg.optJSONObject("serverContent") ?: return

            val inTx = sc.optJSONObject("inputTranscription")?.optString("text", "") ?: ""
            if (inTx.isNotBlank()) {
                lastActivityMs = System.currentTimeMillis()
                inBuf.append(" ").append(inTx)
                val full = inBuf.toString().trim()
                val low = full.lowercase()
                if (low == "bas" || low.endsWith(" bas") || low.contains("stop listening") || low.contains("band karo")) {
                    inBuf.clear()
                    clipCache.playOrHaptic("theek_hai")
                    stopLiveSession(keepForeground = false)
                    return
                }
                val res = registry.resolve(full)
                if (res.matched) {
                    inBuf.clear()
                    db.logEvent("command", res.actionId.ifBlank { full.take(40) }, full)
                    clipCache.playOrHaptic("ho_gaya")
                    emitState("executed", 0.5f, res.reply, lastLatencyMs, res.uiTriggerId)
                }
            }

            val outTx = sc.optJSONObject("outputTranscription")?.optString("text", "") ?: ""
            if (outTx.isNotBlank()) {
                outBuf.append(outTx)
                emitState("speaking", 0.72f, outBuf.toString().takeLast(220), lastLatencyMs)
            }

            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val b64 = parts.getJSONObject(i).optJSONObject("inlineData")?.optString("data", "") ?: ""
                    if (b64.isNotEmpty()) {
                        val pcm = Base64.decode(b64, Base64.DEFAULT)
                        if (!firstAudioLogged && userSpeechEndMs > 0L) {
                            firstAudioLogged = true
                            lastLatencyMs = (System.currentTimeMillis() - userSpeechEndMs).coerceIn(10L, 9999L)
                            Log.i(TAG_LAT, "first_audio_byte_ms=$lastLatencyMs")
                        }
                        airaSpeaking = true
                        lastActivityMs = System.currentTimeMillis()
                        val amp = computeRms(pcm, pcm.size)
                        emitState("speaking", (amp * 3.0f).coerceIn(0.18f, 1f), outBuf.toString().takeLast(220), lastLatencyMs)
                        audioTrack?.write(pcm, 0, pcm.size)
                    }
                }
            }

            if (sc.optBoolean("turnComplete", false)) {
                airaSpeaking = false
                if (inBuf.isNotBlank()) {
                    val spoken = inBuf.toString().trim()
                    if (spoken.length >= 6) db.logTurn("User", spoken)
                    inBuf.clear()
                }
                if (outBuf.isNotBlank()) {
                    db.logTurn("Aira", outBuf.toString().trim())
                    outBuf.clear()
                }
                emitState("listening", 0.15f, "", lastLatencyMs)
            }
        } catch (_: Exception) {}
    }

    private fun emitState(state: String, amp: Float, caption: String, latMs: Long, uiTrigger: String = "") {
        mainHandler.post { listener?.onStateUpdate(state, amp, caption, latMs, uiTrigger) }
    }

    private fun createNotifChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "AIRA Core Voice Engine", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPi = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), flags)
        val speakPi = PendingIntent.getService(this, 2, Intent(this, AiraCoreService::class.java).setAction(ACTION_SPEAK), flags)
        val mutePi = PendingIntent.getService(this, 3, Intent(this, AiraCoreService::class.java).setAction(ACTION_MUTE), flags)
        val stopPi = PendingIntent.getService(this, 4, Intent(this, AiraCoreService::class.java).setAction(ACTION_STOP), flags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_aira_tile)
            .setContentTitle("AIRA OS")
            .setContentText(statusText)
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(0, "Speak", speakPi)
            .addAction(0, if (isMuted) "Unmute" else "Mute", mutePi)
            .addAction(0, "Stop", stopPi)
            .build()
    }

    private fun updateNotification(statusText: String) {
        try { getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(statusText)) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        porcupine?.stop()
        stopLiveSession(keepForeground = false)
        db.close()
        super.onDestroy()
    }
}
