package com.mb.recorder.helper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class HelperRecordingService : Service() {

    private val isRecording = AtomicBoolean(false)
    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null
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
        val sampleRate = 44100
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        if (minBuf <= 0) return

        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.MIC
        )

        var recorder: AudioRecord? = null
        for (src in sources) {
            try {
                val candidate = AudioRecord(src, sampleRate, channelConfig, audioFormat, minBuf * 2)
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    recorder = candidate
                    break
                } else {
                    candidate.release()
                }
            } catch (_: SecurityException) {
            } catch (_: IllegalArgumentException) {
            }
        }

        val activeRecorder = recorder ?: return
        val cacheDir = File(cacheDir, "helper_recordings").apply { mkdirs() }
        val tempFile = File(cacheDir, "tmp_${System.currentTimeMillis()}.pcm")

        audioRecord = activeRecorder
        currentTempFile = tempFile
        isRecording.set(true)

        try {
            activeRecorder.startRecording()
        } catch (_: IllegalStateException) {
            isRecording.set(false)
            activeRecorder.release()
            audioRecord = null
            tempFile.delete()
            return
        }

        recordThread = Thread({
            val buffer = ShortArray(minBuf / 2)
            var peakAmp = 0
            try {
                FileOutputStream(tempFile).use { out ->
                    while (isRecording.get()) {
                        val read = activeRecorder.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            val bytes = ByteArray(read * 2)
                            for (i in 0 until read) {
                                val sample = buffer[i].toInt()
                                val mag = if (sample == Int.MIN_VALUE) 32767 else abs(sample)
                                if (mag > peakAmp) peakAmp = mag
                                bytes[i * 2] = (sample and 0xFF).toByte()
                                bytes[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
                            }
                            out.write(bytes)
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                finalizeFile(tempFile, peakAmp)
            }
        }, "HelperAudioCaptureThread").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopCaptureAndSave() {
        isRecording.set(false)
        try {
            recordThread?.join(1500L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recordThread = null

        try {
            audioRecord?.apply {
                if (recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    stop()
                }
                release()
            }
        } catch (_: Exception) {
        }
        audioRecord = null
    }

    private fun finalizeFile(tempFile: File, peakAmp: Int) {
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

            val target = File(outDir, "rec_${stamp}_${cleanNum}_m${mode}_s${speaker}_amp${peakAmp}.pcm")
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
        } finally {
            if (currentTempFile === tempFile) currentTempFile = null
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
