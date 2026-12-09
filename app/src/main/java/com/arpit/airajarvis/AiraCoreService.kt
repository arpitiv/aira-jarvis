package com.arpit.airajarvis

import android.content.Context
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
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
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

class AiraCoreService : Service() {

    companion object {
        const val TAG_LAT = "AIRA_LAT"
        const val CHANNEL_ID = "aira_core_live"
        const val NOTIF_ID = 2050
        const val ACTION_SPEAK = "com.arpit.airajarvis.CORE_SPEAK"
        const val ACTION_MUTE = "com.arpit.airajarvis.CORE_MUTE"
        const val ACTION_STOP = "com.arpit.airajarvis.CORE_STOP"
        const val ACTION_SHUTDOWN_ALL = "com.arpit.airajarvis.CORE_SHUTDOWN_ALL"
        const val ACTION_TEXT_TURN = "com.arpit.airajarvis.CORE_TEXT_TURN"

        private val LIVE_MODELS = listOf(
            "gemini-2.5-flash-native-audio-preview-12-2025",
            "gemini-2.5-flash-native-audio-preview-09-2025"
        )

        @Volatile var isRunning = false
        @Volatile var isLiveActive = false
        @Volatile var isMuted = false
        @Volatile var lastLatencyMs = 0L
    }

    interface CoreStateListener {
        fun onStateUpdate(state: String, amplitude: Float, caption: String, latencyMs: Long, uiTrigger: String)
    }

