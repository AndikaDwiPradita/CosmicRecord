package com.cosmic.record

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "CosmicRecord"
        private const val REQ_PERMISSIONS = 1001
        private const val REQ_OVERLAY = 1002
        private const val PREFS_NAME = "CosmicRecordPrefs"
        private const val RECORDINGS_DIR = "Cosmic Record"
    }

    // Main record card
    private lateinit var timerText: TextView
    private lateinit var statusDot: View
    private lateinit var statusLabel: TextView
    private lateinit var countdownOverlay: LinearLayout
    private lateinit var countdownNumber: TextView
    private lateinit var summaryQuality: TextView
    private lateinit var summaryCountdown: TextView
    private lateinit var audioCaption: TextView
    private lateinit var idleOpacityLabel: TextView
    private lateinit var storageSummary: TextView
    private lateinit var recordingsCountPill: TextView
    private lateinit var recordingsList: LinearLayout
    private lateinit var recordingsEmpty: TextView
    private lateinit var activeControls: LinearLayout
    private lateinit var startButton: Button
    private lateinit var testFloatingButton: Button
    private lateinit var headerStatusText: TextView

    // Tabs
    private lateinit var tabRecord: View
    private lateinit var tabRecordings: View
    private lateinit var tabSettings: View

    // Navigation buttons
    private lateinit var navRecord: Button
    private lateinit var navRecordings: Button
    private lateinit var navSettings: Button

    // Settings switches
    private lateinit var switchAutoSave: SwitchCompat
    private lateinit var switchAntiCapture: SwitchCompat

    // State
    private var isRecording = false
    private var isPaused = false
    private var elapsedMs = 0L
    private var lastResumeTime = 0L
    private var recordingStartTime = 0L
    private var currentTab = "record"
    private var audioMode = "mic"
    private var resolution = "1080p"
    private var fps = 60
    private var orientation = "Otomatis"
    private var countdownSeconds = 3
    private var idleOpacity = 1.0f
    private var antiCaptureEnabled = true
    private var autoSaveEnabled = true
    private var floatingVisible = false
    private var floatingMenuOpen = false
    private var mediaProjectionActive = false

    // Media recording via service
    private val mediaProjectionManager get() =
        getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    private var mediaProjectionResult: android.media.MediaProjection? = null
    private val mediaProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                @Suppress("DEPRECATION")
                mediaProjectionResult =
                    mediaProjectionManager.getMediaProjection(result.resultCode, result.data!!)
                mediaProjectionActive = true
                startActualRecording()
            } else {
                isRecording = false
                updateUI()
                showToast("Izin perekaman layar ditolak")
            }
        }

    // Floating window
    private var floatingBubble: View? = null
    private var floatingMenu: View? = null
    private var windowManager: WindowManager? = null
    private var bubbleX = 16
    private var bubbleY = 185
    private var isDragging = false
    private var lastX = 0f
    private var lastY = 0f

    // Timer
    private val handler = Handler(Looper.getMainLooper())
    private var timerRunnable: Runnable? = null
    private var preferences: SharedPreferences? = null

    // Service result receiver
    private val serviceStoppedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            val success = intent.getBooleanExtra("success", false)
            val path = intent.getStringExtra(RecordingService.ACTION_RECORDING_PATH)
            isRecording = false
            isPaused = false
            stopTimer()
            updateUI()
            hideFloatingBubble()
            hideFloatingMenu()
            if (success && !path.isNullOrBlank()) {
                val file = File(path)
                if (file.exists()) {
                    showToast("Rekaman tersimpan: ${file.name}")
                }
                loadRecordingsList()
                switchTab("recordings")
            } else {
                showToast("Rekaman gagal disimpan")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        initViews()

        preferences = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        loadSettings()

        setupListeners()
        updateUI()
        loadRecordingsList()

        registerReceiver(
            serviceStoppedReceiver,
            IntentFilter(RecordingService.ACTION_STOPPED),
            Context.RECEIVER_NOT_EXPORTED
        )

        requestPermissionsIfNeeded()
    }

    private fun requestPermissionsIfNeeded() {
        val permissions = mutableListOf<String>()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permissions.add(Manifest.permission.RECORD_AUDIO)
        }

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

        if (permissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, permissions.toTypedArray(), REQ_PERMISSIONS)
        }

        // Overlay permission for floating bubble
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivityForResult(intent, REQ_OVERLAY)
            }
        }
    }

    private fun initViews() {
        timerText = findViewById(R.id.main_timer_display)
        statusDot = findViewById(R.id.card_status_dot)
        statusLabel = findViewById(R.id.card_status_label)
        countdownOverlay = findViewById(R.id.countdown_overlay)
        countdownNumber = findViewById(R.id.countdown_number)
        summaryQuality = findViewById(R.id.summary_quality_fps)
        summaryCountdown = findViewById(R.id.summary_countdown)
        audioCaption = findViewById(R.id.audio_source_caption)
        idleOpacityLabel = findViewById(R.id.idle_opacity_label)
        storageSummary = findViewById(R.id.storage_summary_text)
        recordingsCountPill = findViewById(R.id.recordings_count_pill)
        recordingsList = findViewById(R.id.recordings_list)
        recordingsEmpty = findViewById(R.id.recordings_empty_text)
        activeControls = findViewById(R.id.active_record_controls)
        startButton = findViewById(R.id.btn_start_record)
        testFloatingButton = findViewById(R.id.btn_test_floating)
        headerStatusText = findViewById(R.id.header_status_text)

        tabRecord = findViewById(R.id.tab_view_record)
        tabRecordings = findViewById(R.id.tab_view_recordings)
        tabSettings = findViewById(R.id.tab_view_settings)

        navRecord = findViewById(R.id.nav_tab_record)
        navRecordings = findViewById(R.id.nav_tab_recordings)
        navSettings = findViewById(R.id.nav_tab_settings)

        switchAutoSave = findViewById(R.id.switch_auto_save)
        switchAntiCapture = findViewById(R.id.switch_anti_capture)
    }

    private fun setupListeners() {
        navRecord.setOnClickListener { switchTab("record") }
        navRecordings.setOnClickListener { switchTab("recordings") }
        navSettings.setOnClickListener { switchTab("settings") }

        startButton.setOnClickListener { startRecording() }
        testFloatingButton.setOnClickListener { toggleFloatingButton() }
        findViewById<Button>(R.id.card_btn_pause).setOnClickListener { togglePause() }
        findViewById<Button>(R.id.card_btn_stop).setOnClickListener { stopRecording() }
        findViewById<Button>(R.id.btn_view_recordings).setOnClickListener { switchTab("recordings") }

        findViewById<Button>(R.id.audio_btn_mic).setOnClickListener { selectAudioMode("mic") }
        findViewById<Button>(R.id.audio_btn_internal).setOnClickListener { selectAudioMode("internal") }
        findViewById<Button>(R.id.audio_btn_mute).setOnClickListener { selectAudioMode("mute") }

        switchAutoSave.setOnCheckedChangeListener { _, checked ->
            autoSaveEnabled = checked
            saveSettings()
        }
        switchAntiCapture.setOnCheckedChangeListener { _, checked ->
            antiCaptureEnabled = checked
            saveSettings()
            updateFloatingBubbleVisibility()
        }

        findViewById<Button>(R.id.res_btn_720p).setOnClickListener { setResolution("720p") }
        findViewById<Button>(R.id.res_btn_1080p).setOnClickListener { setResolution("1080p") }
        findViewById<Button>(R.id.res_btn_1440p).setOnClickListener { setResolution("1440p") }

        findViewById<Button>(R.id.fps_btn_30).setOnClickListener { setFps(30) }
        findViewById<Button>(R.id.fps_btn_60).setOnClickListener { setFps(60) }

        findViewById<Button>(R.id.orient_btn_auto).setOnClickListener { setOrientation("Otomatis") }
        findViewById<Button>(R.id.orient_btn_portrait).setOnClickListener { setOrientation("Potret") }
        findViewById<Button>(R.id.orient_btn_landscape).setOnClickListener { setOrientation("Lanskap") }

        findViewById<Button>(R.id.cd_btn_0).setOnClickListener { setCountdown(0) }
        findViewById<Button>(R.id.cd_btn_3).setOnClickListener { setCountdown(3) }
        findViewById<Button>(R.id.cd_btn_5).setOnClickListener { setCountdown(5) }

        findViewById<Button>(R.id.op_btn_100).setOnClickListener { setIdleOpacity(1.0f) }
        findViewById<Button>(R.id.op_btn_75).setOnClickListener { setIdleOpacity(0.75f) }
        findViewById<Button>(R.id.op_btn_50).setOnClickListener { setIdleOpacity(0.5f) }

        setupFloatingTouch()
    }

    private fun switchTab(tab: String) {
        currentTab = tab
        tabRecord.visibility = if (tab == "record") View.VISIBLE else View.GONE
        tabRecordings.visibility = if (tab == "recordings") View.VISIBLE else View.GONE
        tabSettings.visibility = if (tab == "settings") View.VISIBLE else View.GONE

        updateNavStyle(navRecord, tab == "record")
        updateNavStyle(navRecordings, tab == "recordings")
        updateNavStyle(navSettings, tab == "settings")

        if (tab == "recordings") loadRecordingsList()
    }

    private fun updateNavStyle(button: Button, active: Boolean) {
        if (active) {
            button.setTextColor(ContextCompat.getColor(this, R.color.pitch))
            button.setBackgroundResource(R.drawable.bg_nav_active)
        } else {
            button.setTextColor(ContextCompat.getColor(this, R.color.secondary_text))
            button.setBackgroundResource(R.drawable.bg_nav_inactive)
        }
    }

    private fun selectAudioMode(mode: String) {
        audioMode = mode
        audioCaption.text = when (mode) {
            "mic" -> getString(R.string.audio_source_caption)
            "internal" -> getString(R.string.audio_source_caption_internal)
            else -> getString(R.string.audio_source_caption_mute)
        }
        updateAudioButtonStyles(mode)
    }

    private fun updateAudioButtonStyles(mode: String) {
        val mic = findViewById<Button>(R.id.audio_btn_mic)
        val internal = findViewById<Button>(R.id.audio_btn_internal)
        val mute = findViewById<Button>(R.id.audio_btn_mute)
        styleSegmentButton(mic, mode == "mic")
        styleSegmentButton(internal, mode == "internal")
        styleSegmentButton(mute, mode == "mute")
    }

    private fun styleSegmentButton(button: Button, active: Boolean) {
        if (active) {
            button.setTextColor(ContextCompat.getColor(this, R.color.pitch))
            button.setBackgroundResource(R.drawable.bg_segment_button_active)
        } else {
            button.setTextColor(ContextCompat.getColor(this, R.color.secondary_text))
            button.setBackgroundResource(R.drawable.bg_segment_button)
        }
    }

    private fun setResolution(value: String) {
        resolution = value
        saveSettings()
        updateSettingsUI()
    }

    private fun setFps(value: Int) {
        fps = value
        saveSettings()
        updateSettingsUI()
    }

    private fun setOrientation(value: String) {
        orientation = value
        saveSettings()
        updateSettingsUI()
    }

    private fun setCountdown(value: Int) {
        countdownSeconds = value
        saveSettings()
        updateSettingsUI()
    }

    private fun setIdleOpacity(value: Float) {
        idleOpacity = value
        idleOpacityLabel.text = "${(value * 100).toInt()}%"
        saveSettings()
        updateFloatingBubbleVisibility()
    }

    private fun startRecording() {
        if (isRecording) return

        // Overlay permission needed for floating bubble (optional)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, REQ_OVERLAY)
        }

        if (countdownSeconds > 0) {
            showCountdown(countdownSeconds)
        } else {
            doStartRecording()
        }
    }

    private fun showCountdown(seconds: Int) {
        countdownOverlay.visibility = View.VISIBLE
        var remaining = seconds
        countdownNumber.text = remaining.toString()

        val runnable = object : Runnable {
            override fun run() {
                remaining--
                if (remaining > 0) {
                    countdownNumber.text = remaining.toString()
                    handler.postDelayed(this, 1000)
                } else {
                    countdownOverlay.visibility = View.GONE
                    doStartRecording()
                }
            }
        }
        handler.postDelayed(runnable, 1000)
    }

    private fun doStartRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            showToast("Izin mikrofon diperlukan")
            requestPermissionsIfNeeded()
            return
        }

        // Launch MediaProjection permission dialog
        val intent = mediaProjectionManager.createScreenCaptureIntent()
        mediaProjectionLauncher.launch(intent)
    }

    private fun startActualRecording() {
        val projection = mediaProjectionResult ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            showToast("Izin mikrofon diperlukan")
            requestPermissionsIfNeeded()
            return
        }

        try {
            val (width, height) = getResolutionSize(resolution)
            val outDir = getRecordingsDir()

            val serviceIntent = Intent(this, RecordingService::class.java).apply {
                putExtra(RecordingService.EXTRA_MEDIA_PROJECTION, projection)
                putExtra(RecordingService.EXTRA_WIDTH, width)
                putExtra(RecordingService.EXTRA_HEIGHT, height)
                putExtra(RecordingService.EXTRA_FPS, fps)
                putExtra(
                    RecordingService.EXTRA_AUDIO_SOURCE,
                    if (audioMode == "mute") RecordingService.AUDIO_NONE else RecordingService.AUDIO_MIC
                )
                putExtra(RecordingService.EXTRA_OUTPUT_PATH, outDir.absolutePath)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }

            isRecording = true
            isPaused = false
            recordingStartTime = System.currentTimeMillis()
            lastResumeTime = recordingStartTime
            elapsedMs = 0

            updateUI()
            startTimer()
            showFloatingBubble()
            showToast("Perekaman layar dimulai")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start recording: ${e.message}", e)
            showToast("Gagal memulai perekaman: ${e.message}")
            mediaProjectionResult?.stop()
            mediaProjectionResult = null
            isRecording = false
            updateUI()
        }
    }

    private fun getResolutionSize(res: String): Pair<Int, Int> {
        return when (res) {
            "720p" -> Pair(1280, 720)
            "1440p" -> Pair(2560, 1440)
            else -> Pair(1920, 1080)
        }
    }

    private fun getRecordingsDir(): File {
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
        } else {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        }
        val dir = File(base, RECORDINGS_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun togglePause() {
        if (isPaused) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                startForegroundServicePauseResume(true)
            }
            isPaused = false
            lastResumeTime = System.currentTimeMillis()
            updateUI()
            showToast("Perekaman dilanjutkan")
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                startForegroundServicePauseResume(false)
            }
            isPaused = true
            elapsedMs += System.currentTimeMillis() - lastResumeTime
            updateUI()
            showToast("Perekaman dijeda")
        }
    }

    private fun startForegroundServicePauseResume(resume: Boolean) {
        try {
            val intent = Intent(this, RecordingService::class.java).apply {
                action = if (resume) "resume" else "pause"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            Log.w(TAG, "pause/resume error: ${e.message}")
        }
    }

    private fun stopRecording() {
        if (!isRecording) return
        try {
            val intent = Intent(this, RecordingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            stopService(intent)
            mediaProjectionResult?.stop()
            mediaProjectionResult = null
        } catch (e: Exception) {
            Log.e(TAG, "stop service error: ${e.message}")
        }
        isRecording = false
        isPaused = false
        stopTimer()
        updateUI()
        hideFloatingBubble()
        hideFloatingMenu()
        loadRecordingsList()
        switchTab("recordings")
    }

    private fun startTimer() {
        stopTimer()
        timerRunnable = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                if (!isPaused) {
                    elapsedMs = now - recordingStartTime
                }
                timerText.text = formatTime(elapsedMs)
                updateBubbleTimer()
                handler.postDelayed(this, 250)
            }
        }
        handler.post(timerRunnable!!)
    }

    private fun stopTimer() {
        timerRunnable?.let { handler.removeCallbacks(it) }
        timerRunnable = null
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun formatShortTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    private fun updateUI() {
        statusLabel.text = when {
            isRecording && !isPaused -> "Merekam"
            isRecording && isPaused -> "Jeda"
            else -> "Siap Merekam"
        }

        val dotColor = when {
            isRecording && !isPaused -> ContextCompat.getColor(this, R.color.recording_red)
            isRecording && isPaused -> ContextCompat.getColor(this, R.color.secondary_text)
            else -> ContextCompat.getColor(this, R.color.secondary_text)
        }
        statusDot.setBackgroundColor(dotColor)

        headerStatusText.text = when {
            isRecording && !isPaused -> "Merekam"
            isRecording && isPaused -> "Jeda"
            else -> "Siap"
        }

        startButton.visibility = if (isRecording) View.GONE else View.VISIBLE
        testFloatingButton.visibility = if (isRecording) View.GONE else View.VISIBLE
        activeControls.visibility = if (isRecording) View.VISIBLE else View.GONE

        if (!isRecording) {
            timerText.text = "00:00:00"
        }

        summaryQuality.text = "$resolution • $fps FPS"
        summaryCountdown.text = if (countdownSeconds == 0) "Tanpa Jeda" else "Jeda ${countdownSeconds}d"
    }

    private fun updateSettingsUI() {
        updateUI()
        styleSegmentButton(findViewById(R.id.res_btn_720p), resolution == "720p")
        styleSegmentButton(findViewById(R.id.res_btn_1080p), resolution == "1080p")
        styleSegmentButton(findViewById(R.id.res_btn_1440p), resolution == "1440p")
        styleSegmentButton(findViewById(R.id.fps_btn_30), fps == 30)
        styleSegmentButton(findViewById(R.id.fps_btn_60), fps == 60)
        styleSegmentButton(findViewById(R.id.orient_btn_auto), orientation == "Otomatis")
        styleSegmentButton(findViewById(R.id.orient_btn_portrait), orientation == "Potret")
        styleSegmentButton(findViewById(R.id.orient_btn_landscape), orientation == "Lanskap")
        styleSegmentButton(findViewById(R.id.cd_btn_0), countdownSeconds == 0)
        styleSegmentButton(findViewById(R.id.cd_btn_3), countdownSeconds == 3)
        styleSegmentButton(findViewById(R.id.cd_btn_5), countdownSeconds == 5)
        idleOpacityLabel.text = "${(idleOpacity * 100).toInt()}%"
    }

    // ===== FLOATING BUTTON =====
    private fun toggleFloatingButton() {
        if (floatingVisible) hideFloatingBubble() else showFloatingBubble()
    }

    private fun showFloatingBubble() {
        if (floatingBubble != null) return

        floatingBubble = LayoutInflater.from(this).inflate(R.layout.floating_bubble, null, false)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )

        params.gravity = Gravity.TOP or Gravity.START
        params.x = bubbleX
        params.y = bubbleY

        try {
            windowManager?.addView(floatingBubble, params)
            floatingVisible = true
            setupFloatingTouch()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add floating view: ${e.message}")
            showToast("Izin tampilan di atas aplikasi diperlukan")
        }
    }

    private fun hideFloatingBubble() {
        floatingBubble?.let {
            try {
                windowManager?.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove floating view: ${e.message}")
            }
        }
        floatingBubble = null
        floatingVisible = false
        hideFloatingMenu()
    }

    private fun updateFloatingBubbleVisibility() {
        floatingBubble?.alpha = if (isRecording) 1.0f else idleOpacity
    }

    private fun updateBubbleTimer() {
        val timerView = floatingBubble?.findViewById<TextView>(R.id.bubble_timer_text)
        timerView?.text = formatShortTime(elapsedMs)

        val dot = floatingBubble?.findViewById<View>(R.id.bubble_rec_dot)
        dot?.visibility = if (isRecording && !isPaused) View.VISIBLE else View.GONE

        floatingBubble?.alpha = if (isRecording) 1.0f else idleOpacity
    }

    private fun setupFloatingTouch() {
        floatingBubble?.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = false
                    lastX = event.rawX
                    lastY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - lastX
                    val dy = event.rawY - lastY
                    if (kotlin.math.abs(dx) > 5 || kotlin.math.abs(dy) > 5) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val params = v.layoutParams as WindowManager.LayoutParams
                        params.x += dx.toInt()
                        params.y += dy.toInt()
                        bubbleX = params.x
                        bubbleY = params.y
                        windowManager?.updateViewLayout(v, params)
                        lastX = event.rawX
                        lastY = event.rawY
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        if (floatingMenuOpen) hideFloatingMenu() else showFloatingMenu()
                    } else {
                        snapToEdge()
                    }
                    isDragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun snapToEdge() {
        floatingBubble?.let { view ->
            val params = view.layoutParams as WindowManager.LayoutParams
            val displayWidth = resources.displayMetrics.widthPixels
            val bubbleWidth = 56 * resources.displayMetrics.density.toInt()

            params.x = if (params.x > displayWidth / 2) {
                displayWidth - bubbleWidth - 16
            } else {
                16
            }
            bubbleX = params.x
            bubbleY = params.y
            windowManager?.updateViewLayout(view, params)
        }
    }

    private fun showFloatingMenu() {
        if (floatingMenu != null) return

        floatingMenu = LayoutInflater.from(this).inflate(R.layout.floating_side_menu, null, false)

        floatingMenu?.findViewById<Button>(R.id.floating_menu_pause_btn)
            ?.setOnClickListener { togglePause() }
        floatingMenu?.findViewById<Button>(R.id.floating_menu_stop_btn)
            ?.setOnClickListener { stopRecording() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )

        params.gravity = Gravity.TOP or Gravity.START
        params.x = bubbleX + 64
        params.y = bubbleY

        try {
            windowManager?.addView(floatingMenu, params)
            floatingMenuOpen = true
            handler.postDelayed({ hideFloatingMenu() }, 5000)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show floating menu: ${e.message}")
        }
    }

    private fun hideFloatingMenu() {
        floatingMenu?.let {
            try {
                windowManager?.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove floating menu: ${e.message}")
            }
        }
        floatingMenu = null
        floatingMenuOpen = false
    }

    // ===== STORAGE =====
    private fun loadRecordingsList() {
        val dir = getRecordingsDir()
        val files = dir.listFiles { file ->
            file.extension.equals("mp4", true) ||
                file.extension.equals("m4a", true) ||
                file.extension.equals("aac", true)
        }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        recordingsList.removeAllViews()

        if (files.isEmpty()) {
            recordingsEmpty.visibility = View.VISIBLE
            recordingsCountPill.text = "0 Video"
            storageSummary.text = "0 Video • 0.0 MB tersimpan"
            return
        }

        recordingsEmpty.visibility = View.GONE
        recordingsCountPill.text = "${files.size} Video"

        var totalMb = 0.0
        for (file in files) {
            totalMb += file.length() / (1024.0 * 1024.0)
            val itemView = LayoutInflater.from(this).inflate(
                R.layout.recording_item, recordingsList, false
            )

            itemView.findViewById<TextView>(R.id.item_name).text = file.name
            itemView.findViewById<TextView>(R.id.item_size).text =
                String.format(Locale.getDefault(), "%.1f MB", file.length() / (1024.0 * 1024.0))

            itemView.findViewById<Button>(R.id.btn_play).setOnClickListener {
                playVideo(file)
            }
            itemView.findViewById<Button>(R.id.btn_share).setOnClickListener {
                shareVideo(file)
            }
            itemView.findViewById<Button>(R.id.btn_delete).setOnClickListener {
                deleteVideo(file)
            }

            recordingsList.addView(itemView)
        }

        storageSummary.text = String.format(
            Locale.getDefault(),
            "%d Video • %.1f MB tersimpan",
            files.size,
            totalMb
        )
    }

    private fun playVideo(file: File) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                val uri = Uri.fromFile(file)
                setDataAndType(uri, "video/mp4")
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            startActivity(intent)
        } catch (e: Exception) {
            showToast("Tidak ada aplikasi pemutar video: ${e.message}")
        }
    }

    private fun shareVideo(file: File) {
        try {
            val uri = Uri.fromFile(file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Bagikan Video"))
        } catch (e: Exception) {
            showToast("Gagal membagikan video: ${e.message}")
        }
    }

    private fun deleteVideo(file: File) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Hapus Video")
            .setMessage("Hapus ${file.name}?")
            .setPositiveButton("Hapus") { _, _ ->
                if (file.delete()) {
                    showToast("Video dihapus")
                    loadRecordingsList()
                } else {
                    showToast("Gagal menghapus video")
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ===== PREFERENCES =====
    private fun loadSettings() {
        preferences?.let { p ->
            resolution = p.getString("resolution", "1080p") ?: "1080p"
            fps = p.getInt("fps", 60)
            orientation = p.getString("orientation", "Otomatis") ?: "Otomatis"
            countdownSeconds = p.getInt("countdown", 3)
            idleOpacity = p.getFloat("idleOpacity", 1.0f)
            antiCaptureEnabled = p.getBoolean("antiCapture", true)
            autoSaveEnabled = p.getBoolean("autoSave", true)
            audioMode = p.getString("audioMode", "mic") ?: "mic"
        }

        switchAutoSave.isChecked = autoSaveEnabled
        switchAntiCapture.isChecked = antiCaptureEnabled
    }

    private fun saveSettings() {
        preferences?.edit()?.apply {
            putString("resolution", resolution)
            putInt("fps", fps)
            putString("orientation", orientation)
            putInt("countdown", countdownSeconds)
            putFloat("idleOpacity", idleOpacity)
            putBoolean("antiCapture", antiCaptureEnabled)
            putBoolean("autoSave", autoSaveEnabled)
            putString("audioMode", audioMode)
            apply()
        }
    }

    // ===== PERMISSIONS =====
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) {
            if (grantResults.isNotEmpty() &&
                grantResults[0] != PackageManager.PERMISSION_GRANTED
            ) {
                showToast("Izin diperlukan untuk merekam")
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_OVERLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (Settings.canDrawOverlays(this)) {
                showToast("Izin tampilan mengambang diberikan")
            }
        }
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopTimer()
        try {
            unregisterReceiver(serviceStoppedReceiver)
        } catch (e: Exception) {
        }
        hideFloatingBubble()
        hideFloatingMenu()
        mediaProjectionResult?.stop()
        mediaProjectionResult = null
    }
}