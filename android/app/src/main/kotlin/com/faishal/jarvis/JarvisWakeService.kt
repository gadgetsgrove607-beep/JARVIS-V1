package com.faishal.jarvis

import android.app.*
import android.content.Intent
import android.os.*
import android.speech.tts.TextToSpeech
import android.util.Log
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.util.Locale

class JarvisWakeService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        const val EXTRA_COMMAND = "command"
        private const val TAG = "JARVIS_VOSK"
        private const val CHANNEL_ID = "jarvis_wake"
        private const val NOTIFICATION_ID = 4101
        private const val MODEL_ASSET = "model-en-us"
        private const val MODEL_TARGET = "jarvis-model"
        private const val SAMPLE_RATE = 16000f
        private const val COMMAND_DELAY_MS = 800L
        private const val RESTART_DELAY_MS = 500L
    }

    private val handler = Handler(Looper.getMainLooper())

    private var model: Model? = null
    private var wakeEngine: WakeWordEngine? = null
    private var speechService: SpeechService? = null
    private var recognizer: Recognizer? = null
    private var tts: TextToSpeech? = null

    private var waitingForCommand = false
    private var serviceReady = false
    private var modelUnpackStarted = false
    private var restartScheduled = false

    override fun onCreate() {
        super.onCreate()

        // Enter microphone foreground-service mode immediately.
        createNotificationChannel()
        startForeground(
            NOTIFICATION_ID,
            buildNotification("Starting JARVIS voice engine")
        )

        tts = TextToSpeech(this, this)
        Log.i(TAG, "JARVIS wake service created")
        prepareBundledModel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Re-assert foreground state if Android recreates the service.
        startForeground(
            NOTIFICATION_ID,
            buildNotification(
                if (serviceReady) "Listening for “Hey Jarvis”"
                else "Starting offline voice engine"
            )
        )

        if (serviceReady && wakeEngine == null && !waitingForCommand) {
            startWakeEngine()
        }

        return START_STICKY
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "JARVIS Voice Assistant",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun updateNotification(text: String) {
        try {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification(text))
        } catch (e: Exception) {
            Log.e(TAG, "Notification update failed", e)
        }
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

    private fun prepareBundledModel() {
        if (modelUnpackStarted) return
        modelUnpackStarted = true

        updateNotification("Preparing offline voice model")

        try {
            val assets = assets.list(MODEL_ASSET)
            if (assets == null || assets.isEmpty()) {
                throw IllegalStateException(
                    "Bundled Vosk model asset '$MODEL_ASSET' is missing"
                )
            }
        } catch (e: Exception) {
            modelUnpackStarted = false
            Log.e(TAG, "Bundled model check failed", e)
            updateNotification("Voice model missing")
            scheduleModelRetry()
            return
        }

        StorageService.unpack(
            applicationContext,
            MODEL_ASSET,
            MODEL_TARGET,
            { loadedModel ->
                model = loadedModel
                serviceReady = true
                updateNotification("Listening for “Hey Jarvis”")
                startWakeEngine()
                Log.i(TAG, "Bundled Vosk model ready")
            },
            { exception ->
                serviceReady = false
                modelUnpackStarted = false
                Log.e(TAG, "Vosk model unpack failed", exception)
                updateNotification("Voice model error — retrying")
                scheduleModelRetry()
            }
        )
    }

    private fun scheduleModelRetry() {
        if (restartScheduled) return
        restartScheduled = true

        handler.postDelayed({
            restartScheduled = false
            prepareBundledModel()
        }, 5000L)
    }

    private fun startWakeEngine() {
        if (!serviceReady || model == null || waitingForCommand) return
        if (wakeEngine != null) return

        try {
            val localModel = model ?: return
            wakeEngine = WakeWordEngine(localModel) {
                onWakeDetected()
            }.also {
                it.start()
            }

            updateNotification("Listening for “Hey Jarvis”")
            Log.i(TAG, "WakeWordEngine started")
        } catch (e: Exception) {
            wakeEngine?.stop()
            wakeEngine = null
            Log.e(TAG, "WakeWordEngine start failed", e)
            updateNotification("Microphone unavailable — retrying")
            handler.postDelayed({ startWakeEngine() }, 1500L)
        }
    }

    private fun startCommandRecognition() {
        val localModel = model

        if (!serviceReady || localModel == null) {
            waitingForCommand = false
            wakeEngine?.resume()
            startWakeEngine()
            return
        }

        try {
            stopSpeechService()

            recognizer = Recognizer(localModel, SAMPLE_RATE)
            speechService = SpeechService(recognizer, SAMPLE_RATE)

            speechService?.startListening(this, 6000)
            updateNotification("JARVIS active — listening for command")
            Log.i(TAG, "Command recognition started")
        } catch (e: Exception) {
            Log.e(TAG, "Command recognition start failed", e)
            waitingForCommand = false
            wakeEngine?.resume()
            handler.postDelayed({ startWakeEngine() }, 700L)
        }
    }

    private fun stopSpeechService() {
        try {
            speechService?.cancel()
        } catch (_: Exception) {
        }

        try {
            speechService?.shutdown()
        } catch (_: Exception) {
        }

        speechService = null

        try {
            recognizer?.close()
        } catch (_: Exception) {
        }

        recognizer = null
    }

    private fun extractText(json: String): String {
        return try {
            JSONObject(json).optString("text", "")
        } catch (_: Exception) {
            ""
        }
    }

    private fun normalize(text: String): String {
        return text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun onWakeDetected() {
        handler.post {
            if (waitingForCommand) return@post

            // Release the raw AudioRecord microphone before starting
            // the command recognizer.
            wakeEngine?.pause()
            waitingForCommand = true
            stopSpeechService()

            updateNotification("JARVIS active — listening for command")

            speak("Yes") {
                if (waitingForCommand) {
                    startCommandRecognition()
                }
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
            } catch (e: Exception) {
                Log.e(TAG, "TTS failed", e)
            }

            handler.postDelayed(after, COMMAND_DELAY_MS)
        }
    }

    private fun finishCommand(raw: String?) {
        val command = normalize(raw.orEmpty())

        stopSpeechService()
        waitingForCommand = false

        if (command.isEmpty()) {
            wakeEngine?.resume()
            updateNotification("Listening for “Hey Jarvis”")
            return
        }

        launchJarvis(command)

        // Resume wake detection after the command recognizer is fully closed.
        handler.postDelayed({
            wakeEngine?.resume()
            updateNotification("Listening for “Hey Jarvis”")
        }, RESTART_DELAY_MS)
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
        } catch (e: Exception) {
            Log.e(TAG, "Unable to launch JARVIS UI", e)
        }
    }

    override fun onPartialResult(hypothesis: String) {
        // Command recognition is handled only after wakeEngine.pause().
        // Ignore partial command text here; wakeEngine owns wake detection.
    }

    override fun onResult(hypothesis: String) {
        if (!waitingForCommand) return
        finishCommand(extractText(hypothesis))
    }

    override fun onFinalResult(hypothesis: String) {
        if (!waitingForCommand) return
        finishCommand(extractText(hypothesis))
    }

    override fun onError(exception: Exception) {
        Log.e(TAG, "Vosk command audio error", exception)

        stopSpeechService()
        waitingForCommand = false
        wakeEngine?.resume()

        handler.postDelayed({
            if (serviceReady) {
                updateNotification("Listening for “Hey Jarvis”")
                startWakeEngine()
            }
        }, RESTART_DELAY_MS)
    }

    override fun onTimeout() {
        stopSpeechService()
        waitingForCommand = false
        wakeEngine?.resume()
        updateNotification("Listening for “Hey Jarvis”")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            try {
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
            } catch (e: Exception) {
                Log.e(TAG, "TTS voice setup failed", e)
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopSpeechService()

        wakeEngine?.stop()
        wakeEngine = null

        try {
            model?.close()
        } catch (_: Exception) {
        }

        model = null
        serviceReady = false
        modelUnpackStarted = false

        tts?.stop()
        tts?.shutdown()
        tts = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
