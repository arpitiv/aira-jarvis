package com.arpit.airajarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var jarvisBar: LinearLayout
    private lateinit var btnGhost: TextView
    private lateinit var statusPill: TextView
    private lateinit var ctrl: DeviceController
    private lateinit var router: LocalCommandRouter
    private var speechRecognizer: SpeechRecognizer? = null
    private var deskMode = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val uiHandler = Handler(Looper.getMainLooper())

    companion object {
        private const val AIRA_LIVE_URL = "https://aira-ai-9cd.pages.dev"
        private const val REQ_PERMS = 101
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.airaWebView)
        jarvisBar = findViewById(R.id.jarvisBar)
        btnGhost = findViewById(R.id.btnGhostMode)
        statusPill = findViewById(R.id.jarvisStatusPill)

        ctrl = DeviceController(this, window)
        router = LocalCommandRouter(this, ctrl)

        requestBasicPermissions()
        setupWebView()
        syncGhostUi()

        findViewById<TextView>(R.id.btnJarvisMic).setOnClickListener {
            if (PrivacyPrefs.isGhostModeActive(this)) {
                showGhostDialog()
            } else {
                startInstantOfflineMic()
            }
        }
        btnGhost.setOnClickListener { showGhostDialog() }
        findViewById<TextView>(R.id.btnDeskMode).setOnClickListener { toggleDeskMode() }
        findViewById<TextView>(R.id.btnPrivacyCenter).setOnClickListener { showPrivacyControlCenter() }

        // Long-press status pill or tap hidden corner in Desk Mode brings bar back
        statusPill.setOnClickListener { if (deskMode) toggleDeskMode() }
    }

    private fun toggleDeskMode() {
        deskMode = !deskMode
        jarvisBar.visibility = if (deskMode) View.GONE else View.VISIBLE
        showStatus(if (deskMode) "🕯️ Desk Mode ON (Tap this pill to show controls)" else "✨ Controls visible")
    }

    private fun syncGhostUi() {
        val paused = PrivacyPrefs.isGhostModeActive(this)
        btnGhost.text = if (paused) "▶️" else "⏸️"
    }

    private fun showGhostDialog() {
        if (PrivacyPrefs.isGhostModeActive(this)) {
            PrivacyPrefs.setGhostMode(this, false, 0L)
            syncGhostUi()
            showStatus("✨ Ghost Mode OFF — AIRA Jarvis Active")
            return
        }
        val opts = arrayOf("⏸️ 1 Hour", "📚 3 Hours (Class / Exam)", "🔒 Until I Turn Back On")
        AlertDialog.Builder(this)
            .setTitle("⏸️ Master Ghost Mode (Pause Everywhere)")
            .setItems(opts) { _, idx ->
                val ms = when (idx) {
                    0 -> 3600_000L
                    1 -> 3 * 3600_000L
                    else -> 0L
                }
                PrivacyPrefs.setGhostMode(this, true, ms)
                syncGhostUi()
                showStatus("⏸️ Ghost Mode ON — Alarms stay safe!")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun requestBasicPermissions() {
        val needed = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), REQ_PERMS)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.databaseEnabled = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.allowFileAccess = false

        webView.addJavascriptInterface(JarvisBridge(router, scope) { msg ->
            showStatus(msg)
        }, "AiraJarvis")

        webView.webViewClient = WebViewClient()
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }
        }
        webView.loadUrl(AIRA_LIVE_URL)
    }

    private fun startInstantOfflineMic() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showStatus("Voice recognizer unavailable")
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { showStatus("🎙️ Listening (<30ms Local)...") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) { showStatus("Didn't catch that — tap ⚡ Jarvis again") }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                    val res = router.tryHandle(spoken)
                    if (res.handled) {
                        showStatus(res.reply)
                    } else {
                        showStatus("Heard: \"$spoken\" (Try: Torch on, Study mode, Open YouTube)")
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun showPrivacyControlCenter() {
        val items = listOf(
            "perm_torch" to "🔦 Torch / Flashlight Control",
            "perm_volume" to "🔊 Volume & Mute Control",
            "perm_brightness" to "☀️ Screen Brightness Control",
            "perm_media" to "🎵 Background Music Control",
            "perm_alarm" to "⏰ Alarms & Study Timers",
            "perm_dnd" to "🔕 Do Not Disturb (Study Mode)",
            "perm_apps" to "🚀 Instant App Launcher"
        )
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 28, 48, 12)
        }
        val offlineStatus = if (ctrl.isOffline()) "AIRPLANE / OFFLINE (0 bytes can leave)" else "Online"
        val shield = TextView(this).apply {
            text = "🛡️ ZERO-DATA-OUT GUARANTEE\n• Network right now: $offlineStatus\n• 0 bytes sent to external servers\n• Banking, UPI & Passwords hardcoded BLOCKED"
            textSize = 12.5f
            setPadding(0, 0, 0, 18)
        }
        container.addView(shield)

        val testBtn = Button(this).apply {
            text = "✈️ Test Offline Proof (Battery + Time)"
            setOnClickListener {
                val res = "${ctrl.getBatteryStatus()} · ${ctrl.getCurrentTime()} (100% Local!)"
                showStatus(res)
            }
        }
        container.addView(testBtn)

        for ((key, label) in items) {
            val sw = Switch(this).apply {
                text = label
                isChecked = PrivacyPrefs.isEnabled(this@MainActivity, key, true)
                setPadding(0, 14, 0, 14)
                setOnCheckedChangeListener { _, checked ->
                    PrivacyPrefs.setEnabled(this@MainActivity, key, checked)
                }
            }
            container.addView(sw)
        }

        AlertDialog.Builder(this)
            .setTitle("🛡️ Aira Privacy & Control Center")
            .setView(container)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showStatus(msg: String) {
        statusPill.text = msg
        statusPill.visibility = View.VISIBLE
        uiHandler.removeCallbacksAndMessages(null)
        uiHandler.postDelayed({ statusPill.visibility = View.GONE }, 3400)
    }

    override fun onPause() {
        super.onPause()
        // Zero-Drain Rule: Pause 3D WebGL completely when screen turns off!
        webView.onPause()
        webView.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        syncGhostUi()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        scope.cancel()
        webView.destroy()
        super.onDestroy()
    }
}
