package com.faishal.jarvis

import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineException
import ai.picovoice.porcupine.PorcupineManager
import ai.picovoice.porcupine.PorcupineManagerCallback
import ai.picovoice.porcupine.PorcupineManagerErrorCallback
import android.app.*
import android.content.Intent
import android.os.*
import android.speech.*
import android.speech.tts.TextToSpeech
import java.util.Locale

class JarvisWakeService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        const val EXTRA_COMMAND = "command"
        private const val CHANNEL_ID = "jarvis_wake"
        private const val NOTIFICATION_ID = 4101
        private const val COMMAND_DELAY_MS = 450L
        private const val WAKE_RESTART_DELAY_MS = 500L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var porcupineManager: PorcupineManager? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var waitingForCommand = false
    private var wakeStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("Wake word: JARVIS"))

        if (!wakeStarted) {
            startPorcupine()
        }

        return START_STICKY
    }

    private fun createNotificationChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "JARVIS Voice Assistant",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun accessKey(): String {
        return getSharedPreferences(
            MainActivity.PREFS_NAME,
            MODE_PRIVATE
        ).getString(MainActivity.PORCUPINE_ACCESS_KEY, "")?.trim().orEmpty()
    }

    private fun startPorcupine() {
        handler.post {
            if (wakeStarted || waitingForCommand) return@post

            val key = accessKey()
            if (key.isEmpty()) {
                updateNotification("Set Picovoice AccessKey in JARVIS Settings")
                return@post
            }

            try {
                porcupineManager?.delete()
                porcupineManager = PorcupineManager.Builder()
                    .setAccessKey(key)
                    .setKeyword(Porcupine.BuiltInKeyword.JARVIS)
                    .setSensitivity(0.55f)
                    .setErrorCallback(object : PorcupineManagerErrorCallback {
                        override fun invoke(error: PorcupineException) {
                            updateNotification("Wake engine error")
                            handler.postDelayed({
                                stopPorcupine()
                                startPorcupine()
                            }, 1500L)
                        }
                    })
                    .build(
                        applicationContext,
                        PorcupineManagerCallback {
                            onWakeWordDetected()
                        }
                    )

                porcupineManager?.start()
                wakeStarted = true
                updateNotification("Listening for “Jarvis”")
            } catch (_: Exception) {
                wakeStarted = false
                updateNotification("Wake engine unavailable")
                handler.postDelayed({
                    startPorcupine()
                }, 1500L)
            }
        }
    }

    private fun stopPorcupine() {
        try {
            porcupineManager?.stop()
        } catch (_: Exception) {
        }
        wakeStarted = false
    }

    private fun onWakeWordDetected() {
        handler.post {
            if (waitingForCommand) return@post

            stopPorcupine()
            waitingForCommand = true
            updateNotification("JARVIS active — listening for command")

            speak("Yes") {
                startCommandRecognition()
            }
        }
    }

    private fun speak(text: String, after: () -> Unit) {
        handler.post {
            try {
                tts?.speak(
                    text,
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "jarvis_" + System.currentTimeMillis()
                )
            } catch (_: Exception) {
            }

            handler.postDelayed(after, COMMAND_DELAY_MS)
        }
    }

    private fun startCommandRecognition() {
        if (!waitingForCommand) return

        try {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(this)

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }

            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            returnToWakeMode(700L)
        }
    }

    private fun returnToWakeMode(delay: Long = WAKE_RESTART_DELAY_MS) {
        waitingForCommand = false

        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }

        handler.postDelayed({
            updateNotification("Listening for “Jarvis”")
            startPorcupine()
        }, delay)
    }

    private fun launchJarvis(command: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(EXTRA_COMMAND, command)
        }

        try {
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun normalize(text: String): String {
        return text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun finishCommand(raw: String?) {
        val command = normalize(raw.orEmpty())

        if (command.isEmpty()) {
            returnToWakeMode()
            return
        }

        waitingForCommand = false
        launchJarvis(command)

        handler.postDelayed({
            updateNotification("Listening for “Jarvis”")
            startPorcupine()
        }, WAKE_RESTART_DELAY_MS)
    }

    override fun onResults(results: Bundle?) {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        finishCommand(list?.firstOrNull())
    }

    override fun onPartialResults(partialResults: Bundle?) {
        // Partial results are intentionally ignored. They must not restart the mic.
    }

    override fun onEndOfSpeech() {
        // Final result/error controls the next state.
    }

    override fun onError(error: Int) {
        if (waitingForCommand) {
            returnToWakeMode(500L)
        }
    }

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
            tts?.setSpeechRate(0.92f)

            val voices = tts?.voices ?: emptySet()
            val male = voices.firstOrNull {
                val name = it.name.lowercase(Locale.US)
                it.locale.language == "en" &&
                    (name.contains("male") || name.contains("man")) &&
                    !it.isNetworkConnectionRequired
            }

            if (male != null) {
                tts?.voice = male
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopPorcupine()

        try {
            porcupineManager?.delete()
        } catch (_: Exception) {
        }

        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }

        tts?.stop()
        tts?.shutdown()

        porcupineManager = null
        speechRecognizer = null
        tts = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
