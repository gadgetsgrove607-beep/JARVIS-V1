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
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var waitingForCommand = false
    private var restarting = false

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
            NotificationChannel(CHANNEL_ID, "JARVIS Voice Assistant", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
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
                recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer?.setRecognitionListener(this)
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                }
                recognizer?.startListening(intent)
            } catch (_: Exception) {
                scheduleRestart(1200)
            }
        }
    }

    private fun scheduleRestart(delay: Long = 500) {
        if (restarting) return
        restarting = true
        handler.postDelayed({ restarting = false; startListening() }, delay)
    }

    private fun normalize(s: String) = s.lowercase(Locale.US)
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun stripWakeWord(raw: String): String? {
        val t = normalize(raw)
        val patterns = listOf("hey jarvis", "hi jarvis", "hello jarvis", "okay jarvis", "ok jarvis", "jarvis")
        for (p in patterns) {
            val index = t.indexOf(p)
            if (index >= 0) return t.substring(index + p.length).trim()
        }
        return null
    }

    private fun handleSpeech(raw: String) {
        val commandAfterWake = stripWakeWord(raw)
        if (!waitingForCommand && commandAfterWake == null) return

        if (commandAfterWake != null && commandAfterWake.isNotEmpty()) {
            waitingForCommand = false
            speak("On it.")
            launchJarvis(commandAfterWake)
            scheduleRestart(900)
            return
        }

        if (commandAfterWake != null && commandAfterWake.isEmpty()) {
            waitingForCommand = true
            speak("Yes, how can I help?")
            updateNotification("Active — listening for your command")
            scheduleRestart(1400)
            return
        }

        if (waitingForCommand && normalize(raw).isNotEmpty()) {
            waitingForCommand = false
            launchJarvis(normalize(raw))
            updateNotification("Listening for “Hey JARVIS”")
            scheduleRestart(900)
        }
    }

    private fun launchJarvis(command: String) {
        val i = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_COMMAND, command)
        }
        try { startActivity(i) } catch (_: Exception) {}
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun speak(text: String) {
        handler.post {
            try {
                recognizer?.cancel()
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_tts_" + System.currentTimeMillis())
            } catch (_: Exception) {}
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
            tts?.setSpeechRate(0.92f)
            val voices = tts?.voices ?: emptySet()
            val male = voices.firstOrNull {
                val n = it.name.lowercase(Locale.US)
                it.locale.language == "en" && (n.contains("male") || n.contains("man")) && !it.isNetworkConnectionRequired
            }
            if (male != null) tts?.voice = male
        }
    }

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() { scheduleRestart(450) }
    override fun onError(error: Int) { scheduleRestart(if (error == SpeechRecognizer.ERROR_NO_MATCH) 250 else 900) }

    override fun onResults(results: Bundle?) {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        list?.firstOrNull()?.let { handleSpeech(it) }
        if (!waitingForCommand) scheduleRestart(450)
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val text = list?.firstOrNull() ?: return
        if (!waitingForCommand && stripWakeWord(text) != null) handleSpeech(text)
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        recognizer = null
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}