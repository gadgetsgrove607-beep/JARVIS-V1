package com.faishal.jarvis

import android.app.*
import android.content.Intent
import android.os.*
import android.speech.*
import android.speech.tts.TextToSpeech
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.content.pm.PackageManager
import com.openwakeword.OpenWakeWord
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
    private var wakeDetector: OpenWakeWord? = null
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
        startForeground(NOTIFICATION_ID, buildNotification("Wake word: Hey Jarvis"))

        if (!wakeStarted) {
            startWakeDetector()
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

    private fun startWakeDetector() {
        handler.post {
            if (!hasWorkingMicrophone()) {
                wakeStarted = false
                updateNotification("Microphone unavailable — check permission")
                handler.postDelayed({ startWakeDetector() }, 3000L)
                return@post
            }
            if (wakeStarted || waitingForCommand) return@post

            try {
                wakeDetector?.stop()
                wakeDetector?.release()
                wakeDetector = OpenWakeWord.Builder(applicationContext)
                    .setModel(OpenWakeWord.BuiltInModel.HEY_JARVIS)
                    .setThreshold(0.35f)
                    .setDebounceMs(2000L)
                    .build()

                wakeDetector?.start {
                    onWakeWordDetected()
                }

                wakeStarted = true
                updateNotification("Listening for “Hey Jarvis”")
                scheduleWakeEngineRecovery()
            } catch (_: Exception) {
                wakeStarted = false
                updateNotification("Wake engine unavailable")
                handler.postDelayed({
                    startWakeDetector()
                }, 1500L)
            }
        }
    }

    private fun hasWorkingMicrophone(): Boolean {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false
        }

        val minBuffer = AudioRecord.getMinBufferSize(
            16000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minBuffer <= 0) return false

        return try {
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                16000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer.coerceAtLeast(4096)
            )

            val ok = recorder.state == AudioRecord.STATE_INITIALIZED
            try {
                if (ok) recorder.startRecording()
            } catch (_: Exception) {
            }
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            recorder.release()
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun scheduleWakeEngineRecovery() {
        handler.postDelayed({
            if (wakeStarted && !waitingForCommand) {
                stopWakeDetector()
                startWakeDetector()
            }
        }, 30000L)
    }

    private fun stopWakeDetector() {
        try {
            wakeDetector?.stop()
        } catch (_: Exception) {
        }

        try {
            wakeDetector?.release()
        } catch (_: Exception) {
        }

        wakeDetector = null
        wakeStarted = false
    }

    private fun onWakeWordDetected() {
        handler.post {
            if (waitingForCommand) return@post

            stopWakeDetector()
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
            updateNotification("Listening for “Hey Jarvis”")
            startWakeDetector()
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
            updateNotification("Listening for “Hey Jarvis”")
            startWakeDetector()
        }, WAKE_RESTART_DELAY_MS)
    }

    override fun onResults(results: Bundle?) {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        finishCommand(list?.firstOrNull())
    }

    override fun onPartialResults(partialResults: Bundle?) {
        // Partial results are intentionally ignored.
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
        stopWakeDetector()

        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }

        tts?.stop()
        tts?.shutdown()

        speechRecognizer = null
        tts = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
