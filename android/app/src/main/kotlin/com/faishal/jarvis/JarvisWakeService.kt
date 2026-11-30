package com.faishal.jarvis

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
        private const val WAKE_COOLDOWN_MS = 700L
        private const val COMMAND_LISTEN_DELAY_MS = 450L
        private const val RESTART_DELAY_MS = 350L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var waitingForCommand = false
    private var restarting = false
    private var wakeHandledInCurrentSession = false
    private var lastWakeTime = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("Listening for “Hey JARVIS”"))
        startListening()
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

    private fun startListening() {
        if (restarting) return

        handler.post {
            try {
                if (!SpeechRecognizer.isRecognitionAvailable(this)) return@post

                recognizer?.destroy()
                wakeHandledInCurrentSession = false

                recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer?.setRecognitionListener(this)

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                }

                recognizer?.startListening(intent)
            } catch (_: Exception) {
                scheduleRestart(1000L)
            }
        }
    }

    private fun scheduleRestart(delay: Long = RESTART_DELAY_MS) {
        if (restarting) return

        restarting = true
        handler.postDelayed({
            restarting = false
            startListening()
        }, delay)
    }

    private fun normalize(s: String): String {
        return s.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun stripWakeWord(raw: String): String? {
        val t = normalize(raw)
        val patterns = listOf(
            "hey jarvis",
            "hi jarvis",
            "hello jarvis",
            "okay jarvis",
            "ok jarvis",
            "jarvis"
        )

        for (p in patterns) {
            val index = t.indexOf(p)
            if (index >= 0) {
                return t.substring(index + p.length).trim()
            }
        }

        return null
    }

    private fun handleSpeech(raw: String) {
        val now = System.currentTimeMillis()

        if (!waitingForCommand && now - lastWakeTime < WAKE_COOLDOWN_MS) {
            return
        }

        val commandAfterWake = stripWakeWord(raw)

        if (!waitingForCommand && commandAfterWake == null) {
            return
        }

        if (commandAfterWake != null && commandAfterWake.isNotEmpty()) {
            lastWakeTime = now
            waitingForCommand = false
            wakeHandledInCurrentSession = true
            stopRecognition()
            launchJarvis(commandAfterWake)
            scheduleRestart(600L)
            return
        }

        if (commandAfterWake != null && commandAfterWake.isEmpty()) {
            if (wakeHandledInCurrentSession) return

            lastWakeTime = now
            wakeHandledInCurrentSession = true
            waitingForCommand = true
            stopRecognition()

            updateNotification("Active — listening for your command")

            // Wake acknowledgement is deliberately short so command listening
            // starts quickly instead of creating a long dead period.
            speak("Yes", COMMAND_LISTEN_DELAY_MS)
            return
        }

        if (waitingForCommand) {
            val command = normalize(raw)

            if (command.isNotEmpty()) {
                waitingForCommand = false
                launchJarvis(command)
                updateNotification("Listening for “Hey JARVIS”")
                scheduleRestart(600L)
            }
        }
    }

    private fun stopRecognition() {
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun speak(text: String, restartAfterMs: Long) {
        handler.post {
            try {
                tts?.speak(
                    text,
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "jarvis_tts_" + System.currentTimeMillis()
                )
            } catch (_: Exception) {
            }

            handler.postDelayed({
                if (waitingForCommand) {
                    startListening()
                }
            }, restartAfterMs)
        }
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

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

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

    override fun onReadyForSpeech(params: Bundle?) {}

    override fun onBeginningOfSpeech() {}

    override fun onRmsChanged(rmsdB: Float) {}

    override fun onBufferReceived(buffer: ByteArray?) {}

    override fun onEndOfSpeech() {
        // Restart only after the current recognition session has actually ended.
        if (!waitingForCommand) {
            scheduleRestart(RESTART_DELAY_MS)
        }
    }

    override fun onError(error: Int) {
        if (waitingForCommand) {
            // Give the user a little more time to start the command.
            scheduleRestart(300L)
        } else {
            scheduleRestart(if (error == SpeechRecognizer.ERROR_NO_MATCH) 250L else 700L)
        }
    }

    override fun onResults(results: Bundle?) {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val text = list?.firstOrNull()

        if (text != null) {
            handleSpeech(text)
        }

        // Do not blindly restart here. onEndOfSpeech/onError already handles
        // the recognition lifecycle. This prevents duplicate mic sessions.
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val text = list?.firstOrNull() ?: return

        // Partial results are used ONLY for early wake-word detection.
        // They must not repeatedly trigger/cancel/restart recognition.
        if (!waitingForCommand &&
            !wakeHandledInCurrentSession &&
            stripWakeWord(text) != null
        ) {
            handleSpeech(text)
        }
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)

        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }

        tts?.stop()
        tts?.shutdown()

        recognizer = null
        tts = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
