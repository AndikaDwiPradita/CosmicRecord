package com.cosmic.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.hardware.display.DisplayManager
import android.media.MediaProjection
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.File

class RecordingService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var isPaused = false
    private var isRecording = false

    companion object {
        private const val TAG = "CosmicRecordService"
        private const val CHANNEL_ID = "cosmic_record_channel"
        private const val NOTIFICATION_ID = 1001
        private const val REC_DIR = "Cosmic Record"

        const val EXTRA_MEDIA_PROJECTION = "media_projection"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_FPS = "fps"
        const val EXTRA_AUDIO_SOURCE = "audio_source"
        const val EXTRA_OUTPUT_PATH = "output_path"

        const val AUDIO_NONE = 0
        const val AUDIO_MIC = 1

        const val ACTION_STOPPED = "com.cosmic.record.STOPPED"
        const val ACTION_RECORDING_PATH = "path"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            val result = startRecordingFromIntent(intent)
            if (!result) {
                sendResult(false, "Gagal memulai layanan")
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun startRecordingFromIntent(intent: Intent): Boolean {
        try {
            val width = intent.getIntExtra(EXTRA_WIDTH, 1920)
            val height = intent.getIntExtra(EXTRA_HEIGHT, 1080)
            val fps = intent.getIntExtra(EXTRA_FPS, 60)
            val audioSource = intent.getIntExtra(EXTRA_AUDIO_SOURCE, AUDIO_MIC)
            val outputDir = intent.getStringExtra(EXTRA_OUTPUT_PATH)
            @Suppress("DEPRECATION")
            val projection = intent.getParcelableExtra<MediaProjection>(EXTRA_MEDIA_PROJECTION)
            if (projection == null) {
                Log.e(TAG, "MediaProjection is null")
                return false
            }
            mediaProjection = projection

            var dir: File = File(outputDir ?: (getExternalFilesDir(null)?.absolutePath ?: filesDir.absolutePath))
            if (!dir.exists()) dir.mkdirs()
            if (!dir.exists() || !dir.canWrite()) {
                dir = File(filesDir, REC_DIR)
                if (!dir.exists()) dir.mkdirs()
            }

            val ts = System.currentTimeMillis()
            outputFile = File(dir, "cosmic_record_$ts.mp4")

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            @Suppress("DEPRECATION")
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)

            if (audioSource == AUDIO_MIC) {
                @Suppress("DEPRECATION")
                recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            }

            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setOutputFile(outputFile?.absolutePath)

            @Suppress("DEPRECATION")
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            val alignedW = (width + 15) / 16 * 16
            val alignedH = (height + 15) / 16 * 16
            recorder.setVideoSize(alignedW, alignedH)
            recorder.setVideoEncodingBitRate(6_000_000)
            recorder.setVideoFrameRate(fps)

            if (audioSource == AUDIO_MIC) {
                @Suppress("DEPRECATION")
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                recorder.setAudioSamplingRate(44100)
                recorder.setAudioChannels(2)
                recorder.setAudioEncodingBitRate(192_000)
            }

            recorder.setMaxDuration(4 * 3600 * 1000)
            recorder.prepare()
            recorder.start()
            mediaRecorder = recorder

            createVirtualDisplay(alignedW, alignedH)

            isRecording = true
            isPaused = false

            startForeground(NOTIFICATION_ID, buildNotification())
            Log.d(TAG, "Recording started: ${outputFile?.absolutePath}")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "startRecordingFromIntent failed", e)
            releaseAll()
            return false
        }
    }

    private fun createVirtualDisplay(width: Int, height: Int) {
        val surface = mediaRecorder?.getSurface()
        if (surface == null) return

        val dm = DisplayMetrics()
        dm.densityDpi = resources.displayMetrics.densityDpi
        dm.width = width
        dm.height = height

        @Suppress("DEPRECATION")
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CosmicRecord",
            width, height, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface, null, null
        )
    }

    fun pause() {
        if (!isRecording || isPaused) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                mediaRecorder?.pause()
                isPaused = true
            } catch (e: Exception) {
                Log.w(TAG, "pause unsupported: ${e.message}")
            }
        }
    }

    fun resume() {
        if (!isRecording || !isPaused) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                mediaRecorder?.resume()
                isPaused = false
            } catch (e: Exception) {
                Log.w(TAG, "resume failed: ${e.message}")
            }
        }
    }

    override fun onDestroy() {
        stopRecording()
        releaseAll()
        super.onDestroy()
    }

    private fun stopRecording() {
        if (mediaRecorder != null) {
            try {
                mediaRecorder?.stop()
            } catch (e: Exception) {
                Log.e(TAG, "stop failed: ${e.message}")
            }
            try {
                mediaRecorder?.reset()
            } catch (e: Exception) {
            }
            mediaRecorder?.release()
            mediaRecorder = null
        }
        virtualDisplay?.release()
        virtualDisplay = null
        try {
            mediaProjection?.stop()
        } catch (e: Exception) {
        }
        mediaProjection = null

        val path = outputFile?.absolutePath
        if (isRecording) {
            sendResult(true, path ?: "")
        }
        isRecording = false
        isPaused = false
    }

    private fun releaseAll() {
        virtualDisplay?.release()
        virtualDisplay = null
        try {
            mediaProjection?.stop()
        } catch (e: Exception) {
        }
        mediaProjection = null
        mediaRecorder?.release()
        mediaRecorder = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun sendResult(success: Boolean, message: String) {
        val intent = Intent(ACTION_STOPPED).setPackage(packageName)
        intent.putExtra("success", success)
        intent.putExtra(ACTION_RECORDING_PATH, message)
        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Cosmic Record",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Perekaman layar berjalan di latar belakang"
                enableVibration(false)
                setSound(null, null)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, RecordingService::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Cosmic Record")
            .setContentText("Merekam layar...")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
