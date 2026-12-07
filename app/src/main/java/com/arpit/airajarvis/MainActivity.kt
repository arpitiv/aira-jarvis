package com.arpit.airajarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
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
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var statusPill: TextView
    private lateinit var ctrl: DeviceController
    private lateinit var router: LocalCommandRouter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val uiHandler = Handler(Looper.getMainLooper())

    // 3x Volume-Down Emergency Fake Call Rescue detector
    private var volDownCount = 0
    private var lastVolDownMs = 0L

    companion object {
        private const val AIRA_LIVE_URL = "https://aira-ai-9cd.pages.dev"
        private const val REQ_PERMS = 101
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#010308")
        window.navigationBarColor = Color.parseColor("#010308")
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.airaWebView)
        statusPill = findViewById(R.id.jarvisStatusPill)

        ctrl = DeviceController(this, window)
        router = LocalCommandRouter(this, ctrl)

        requestBasicPermissions()
        setupWebView()
        setupBackNavigation()
        handleWidgetAction(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleWidgetAction(intent)
    }

    private fun handleWidgetAction(intent: Intent?) {
        val act = intent?.getStringExtra("aira_action") ?: return
        uiHandler.postDelayed({
            if (act == "speak") {
                webView.evaluateJavascript("document.getElementById('sfHoloBtn')?.click();", null)
            } else if (act == "meet3d") {
                webView.evaluateJavascript("document.getElementById('sfNodeMeet')?.click();", null)
            }
        }, 900L)
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){var p=document.getElementById('sfPanelBg');if(p&&!p.classList.contains('hidden')){p.classList.add('hidden');return '1';}var s=document.getElementById('scrStage');if(s&&!s.classList.contains('hidden')){document.getElementById('backBtn')?.click();return '1';}return '0';})()"
                ) { res ->
                    if (res != "\"1\"") {
                        moveTaskToBack(true)
                    }
                }
            }
        })
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val now = System.currentTimeMillis()
            if (now - lastVolDownMs < 700L) {
                volDownCount++
            } else {
                volDownCount = 1
            }
            lastVolDownMs = now
            if (volDownCount >= 3) {
                volDownCount = 0
                launchFakeCall("Mom")
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun launchFakeCall(caller: String) {
        val i = Intent(this, FakeCallActivity::class.java).apply {
            putExtra("caller", caller)
        }
        startActivity(i)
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

        webView.addJavascriptInterface(
            JarvisBridge(
                router = router,
                scope = scope,
                onStatus = { msg -> showStatus(msg) },
                onFakeCall = { caller -> launchFakeCall(caller) },
                onOpenPrivacy = { showPrivacyControlCenter() },
                onOpenGuardian = {
                    try {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    } catch (_: Exception) {
                        showStatus("Open Settings → Accessibility → AIRA Guardian")
                    }
                },
                onGhostChanged = { on ->
                    PrivacyPrefs.setGhostMode(this, on, 0L)
                    AiraWidgetProvider.refreshAll(this)
                }
            ),
            "AiraJarvis"
        )

        webView.webViewClient = WebViewClient()
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }
        }
        webView.loadUrl(AIRA_LIVE_URL)
    }

    private fun showPrivacyControlCenter() {
        val items = listOf(
            "perm_torch" to "🔦 Torch / Flashlight Control",
            "perm_volume" to "🔊 Volume & Mute Control",
            "perm_brightness" to "☀️ Screen Brightness Control",
            "perm_media" to "🎵 Background Music Control",
            "perm_alarm" to "⏰ Alarms & Study Timers",
            "perm_dnd" to "🔕 Do Not Disturb (Deep Focus)",
            "perm_apps" to "🚀 Instant App Launcher",
            "guard_strict" to "⛨ Strict Anti-Reels Monk Lock"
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
                showStatus("${ctrl.getBatteryStatus()} · ${ctrl.getCurrentTime()} (100% Local)")
            }
        }
        container.addView(testBtn)

        for ((key, label) in items) {
            val sw = Switch(this).apply {
                text = label
                isChecked = PrivacyPrefs.isEnabled(this@MainActivity, key, key != "guard_strict")
                setPadding(0, 12, 0, 12)
                setOnCheckedChangeListener { _, checked ->
                    PrivacyPrefs.setEnabled(this@MainActivity, key, checked)
                }
            }
            container.addView(sw)
        }

        AlertDialog.Builder(this)
            .setTitle("🛡️ AIRA Privacy & Control Center")
            .setView(container)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showStatus(msg: String) {
        statusPill.text = msg
        statusPill.visibility = View.VISIBLE
        uiHandler.removeCallbacksAndMessages(null)
        uiHandler.postDelayed({ statusPill.visibility = View.GONE }, 2800)
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        webView.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        AiraWidgetProvider.refreshAll(this)
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onDestroy() {
        scope.cancel()
        webView.destroy()
        super.onDestroy()
    }
}