    inner class LocalBinder : Binder() {
        fun getService(): AiraCoreService = this@AiraCoreService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val localExecPool = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    lateinit var db: AiraMemoryDb
    lateinit var oracle: PatternOracleEngine
    lateinit var ctrl: DeviceController
    lateinit var registry: VoiceCommandRegistry
    lateinit var localRouter: LocalCommandRouter
    @Volatile private var lastLocalExecMs = 0L
    @Volatile private var turnLocalDispatched = false
    lateinit var clipCache: AoedeClipCache
    private var porcupine: PorcupineWakeManager? = null

    private var listener: CoreStateListener? = null
    private var ws: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var micThread: Thread? = null
    private var playThread: Thread? = null
    private val playQueue = LinkedBlockingQueue<ByteArray>(256)
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null

    @Volatile private var recording = false
    @Volatile private var playing = false
    @Volatile private var wsConnected = false
    @Volatile private var airaSpeaking = false
    @Volatile private var modelIdx = 0
    private var useBackupKey = false
    private var pendingBootGreetId: String? = null
    @Volatile private var pendingTextTurn: String? = null
    @Volatile private var wsRetryCount = 0
    @Volatile private var userSpeechEndMs = 0L
    @Volatile private var firstAudioLogged = false
    @Volatile private var lastActivityMs = 0L
    @Volatile private var resumptionHandle = ""
    private val inBuf = StringBuffer()
    private val outBuf = StringBuffer()

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                localExecPool.execute {
                    try {
                        val res = ExecutiveEngine.resumePendingAfterUnlock(this@AiraCoreService, ctrl)
                        if (res != null) {
                            emitState(if (res.ok) "executed" else "listening", 0.6f, res.message, res.durationMs)
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private val idleWatchdog = object : Runnable {
        override fun run() {
            if (!isLiveActive) return
            val idleMs = System.currentTimeMillis() - lastActivityMs
            if (idleMs >= 60_000L && !airaSpeaking) {
                stopLiveSession(keepForeground = false)
                return
            }
            mainHandler.postDelayed(this, 4000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        db = AiraMemoryDb(this)
        oracle = PatternOracleEngine(db)
        ctrl = DeviceController(this, null)
        localRouter = LocalCommandRouter(this, ctrl)
        try {
            val unlockFilter = IntentFilter(Intent.ACTION_USER_PRESENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(unlockReceiver, unlockFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(unlockReceiver, unlockFilter)
            }
        } catch (_: Exception) {}
        registry = VoiceCommandRegistry(localRouter)
        clipCache = AoedeClipCache(this)
        createNotifChannel()

        val picoKey = getSharedPreferences("aira_core_secure", MODE_PRIVATE).getString("pico_key", "") ?: ""
        porcupine = PorcupineWakeManager(this) {
            mainHandler.post {
                if (!isLiveActive && !PrivacyPrefs.isGhostModeActive(this) && !ActiveScheduleManager.isInShutdownWindow(this)) {
                    startLiveSession()
                }
            }
        }
        if (picoKey.isNotBlank() && FeatureFlags.isEnabled(this, "wake_word")) {
            porcupine?.start(picoKey)
        }
        ProactiveCheckinWorker.syncSchedule(this, FeatureFlags.isEnabled(this, "proactive_checkin"))
    }

    private fun startForegroundCompat(notif: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {
            try { startForeground(NOTIF_ID, notif) } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun setStateListener(l: CoreStateListener?) { listener = l }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SPEAK -> {
                val rem = intent.getStringExtra("spoken_reminder")
                if (!rem.isNullOrBlank()) {
                    startForegroundCompat(buildNotification("AIRA Reminder: $rem"))
                    clipCache.playOrHaptic("reminder")
                    emitState("speaking", 0.6f, rem, lastLatencyMs)
                } else {
                    startLiveSession()
                }
            }
            ACTION_TEXT_TURN -> {
                val txt = intent.getStringExtra("text_turn") ?: ""
                if (txt.isNotBlank()) {
                    if (!isLiveActive) startLiveSession()
                    mainHandler.postDelayed({ sendTextTurn(txt) }, 450L)
                }
            }
            ACTION_MUTE -> toggleMute()
            ACTION_STOP -> {
                stopLiveSession(keepForeground = false)
                AiraWidgetProvider.refreshAll(this)
            }
            ACTION_SHUTDOWN_ALL -> {
                porcupine?.stop()
                stopLiveSession(keepForeground = false)
                AiraWidgetProvider.refreshAll(this)
                stopSelf()
            }
            else -> startForegroundCompat(buildNotification("AIRA Core Ready"))
        }
        return START_STICKY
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

    fun saveBackupApiKey(backupKey: String) {
        val clean = backupKey.trim()
        getSharedPreferences("aira_core_secure", MODE_PRIVATE).edit().putString("backup_api_key", clean).apply()
        if (clean.isBlank()) useBackupKey = false
    }

    fun getApiKey(): String = getSharedPreferences("aira_core_secure", MODE_PRIVATE).getString("api_key", "") ?: ""
    fun getBackupApiKey(): String = getSharedPreferences("aira_core_secure", MODE_PRIVATE).getString("backup_api_key", "") ?: ""

    fun getActiveApiKey(): String {
        val primary = getApiKey()
        val backup = getBackupApiKey()
        if (useBackupKey && backup.isNotBlank()) return backup
        return primary.ifBlank { backup }
    }

    private fun computeReturnGapHint(): String {
        val sp = getSharedPreferences("aira_core_secure", MODE_PRIVATE)
        val prev = sp.getLong("last_seen_ms", 0L)
        val now = System.currentTimeMillis()
        sp.edit().putLong("last_seen_ms", now).apply()
        if (prev <= 0L) return ""
        val mins = (now - prev) / 60000L
        return when {
            mins >= 360 -> " | Continuity: User returned after ${mins / 60} hours; keep greeting warm and natural."
            mins >= 25 -> " | Continuity: User returned after $mins minutes."
            else -> ""
        }
    }
    fun getNick(): String = getSharedPreferences("aira_core_secure", MODE_PRIVATE).getString("nick", "Friend") ?: "Friend"

    fun runSelfTestJson(): String {
        val checks = JSONArray()
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val key = getApiKey()
        val hasKey = key.startsWith("AIza") && key.length >= 20
        val trackOk = audioTrack != null || !isLiveActive

        checks.put(if (hasMic) "✓ Mic permission granted" else "❌ Mic permission missing")
        checks.put(if (hasKey) "✓ Gemini API key valid format" else "❌ Gemini API key missing/invalid")
        checks.put(if (wsConnected) "✓ Gemini Live Aoede WS + 14 Tools active" else "⚠ Live WS idle (tap mic to connect)")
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

    fun shouldSkipSpokenGreeting(fromNotification: Boolean): Boolean {
        if (fromNotification) return true
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null) {
                if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return true
                if (am.isMusicActive) return true
                val mode = am.mode
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE) return true
            }
        } catch (_: Exception) {}
        val sp = getSharedPreferences("aira_core_secure", MODE_PRIVATE)
        val lastGreet = sp.getLong("last_boot_greet_ms", 0L)
        if (lastGreet > 0L && (System.currentTimeMillis() - lastGreet) < 10 * 60 * 1000L) return true
        return false
    }

    @JvmOverloads
    fun startLiveSession(fromBoot: Boolean = false, fromNotification: Boolean = false) {
        val t0 = System.currentTimeMillis()
        val key = getActiveApiKey()
        if (key.isBlank()) {
            emitState("need_key", 0f, "Connect Google AI Studio key first", 0L)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            emitState("need_mic", 0f, "Allow microphone permission", 0L)
            return
        }
        if (isLiveActive && ws != null) {
            isMuted = false
            lastActivityMs = System.currentTimeMillis()
            if (wsConnected) {
                updateNotification("AIRA Live · Listening")
                emitState("listening", 0.25f, "", lastLatencyMs)
                AiraWidgetProvider.refreshAll(this)
            }
            return
        }

        isLiveActive = true
        isMuted = false
        airaSpeaking = false
        lastActivityMs = System.currentTimeMillis()
        startForegroundCompat(buildNotification("AIRA Live · Connecting…"))
        var bootCaption = "Connecting to AIRA…"
        if (fromBoot) {
            val hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val greetId = clipCache.pickContextGreetingId(hr)
            val greetText = clipCache.getGreetingText(greetId)
            if (shouldSkipSpokenGreeting(fromNotification)) {
                clipCache.vibrateCue(18L)
                bootCaption = greetText
                pendingBootGreetId = null
            } else {
                getSharedPreferences("aira_core_secure", MODE_PRIVATE).edit()
                    .putLong("last_boot_greet_ms", System.currentTimeMillis()).apply()
                clipCache.vibrateCue(16L)
                if (clipCache.hasClip(greetId)) {
                    clipCache.playOrHaptic(greetId)
                    pendingBootGreetId = null
                } else {
                    pendingBootGreetId = greetId
                }
                bootCaption = greetText
            }
        } else {
            pendingBootGreetId = null
        }
        emitState("listening", 0.15f, bootCaption, lastLatencyMs)
        AiraWidgetProvider.refreshAll(this)
        initAudioPlayer()
        connectWebSocket(key, t0)
        mainHandler.removeCallbacks(idleWatchdog)
        mainHandler.postDelayed(idleWatchdog, 4000L)
    }

    fun toggleMute(): Boolean {
        isMuted = !isMuted
        updateNotification(if (isMuted) "AIRA Muted" else "AIRA Live · Listening")
        emitState(if (isMuted) "muted" else "listening", 0f, "", lastLatencyMs)
        AiraWidgetProvider.refreshAll(this)
        return isMuted
    }

    fun sendTextTurn(text: String) {
        if (text.isBlank()) return
        lastActivityMs = System.currentTimeMillis()
        val res = registry.resolve(text)
        if (res.matched) {
            db.logEvent("command", res.actionId.ifBlank { text.take(40) }, text)
            emitState("executed", 0.5f, res.reply, lastLatencyMs, res.uiTriggerId)
            if (wsConnected && ws != null) {
                val ackTurn = JSONObject().apply {
                    put("clientContent", JSONObject().apply {
                        put("turns", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().put(JSONObject().put("text", "Confirm briefly in 3 Hinglish words: ${res.reply}")))
                        }))
                        put("turnComplete", true)
                    })
                }
                ws?.send(ackTurn.toString())
            } else {
                clipCache.playOrHaptic("ho_gaya")
            }
            return
        }
        if (!wsConnected || ws == null) {
            pendingTextTurn = text
            if (!isLiveActive) startLiveSession()
            return
        }
        userSpeechEndMs = System.currentTimeMillis()
        firstAudioLogged = false
        val turn = JSONObject().apply {
            put("clientContent", JSONObject().apply {
                put("turns", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", text)))
                }))
                put("turnComplete", true)
            })
        }
        ws?.send(turn.toString())
    }

    fun stopLiveSession(keepForeground: Boolean = false) {
        isLiveActive = false
        wsConnected = false
        airaSpeaking = false
        mainHandler.removeCallbacks(idleWatchdog)
        releaseMic()
        releaseAudioPlayer()
        try { ws?.close(1000, "User stopped") } catch (_: Exception) {}
        ws = null
        emitState("idle", 0f, "", lastLatencyMs)
        AiraWidgetProvider.refreshAll(this)
        if (!keepForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            updateNotification("AIRA Core Paused")
        }
    }

    private fun releaseMic() {
        recording = false
        try { micThread?.interrupt() } catch (_: Exception) {}
        micThread = null
        try { ns?.release(); agc?.release() } catch (_: Exception) {}
        ns = null; agc = null
        try { audioRecord?.stop(); audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
    }

    private fun initAudioPlayer() {
        releaseAudioPlayer()
        playQueue.clear()
        val minBuf = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val smoothBuf = (minBuf * 2).coerceAtLeast(8192)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(24000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(smoothBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track
        playing = true

        playThread = Thread {
            while (playing && isLiveActive) {
                try {
                    val pcm = playQueue.poll(140, TimeUnit.MILLISECONDS)
                    if (pcm != null && pcm.isNotEmpty()) {
                        airaSpeaking = true
                        audioTrack?.write(pcm, 0, pcm.size)
                    } else if (airaSpeaking) {
                        airaSpeaking = false
                        emitState("listening", 0.15f, "", lastLatencyMs)
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {}
            }
        }.apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun flushAudioPlayer() {
        playQueue.clear()
        airaSpeaking = false
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (_: Exception) {}
    }

    private fun releaseAudioPlayer() {
        playing = false
        playQueue.clear()
        try { playThread?.interrupt() } catch (_: Exception) {}
        playThread = null
        try { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.stop(); audioTrack?.release() } catch (_: Exception) {}
        audioTrack = null
    }

    private fun startMicCapture() {
        if (recording) return
        val minBuf = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        try {
            val ar = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                16000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minBuf * 2).coerceAtLeast(4096)
            )
            val sid = ar.audioSessionId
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
            val chunk = ByteArray(1280)
            while (recording && isLiveActive) {
                val read = audioRecord?.read(chunk, 0, chunk.size) ?: 0
                if (read > 0 && !isMuted && wsConnected) {
                    val rms = computeRms(chunk, read)
                    if (airaSpeaking && rms < 0.14f) continue

                    if (rms > 0.05f) {
                        lastActivityMs = System.currentTimeMillis()
                        userSpeechEndMs = System.currentTimeMillis()
                        firstAudioLogged = false
                        if (!airaSpeaking) {
                            emitState("listening", (rms * 2.2f).coerceIn(0.1f, 1f), "", lastLatencyMs)
                        }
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

    private fun buildLiveToolsArray(): JSONArray {
        fun decl(name: String, desc: String, props: Map<String, Pair<String, String>>, req: List<String> = emptyList()): JSONObject {
            val pObj = JSONObject()
            for ((k, v) in props) {
                pObj.put(k, JSONObject().put("type", v.first).put("description", v.second))
            }
            val schema = JSONObject().put("type", "OBJECT").put("properties", pObj)
            if (req.isNotEmpty()) schema.put("required", JSONArray(req))
            return JSONObject().put("name", name).put("description", desc).put("parameters", schema)
        }

        val decls = JSONArray().apply {
            put(decl("open_app", "Open Android app", mapOf("app_name" to ("STRING" to "App name")), listOf("app_name")))
            put(decl("play_youtube", "Play/search YouTube", mapOf("query" to ("STRING" to "Query")), listOf("query")))
            put(decl("play_spotify", "Play/search Spotify", mapOf("query" to ("STRING" to "Query")), listOf("query")))
            put(decl("google_search", "Search Google", mapOf("query" to ("STRING" to "Query")), listOf("query")))
            put(decl("make_call", "Call a contact name or phone number", mapOf("phone" to ("STRING" to "Contact name or number")), listOf("phone")))
            put(decl("send_whatsapp", "Send WhatsApp msg", mapOf("target" to ("STRING" to "Name/number"), "message" to ("STRING" to "Text")), listOf("message")))
            put(decl("set_flashlight", "Toggle torch", mapOf("on" to ("BOOLEAN" to "On/off")), listOf("on")))
            put(decl("set_volume", "Volume up/down/mute/max", mapOf("action" to ("STRING" to "Action")), listOf("action")))
            put(decl("set_alarm", "Set alarm", mapOf("hour" to ("INTEGER" to "0-23"), "minute" to ("INTEGER" to "0-59"), "label" to ("STRING" to "Label")), listOf("hour")))
            put(decl("set_timer", "Set timer mins", mapOf("minutes" to ("INTEGER" to "Mins"), "label" to ("STRING" to "Label")), listOf("minutes")))
            put(decl("toggle_dnd", "Toggle DND/Focus", mapOf("on" to ("BOOLEAN" to "On/off")), listOf("on")))
            put(decl("open_settings_panel", "Open wifi/bluetooth/brightness", mapOf("panel" to ("STRING" to "Panel")), listOf("panel")))
            put(decl("pilot_action", "Screen tap_text/type/scroll_down/scroll_up/back/home/recents/lock_screen/screenshot/read_screen", mapOf("action" to ("STRING" to "Action"), "text" to ("STRING" to "Text")), listOf("action")))
            put(decl("execute_plan", "Run a multi-step phone plan JSON locally with verification: {steps:[{action,target,expected_result,fallback}]}", mapOf("plan_json" to ("STRING" to "JSON step plan")), listOf("plan_json")))
            put(decl("open_aira_screen", "Open meet3d/world/hub/privacy/study", mapOf("screen" to ("STRING" to "Screen")), listOf("screen")))
        }
        return JSONArray().put(JSONObject().put("functionDeclarations", decls))
    }

    private fun executeToolCall(name: String, args: JSONObject): String {
        db.logEvent("tool", name, args.toString().take(80))
        return when (name) {
            "open_app" -> ExecutiveEngine.executeSingle(this, ctrl, "open_app", args.optString("app_name", "")).message
            "play_youtube" -> ExecutiveEngine.executeSingle(this, ctrl, "youtube_search", args.optString("query", "")).message
            "play_spotify" -> ExecutiveEngine.executeSingle(this, ctrl, "spotify_search", args.optString("query", "")).message
            "google_search" -> ctrl.googleSearch(args.optString("query", ""))
            "make_call" -> ctrl.dialNumber(args.optString("phone", ""))
            "send_whatsapp" -> ExecutiveEngine.executeSingle(this, ctrl, "whatsapp_compose", args.optString("target", ""), args.optString("message", "")).message
            "set_flashlight" -> ExecutiveEngine.executeSingle(this, ctrl, if (args.optBoolean("on", true)) "torch_on" else "torch_off").message
            "set_volume" -> ExecutiveEngine.executeSingle(this, ctrl, "volume", args.optString("action", "up")).message
            "set_alarm" -> ExecutiveEngine.executeSingle(this, ctrl, "set_alarm", "${args.optInt("hour", 7)}:${args.optInt("minute", 0)}", args.optString("label", "AIRA Alarm")).message
            "set_timer" -> ExecutiveEngine.executeSingle(this, ctrl, "set_timer", args.optInt("minutes", 25).toString(), args.optString("label", "AIRA Focus Timer")).message
            "toggle_dnd" -> ExecutiveEngine.executeSingle(this, ctrl, if (args.optBoolean("on", true)) "dnd_on" else "dnd_off").message
            "open_settings_panel" -> ExecutiveEngine.executeSingle(this, ctrl, "open_settings_panel", args.optString("panel", "wifi")).message
            "pilot_action" -> {
                val res = ExecutiveEngine.executeSingle(this, ctrl, args.optString("action", ""), args.optString("text", ""))
                "${res.status} (Rung ${res.rung}, ${res.durationMs}ms): ${res.message}"
            }
            "execute_plan" -> {
                val res = ExecutiveEngine.executePlanJson(this, ctrl, args.optString("plan_json", "{}"))
                "${res.status} (Rung ${res.rung}, ${res.stepsDone}/${res.stepsTotal}, ${res.durationMs}ms): ${res.message}"
            }
            "open_aira_screen" -> {
                val scr = args.optString("screen", "").lowercase()
                val trigger = when {
                    scr.contains("3d") || scr.contains("meet") -> "sfNodeMeet"
                    scr.contains("world") -> "sfNodeWorld"
                    scr.contains("hub") -> "sfNodeControl"
                    scr.contains("priv") -> "sfNodeGuardian"
                    scr.contains("study") -> "sfOpenStudyBtn"
                    else -> ""
                }
                if (trigger.isNotEmpty()) emitState("executed", 0.5f, "Opening $scr", lastLatencyMs, trigger)
                "Opened $scr"
            }
            else -> "Unknown tool: $name"
        }
    }

    private fun connectWebSocket(apiKey: String, startMs: Long) {
        val model = LIVE_MODELS[modelIdx % LIVE_MODELS.size]
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val req = Request.Builder().url(url).build()
        try { ws?.close(1000, "reconnect") } catch (_: Exception) {}
        ws = null

        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== ws) return
                val recentCtx = db.getRecentHistory(4).joinToString(" | ") { "${it.first}: ${it.second}" }
                val toolHint = " Call matching tool immediately for any phone action. HONESTY: Never say 'ho gaya'/'done' unless tool succeeded; report real errors in 1 short Hinglish line. Reply fast in 3-6 natural Hinglish words."
                val gapHint = computeReturnGapHint()
                val screenHint = if (FeatureFlags.isEnabled(this@AiraCoreService, "screen_awareness") && PilotBridge.isStoreFlavor() && PilotBridge.isPilotRunning()) {
                    val sc = PilotBridge.getScreenContext()
                    if (sc.isNotBlank()) " | Screen: $sc" else ""
                } else ""
                val sysPrompt = db.buildUnifiedSystemPrompt(getNick()) + toolHint + gapHint + screenHint + (if (recentCtx.isNotBlank()) " | Recent: $recentCtx" else "")
                val setupObj = JSONObject().apply {
                    put("model", "models/$model")
                    put("generationConfig", JSONObject().apply {
                        put("responseModalities", JSONArray().put("AUDIO"))
                        put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                        put("speechConfig", JSONObject().apply {
                            put("voiceConfig", JSONObject().apply {
                                put("prebuiltVoiceConfig", JSONObject().put("voiceName", "Aoede"))
                            })
                        })
                    })
                    put("tools", buildLiveToolsArray())
                    put("realtimeInputConfig", JSONObject().apply {
                        put("automaticActivityDetection", JSONObject().apply {
                            put("disabled", false)
                            put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                            put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                            put("prefixPaddingMs", 140)
                            put("silenceDurationMs", 150)
                        })
                    })
                    put("contextWindowCompression", JSONObject().apply {
                        put("triggerTokens", 12000)
                        put("slidingWindow", JSONObject().put("targetTokens", 5000))
                    })
                    put("inputAudioTranscription", JSONObject())
                    put("outputAudioTranscription", JSONObject())
                    if (resumptionHandle.isNotBlank()) {
                        put("sessionResumption", JSONObject().put("handle", resumptionHandle))
                    }
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", sysPrompt)))
                    })
                }
                webSocket.send(JSONObject().put("setup", setupObj).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) { handleServerJson(text, startMs) }
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) { handleServerJson(bytes.utf8(), startMs) }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== ws) return
                wsConnected = false
                if (code != 1000 && reason.isNotBlank()) {
                    CrashGuard.recordError(this@AiraCoreService, "Live WS closed ($code): $reason")
                }
                if (isLiveActive) {
                    if (code == 1007 || code == 1008 || code == 1011) {
                        resumptionHandle = ""
                        modelIdx++
                        if (getBackupApiKey().isNotBlank()) {
                            useBackupKey = !useBackupKey
                            emitState("listening", 0.15f, if (useBackupKey) "Switched to Backup API Key…" else "Reconnecting Primary Key…", lastLatencyMs)
                        }
                    }
                    wsRetryCount++
                    if (wsRetryCount > 6) {
                        stopLiveSession(keepForeground = false)
                        emitState("idle", 0f, "Offline · Tap mic to reconnect", lastLatencyMs)
                        return
                    }
                    val delayMs = (650L * (1L shl (wsRetryCount - 1).coerceAtMost(4))).coerceAtMost(12000L)
                    mainHandler.postDelayed({ if (isLiveActive) connectWebSocket(getActiveApiKey(), System.currentTimeMillis()) }, delayMs)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== ws) return
                wsConnected = false
                CrashGuard.recordError(this@AiraCoreService, "Live WS error: ${t.message}")
                if (isLiveActive) {
                    resumptionHandle = ""
                    modelIdx++
                    if (getBackupApiKey().isNotBlank()) {
                        useBackupKey = !useBackupKey
                    }
                    wsRetryCount++
                    if (wsRetryCount > 6) {
                        stopLiveSession(keepForeground = false)
                        emitState("idle", 0f, "Offline · Tap mic to reconnect", lastLatencyMs)
                        return
                    }
                    val delayMs = (1000L * (1L shl (wsRetryCount - 1).coerceAtMost(4))).coerceAtMost(15000L)
                    emitState("listening", 0.1f, if (useBackupKey) "Switching to Backup Key…" else "Reconnecting (${wsRetryCount}/6)…", lastLatencyMs)
                    mainHandler.postDelayed({ if (isLiveActive) connectWebSocket(getActiveApiKey(), System.currentTimeMillis()) }, delayMs)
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
                wsConnected = false
                try { ws?.close(1000, "goAway") } catch (_: Exception) {}
                return
            }
            if (msg.has("setupComplete")) {
                wsConnected = true
                wsRetryCount = 0
                val queuedTxt = pendingTextTurn
                pendingTextTurn = null
                if (!queuedTxt.isNullOrBlank()) {
                    mainHandler.post { if (wsConnected) sendTextTurn(queuedTxt) }
                }
                val gId = pendingBootGreetId
                pendingBootGreetId = null
                if (!gId.isNullOrBlank()) {
                    val gTxt = clipCache.getGreetingText(gId)
                    mainHandler.postDelayed({
                        if (wsConnected) sendTextTurn("Greet the user right now in your warm Aoede voice with ONLY this one short line and nothing else: $gTxt")
                    }, 120L)
                }
                val wakeMs = System.currentTimeMillis() - connectStartMs
                lastLatencyMs = wakeMs
                Log.i(TAG_LAT, "wake_to_live_ms=$wakeMs")
                updateNotification("AIRA Live · Listening")
                emitState("listening", 0.25f, "AIRA Ready — bolo!", wakeMs)
                AiraWidgetProvider.refreshAll(this)
                startMicCapture()
                return
            }

            val tc = msg.optJSONObject("toolCall")
            if (tc != null) {
                val calls = tc.optJSONArray("functionCalls")
                if (calls != null && calls.length() > 0) {
                    val responses = JSONArray()
                    for (i in 0 until calls.length()) {
                        val fc = calls.optJSONObject(i) ?: continue
                        val id = fc.optString("id", "c$i")
                        val name = fc.optString("name", "")
                        val args = fc.optJSONObject("args") ?: JSONObject()
                        turnLocalDispatched = true
                        val recentlyHandledLocally = (System.currentTimeMillis() - lastLocalExecMs) < 2200L
                        val result = if (recentlyHandledLocally && name in listOf("play_youtube", "make_call", "send_whatsapp", "open_app", "set_flashlight", "set_volume", "pilot_action")) {
                            "Already executed instantly on-device"
                        } else {
                            try { executeToolCall(name, args) } catch (e: Exception) { "FAIL: ${e.message}" }
                        }
                        emitState("executed", 0.6f, result, lastLatencyMs)
                        responses.put(JSONObject().apply {
                            put("id", id)
                            put("name", name)
                            put("response", JSONObject().put("result", result))
                        })
                    }
                    ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)).toString())
                }
                return
            }

            val sc = msg.optJSONObject("serverContent") ?: return

            if (sc.optBoolean("interrupted", false)) {
                flushAudioPlayer()
                outBuf.setLength(0)
                turnLocalDispatched = false
                emitState("listening", 0.25f, "", lastLatencyMs)
                return
            }

            val inTx = sc.optJSONObject("inputTranscription")?.optString("text", "") ?: ""
            if (inTx.isNotBlank()) {
                lastActivityMs = System.currentTimeMillis()
                inBuf.append(" ").append(inTx)
                val full = inBuf.toString().trim()
                val low = full.lowercase()
                if (low == "bas" || low.endsWith(" bas") || low.contains("बस") || low.contains("stop listening") || low.contains("band karo") || low.contains("बंद करो")) {
                    inBuf.setLength(0)
                    turnLocalDispatched = false
                    stopLiveSession(keepForeground = false)
                    clipCache.playOrHaptic("theek_hai")
                    return
                }
                // Fire unambiguous instant commands immediately on transcript arrival (zero wait for Gemini!)
                if (!turnLocalDispatched && full.length >= 5 && (System.currentTimeMillis() - lastLocalExecMs) > 650L) {
                    val isInstantCmd = Regex("(scroll down|scroll up|neeche scroll|upar scroll|go back|back karo|go home|home screen|screenshot|lock screen|torch on|torch off|flashlight on|flashlight off|volume up|volume down|recents|undo karo|apna test chalao|नीचे स्क्रॉल|ऊपर स्क्रॉल|पीछे जाओ|होम स्क्रीन|स्क्रीनशॉट|टॉर्च)").containsMatchIn(low)
                    if (isInstantCmd) {
                        turnLocalDispatched = true
                        localExecPool.execute {
                            try {
                                val r = localRouter.tryHandle(full)
                                if (r.handled) {
                                    lastLocalExecMs = System.currentTimeMillis()
                                    emitState("executed", 0.65f, r.reply, 20L)
                                } else {
                                    turnLocalDispatched = false
                                }
                            } catch (_: Exception) { turnLocalDispatched = false }
                        }
                    }
                }
            }

            val outTx = sc.optJSONObject("outputTranscription")?.optString("text", "") ?: ""
            if (outTx.isNotBlank()) {
                tryEarlyLocalDispatch()
                outBuf.append(outTx)
                emitState("speaking", 0.72f, outBuf.toString().takeLast(220), lastLatencyMs)
            }

            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                tryEarlyLocalDispatch()
                for (i in 0 until parts.length()) {
                    val b64 = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data", "") ?: ""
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
                        while (playQueue.size >= 40) { playQueue.poll() }
                        playQueue.offer(pcm)
                    }
                }
            }

            if (sc.optBoolean("turnComplete", false)) {
                if (playQueue.isEmpty()) {
                    airaSpeaking = false
                    emitState("listening", 0.15f, "", lastLatencyMs)
                }
                if (inBuf.isNotBlank()) {
                    val spoken = inBuf.toString().trim()
                    if (spoken.length >= 4) {
                        db.logTurn("User", spoken)
                        if (!turnLocalDispatched && (System.currentTimeMillis() - lastLocalExecMs) > 700L) {
                            turnLocalDispatched = true
                            localExecPool.execute {
                                try {
                                    val r = localRouter.tryHandle(spoken)
                                    if (r.handled) {
                                        lastLocalExecMs = System.currentTimeMillis()
                                        emitState("executed", 0.65f, r.reply, 25L)
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    }
                    inBuf.setLength(0)
                }
                turnLocalDispatched = false
                if (outBuf.isNotBlank()) {
                    db.logTurn("Aira", outBuf.toString().trim())
                    outBuf.setLength(0)
                }
            }
        } catch (_: Exception) {}
    }

    private fun tryEarlyLocalDispatch() {
        if (turnLocalDispatched) return
        val spoken = inBuf.toString().trim()
        if (spoken.length < 4) return
        turnLocalDispatched = true
        if ((System.currentTimeMillis() - lastLocalExecMs) <= 700L) return
        localExecPool.execute {
            try {
                val r = localRouter.tryHandle(spoken)
                if (r.handled) {
                    lastLocalExecMs = System.currentTimeMillis()
                    emitState("executed", 0.65f, r.reply, 25L)
                }
            } catch (_: Exception) {}
        }
    }

    @Volatile private var lastAmpEmitMs = 0L
    @Volatile private var lastEmittedState = ""
    @Volatile private var lastEmittedCaption = ""
    private fun emitState(state: String, amp: Float, caption: String, latMs: Long, uiTrigger: String = "") {
        val now = System.currentTimeMillis()
        val isHighFreqAmpOnly = (state == lastEmittedState && caption == lastEmittedCaption && uiTrigger.isEmpty() && (state == "listening" || state == "speaking"))
        if (isHighFreqAmpOnly && (now - lastAmpEmitMs) < 85L) return
        lastAmpEmitMs = now
        lastEmittedState = state
        lastEmittedCaption = caption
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
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, "Speak", speakPi)
            .addAction(0, if (isMuted) "Unmute" else "Mute", mutePi)
            .addAction(0, "Stop", stopPi)
            .build()
    }

    private fun updateNotification(statusText: String) {
        try { getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(statusText)) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        porcupine?.stop()
        stopLiveSession(keepForeground = false)
        try { unregisterReceiver(unlockReceiver) } catch (_: Exception) {}
        try { localExecPool.shutdownNow() } catch (_: Exception) {}
        try { client.dispatcher.executorService.shutdown() } catch (_: Exception) {}
        try { client.connectionPool.evictAll() } catch (_: Exception) {}
        try { db.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
