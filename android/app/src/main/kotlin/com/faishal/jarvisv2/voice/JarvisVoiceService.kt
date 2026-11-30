package com.faishal.jarvisv2.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.Locale

class JarvisVoiceService : Service() {
    companion object {
        const val ACTION_MANUAL = "jarvis.manual"
        private const val CHANNEL = "jarvis_voice"
        private const val NOTIFICATION_ID = 2202
    }

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var manualMode = false
    private var listening = false
    private val handler by lazy { Handler(mainLooper) }

    private val wakePhrases = listOf(
        "hey jarvis", "hi jarvis", "hii jarvis", "hello jarvis", "jarvis"
    )

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notification = buildNotification("Wake engine active")
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) tts?.language = Locale.US
        }
        createRecognizer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        manualMode = intent?.action == ACTION_MANUAL
        startRecognition()
        return START_STICKY
    }

    private fun createRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        recognizer = if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        } else {
            SpeechRecognizer.createSpeechRecognizer(this)
        }

        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
                emitStatus("LISTENING", if (manualMode) "Speak your command" else "Waiting for wake phrase")
            }
            override fun onBeginningOfSpeech() { emitStatus("HEARING", "Speech detected") }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { listening = false }
            override fun onError(error: Int) {
                listening = false
                emitStatus("READY", "Recognizer restarting")
                restartSoon(500)
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

                if (manualMode) {
                    manualMode = false
                    if (best.isNotBlank()) emitCommand(best)
                    restartSoon(450)
                    return
                }

                if (isWakePhrase(best)) {
                    manualMode = true
                    emitStatus("WAKE", "Jarvis detected")
                    speak("Yes?")
                    restartSoon(750)
                } else {
                    restartSoon(250)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
    }

    private fun isWakePhrase(text: String): Boolean {
        val normalized = text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\s+"), " ")
            .trim()
        return wakePhrases.any { phrase ->
            normalized == phrase ||
                normalized.endsWith(" $phrase") ||
                normalized.contains("$phrase ")
        }
    }

    private fun startRecognition() {
        if (recognizer == null || listening) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        try {
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            restartSoon(1000)
        }
    }

    private fun restartSoon(delay: Long) {
        handler.postDelayed({ startRecognition() }, delay)
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
    }

    private fun emitCommand(command: String) {
        sendBroadcast(Intent("com.faishal.jarvisv2.COMMAND").apply {
            setPackage(packageName)
            putExtra("command", command)
        })
    }

    private fun emitStatus(status: String, detail: String) {
        sendBroadcast(Intent("com.faishal.jarvisv2.STATUS").apply {
            setPackage(packageName)
            putExtra("status", status)
            putExtra("detail", detail)
            putExtra("running", true)
        })
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "JARVIS Voice", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS")
            .setContentText(text)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        tts?.shutdown()
        recognizer = null
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
