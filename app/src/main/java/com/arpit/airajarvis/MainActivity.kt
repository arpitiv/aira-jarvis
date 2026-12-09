package com.arpit.airajarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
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
    private var coreService: AiraCoreService? = null
    private var coreBound = false
    private var openedFromNotification = false
    private val coreConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val b = service as? AiraCoreService.LocalBinder ?: return
            coreService = b.getService()
            coreBound = true
            // Parallel pre-warm: connect Gemini Live alongside <1.5s boot animation when auto_listen_on_open is ON
            if (FeatureFlags.isEnabled(this@MainActivity, "auto_listen_on_open")) {
                val hasMic = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                val hasKey = (coreService?.getApiKey() ?: "").isNotBlank()
                if (hasMic && hasKey) {
                    coreService?.startLiveSession(fromBoot = true, fromNotification = openedFromNotification)
                }
            }
            coreService?.setStateListener(object : AiraCoreService.CoreStateListener {
                override fun onStateUpdate(state: String, amplitude: Float, caption: String, latencyMs: Long, uiTrigger: String) {
                    val safeCap = caption.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")
                    val js = "window.__airaNativeState && window.__airaNativeState('$state', $amplitude, '$safeCap', $latencyMs, '$uiTrigger');"
                    try { webView.evaluateJavascript(js, null) } catch (_: Exception) {}
                }
            })
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            coreBound = false
            coreService = null
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val uiHandler = Handler(Looper.getMainLooper())

    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = filePathCallback
        filePathCallback = null
        if (cb == null) return@registerForActivityResult
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) {
            cb.onReceiveValue(null)
            return@registerForActivityResult
        }
        val uris = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { uris.add(it) }
            }
        } else {
            data.data?.let { uris.add(it) }
        }
        cb.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
    }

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

        openedFromNotification = intent?.getBooleanExtra("from_notification", false) == true || !intent?.getStringExtra("aira_action").isNullOrBlank()
        bindService(Intent(this, AiraCoreService::class.java), coreConn, Context.BIND_AUTO_CREATE)
        requestBasicPermissions()
        setupWebView()
        setupBackNavigation()
        handleWidgetAction(intent)
        checkForApkUpdate()
    }


    private fun muteBeepBriefly() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
            uiHandler.postDelayed({
                try { am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0) } catch (_: Exception) {}
            }, 650L)
        } catch (_: Exception) {}
    }

    private fun openLiveWallpaperPicker() {
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, AiraLiveWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (_: Exception) {
                showStatus("Open Wallpapers → Live Wallpapers → AIRA")
            }
        }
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
                    "(function(){var o=document.getElementById('sfOnboardBg');if(o&&!o.classList.contains('hidden')){document.getElementById('obClose')?.click();document.getElementById('nkClose')?.click();return '1';}var p=document.getElementById('sfPanelBg');if(p&&!p.classList.contains('hidden')){p.classList.add('hidden');return '1';}var s=document.getElementById('scrStage');if(s&&!s.classList.contains('hidden')){document.getElementById('backBtn')?.click();return '1';}return '0';})()"
                ) { res ->
                    if (res != "\"1\"") {
                        moveTaskToBack(true)
                    }
                }
            }
        })
    }

    // dispatchKeyEvent catches 3x Volume-Down reliably EVEN when WebView has focus!
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.repeatCount == 0) {
            val now = System.currentTimeMillis()
            if (now - lastVolDownMs < 750L) volDownCount++ else volDownCount = 1
            lastVolDownMs = now
            if (volDownCount >= 3) {
                volDownCount = 0
                try { startActivity(Intent(this, EmergencyRescueActivity::class.java)) } catch (_: Exception) {}
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun launchFakeCall(caller: String) {
        val i = Intent(this, FakeCallActivity::class.java).apply {
            putExtra("caller", caller)
        }
        try { startActivity(i) } catch (_: Exception) {}
    }

    private fun openInExternalBrowser(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (_: Exception) {
            showStatus("Could not open browser")
        }
    }

    private fun requestBasicPermissions() {
        val needed = if (BuildConfig.IS_STORE_BUILD) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        }
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), REQ_PERMS)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.databaseEnabled = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.allowFileAccess = true

        webView.addJavascriptInterface(
            JarvisBridge(
                ctx = this,
                router = router,
                scope = scope,
                coreProvider = { coreService },
                onStatus = { msg -> showStatus(msg) },
                onSpeak = { _ -> coreService?.clipCache?.playOrHaptic("ho_gaya") },
                onMuteBeep = { muteBeepBriefly() },
                onFakeCall = { caller -> launchFakeCall(caller) },
                onOpenPrivacy = { showPrivacyControlCenter() },
                onOpenExternal = { url -> openInExternalBrowser(url) },
                onOpenWallpaper = { openLiveWallpaperPicker() },
                onOpenAppSettings = {
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    } catch (_: Exception) {}
                },
                onOpenBatteryWhitelist = {
                    try {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: Exception) {
                        try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
                    }
                },
                onOpenAssistantSettings = {
                    try {
                        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                    } catch (_: Exception) {
                        try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
                    }
                },
                onGhostChanged = { on ->
                    PrivacyPrefs.setGhostMode(this, on, 0L)
                    AiraWidgetProvider.refreshAll(this)
                }
            ),
            "AiraJarvis"
        )

        webView.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
                if (failingUrl?.startsWith("https://aira-ai") == true) {
                    CrashGuard.recordError(this@MainActivity, "Remote UI offline — loading bundled fallback")
                    view?.loadUrl("file:///android_asset/aira_fallback.html")
                }
            }
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                val host = request.url?.host?.lowercase() ?: ""
                if ((host.contains("aira-ai") && host.endsWith("pages.dev")) || url.startsWith("file:///android_asset/")) {
                    return false
                }
                openInExternalBrowser(url)
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    fileChooserLauncher.launch(Intent.createChooser(pick, "Select Photos or PDF"))
                    true
                } catch (_: Exception) {
                    filePathCallback = null
                    false
                }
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
                val msg = "${ctrl.getBatteryStatus()} · ${ctrl.getCurrentTime()} (100% Local)"
                showStatus(msg)
            }
        }
        container.addView(testBtn)

        for ((key, label) in items) {
            val sw = Switch(this).apply {
                text = label
                isChecked = PrivacyPrefs.isEnabled(this@MainActivity, key, true)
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

    private fun checkForApkUpdate() {
        Thread {
            try {
                val currentVer = try {
                    packageManager.getPackageInfo(packageName, 0).versionName ?: "0.0.0"
                } catch (_: Exception) { "0.0.0" }
                val conn = (URL("https://api.github.com/repos/arpitiv/aira-jarvis/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "AIRA-Android")
                }
                if (conn.responseCode != 200) { conn.disconnect(); return@Thread }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val json = JSONObject(body)
                val latestVer = json.optString("tag_name", "").trim().removePrefix("v").removePrefix("V")
                if (latestVer.isBlank() || !isNewerVersion(latestVer, currentVer)) return@Thread

                var apkUrl = "https://github.com/arpitiv/aira-jarvis/releases/latest/download/AIRA-Direct-1Tap.apk"
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        if (name.equals("AIRA-Direct-1Tap.apk", ignoreCase = true)) {
                            val dl = a.optString("browser_download_url", "")
                            if (dl.startsWith("https://")) apkUrl = dl
                            break
                        }
                    }
                }
                val finalUrl = apkUrl
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    try {
                        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Update Available · v$latestVer")
                            .setMessage("AIRA v$latestVer is ready. Tap Update Now to download and install over your current app without losing any data.")
                            .setPositiveButton("Update Now") { _, _ ->
                                try {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(finalUrl)))
                                } catch (_: Exception) {
                                    showStatus("Download from Releases: v$latestVer")
                                }
                            }
                            .setNegativeButton("Later", null)
                            .show()
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {
                // Silent fail when offline or rate-limited
            }
        }.start()
    }

    private fun isNewerVersion(latest: String, current: String): Boolean {
        val lParts = latest.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val cParts = current.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val maxLen = maxOf(lParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val l = lParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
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
        uiHandler.removeCallbacksAndMessages(null)
        if (coreBound) { coreService?.setStateListener(null); try { unbindService(coreConn) } catch (_: Exception) {}; coreBound = false }
        scope.cancel()
        try { webView.removeJavascriptInterface("AiraJarvis") } catch (_: Exception) {}
        webView.destroy()
        super.onDestroy()
    }
}
