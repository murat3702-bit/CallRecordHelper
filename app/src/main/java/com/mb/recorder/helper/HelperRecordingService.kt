package com.mb.recorder.helper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class HelperRecordingService : Service() {

    private val isRecording = AtomicBoolean(false)
    private var mediaRecorder: MediaRecorder? = null
    private var currentTempFile: File? = null
    private var currentNumber: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                currentNumber = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
                promoteToForeground()
                if (!isRecording.get()) {
                    startCapture()
                }
            }

            ACTION_STOP -> {
                stopCaptureAndSave()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        val cacheDir = File(cacheDir, "helper_recordings").apply { mkdirs() }
        val tempFile = File(cacheDir, "tmp_${System.currentTimeMillis()}.m4a")

        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.CAMCORDER
        )

        var startedRecorder: MediaRecorder? = null
        for (src in sources) {
            val recorder = createRecorder()
            try {
                recorder.setAudioSource(src)
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                recorder.setAudioSamplingRate(44100)
                recorder.setAudioEncodingBitRate(64000)
                recorder.setAudioChannels(1)
                recorder.setOutputFile(tempFile.absolutePath)
                recorder.prepare()
                recorder.start()
                startedRecorder = recorder
                break
            } catch (_: Exception) {
                try {
                    recorder.reset()
                    recorder.release()
                } catch (_: Exception) {
                }
            }
        }

        if (startedRecorder != null) {
            mediaRecorder = startedRecorder
            currentTempFile = tempFile
            isRecording.set(true)
        } else {
            tempFile.delete()
        }
    }

    private fun createRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    private fun stopCaptureAndSave() {
        val activeRecorder = mediaRecorder
        mediaRecorder = null
        isRecording.set(false)

        if (activeRecorder != null) {
            try {
                activeRecorder.stop()
            } catch (_: Exception) {
            } finally {
                try {
                    activeRecorder.reset()
                    activeRecorder.release()
                } catch (_: Exception) {
                }
            }
        }

        val tempFile = currentTempFile ?: return
        currentTempFile = null

        if (!tempFile.exists()) return
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val mode = am?.mode ?: -1
            val speaker = if (am?.isSpeakerphoneOn == true) 1 else 0
            val cleanNum = currentNumber.filter { it.isDigit() || it == '+' }.ifBlank { "unknown" }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

            val outDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_RECORDINGS),
                "CallRecordHelper"
            ).apply { mkdirs() }

            val target = File(outDir, "rec_${stamp}_${cleanNum}_m${mode}_s${speaker}.m4a")
            if (tempFile.length() > 0L) {
                if (!tempFile.renameTo(target)) {
                    tempFile.copyTo(target, overwrite = true)
                    tempFile.delete()
                }
            } else {
                tempFile.delete()
            }
        } catch (_: Exception) {
            tempFile.delete()
        }
    }

    private fun promoteToForeground() {
        ensureChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Yardımcı Kayıt Servisi")
            .setContentText("Ses kanalı dinleniyor")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Yardımcı Kayıt",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopCaptureAndSave()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.mb.recorder.helper.action.START"
        const val ACTION_STOP = "com.mb.recorder.helper.action.STOP"
        const val EXTRA_NUMBER = "extra_number"

        private const val CHANNEL_ID = "helper_recording_channel"
        private const val NOTIFICATION_ID = 5101

        fun start(context: Context, number: String) {
            val intent = Intent(context, HelperRecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_NUMBER, number)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, HelperRecordingService::class.java).apply {
                action = ACTION_STOP
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
