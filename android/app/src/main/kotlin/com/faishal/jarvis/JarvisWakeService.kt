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
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.ZipInputStream

class JarvisWakeService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        const val EXTRA_COMMAND = "command"
        private const val TAG = "JARVIS_VOSK"
        private const val CHANNEL_ID = "jarvis_wake"
        private const val NOTIFICATION_ID = 4101
        private const val MODEL_NAME = "vosk-model-small-en-us-0.15"
        private const val MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        private const val SAMPLE_RATE = 16000f
        private const val COMMAND_DELAY_MS = 550L
        private const val RESTART_DELAY_MS = 400L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var recognizer: Recognizer? = null
    private var tts: TextToSpeech? = null
    private var waitingForCommand = false
    private var serviceReady = false
    private var modelLoading = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
        Thread { prepareModel() }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("Starting offline voice engine"))

        if (serviceReady && speechService == null && !waitingForCommand) {
            startWakeRecognition()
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
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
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

    private fun prepareModel() {
        try {
            val modelDir = File(filesDir, MODEL_NAME)
            val modelConfig = File(modelDir, "conf/model.conf")

            if (!modelConfig.exists()) {
                handler.post {
                    modelLoading = true
                    updateNotification("Downloading offline voice model (40 MB)")
                }

                downloadAndExtractModel(modelDir)
            }

            handler.post {
                updateNotification("Loading offline voice model")
            }

            val loadedModel = Model(modelDir.absolutePath)

            synchronized(this) {
                model = loadedModel
                serviceReady = true
                modelLoading = false
            }

            handler.post {
                updateNotification("Listening for “Hey Jarvis”")
                startWakeRecognition()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Model initialization failed", e)
            handler.post {
                modelLoading = false
                serviceReady = false
                updateNotification("Voice model error — retrying")
                handler.postDelayed({ Thread { prepareModel() }.start() }, 5000L)
            }
        }
    }

    private fun downloadAndExtractModel(targetDir: File) {
        val zipFile = File(cacheDir, "$MODEL_NAME.zip")

        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            requestMethod = "GET"
            connect()
        }

        if (connection.responseCode !in 200..299) {
            throw IllegalStateException("Model download failed: HTTP ${connection.responseCode}")
        }

        BufferedInputStream(connection.inputStream).use { input ->
            FileOutputStream(zipFile).use { output ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    total += read
                    if (total % (1024 * 1024) < read) {
                        val mb = total / (1024 * 1024)
                        handler.post {
                            updateNotification("Downloading voice model: ${mb} MB")
                        }
                    }
                }
            }
        }

        connection.disconnect()

        if (targetDir.exists()) targetDir.deleteRecursively()
        targetDir.mkdirs()

        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zip ->
            var entry = zip.nextEntry
            val prefix = "$MODEL_NAME/"

            while (entry != null) {
                val rawName = entry.name
                if (rawName.startsWith(prefix)) {
                    val relative = rawName.removePrefix(prefix)
                    if (relative.isNotEmpty()) {
                        val out = File(targetDir, relative)
                        val canonicalTarget = targetDir.canonicalPath + File.separator
                        if (!out.canonicalPath.startsWith(canonicalTarget)) {
                            throw SecurityException("Unsafe model path")
                        }

                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { output ->
                                val buffer = ByteArray(32 * 1024)
                                while (true) {
                                    val read = zip.read(buffer)
                                    if (read <= 0) break
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        zipFile.delete()

        if (!File(targetDir, "conf/model.conf").exists()) {
            throw IllegalStateException("Downloaded model is incomplete")
        }
    }

    private fun startWakeRecognition() {
        if (!serviceReady || waitingForCommand) return

        stopSpeechService()

        try {
            recognizer = Recognizer(model, SAMPLE_RATE)
            speechService = SpeechService(recognizer, SAMPLE_RATE)

            waitingForCommand = false
            speechService?.startListening(this)
            updateNotification("Listening for “Hey Jarvis”")
            Log.i(TAG, "Wake recognition started")
        } catch (e: Exception) {
            Log.e(TAG, "Wake recognition start failed", e)
            updateNotification("Microphone unavailable — retrying")
            handler.postDelayed({ startWakeRecognition() }, 2000L)
        }
    }

    private fun startCommandRecognition() {
        if (!serviceReady) {
            waitingForCommand = false
            startWakeRecognition()
            return
        }

        try {
            recognizer?.close()
        } catch (_: Exception) {
        }

        recognizer = Recognizer(model, SAMPLE_RATE)
        speechService = SpeechService(recognizer, SAMPLE_RATE)
        speechService?.startListening(this, 6000)
        updateNotification("JARVIS active — listening for command")
        Log.i(TAG, "Command recognition started")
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

    private fun containsWakeWord(text: String): Boolean {
        val t = normalize(text)
        return t == "hey jarvis" ||
            t.contains("hey jarvis") ||
            t.contains("hey jarvis jarvis") ||
            t.contains("hey jars")
    }

    private fun onWakeDetected() {
        handler.post {
            if (waitingForCommand) return@post

            waitingForCommand = true
            stopSpeechService()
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
            } catch (e: Exception) {
                Log.e(TAG, "TTS failed", e)
            }

            handler.postDelayed(after, COMMAND_DELAY_MS)
        }
    }

    private fun finishCommand(raw: String?) {
        val command = normalize(raw.orEmpty())

        if (command.isEmpty()) {
            waitingForCommand = false
            handler.postDelayed({ startWakeRecognition() }, RESTART_DELAY_MS)
            return
        }

        waitingForCommand = false
        stopSpeechService()
        launchJarvis(command)

        handler.postDelayed({
            updateNotification("Listening for “Hey Jarvis”")
            startWakeRecognition()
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
        if (!waitingForCommand && containsWakeWord(extractText(hypothesis))) {
            onWakeDetected()
        }
    }

    override fun onResult(hypothesis: String) {
        val text = extractText(hypothesis)

        if (!waitingForCommand) {
            if (containsWakeWord(text)) onWakeDetected()
            return
        }

        finishCommand(text)
    }

    override fun onFinalResult(hypothesis: String) {
        if (waitingForCommand) {
            finishCommand(extractText(hypothesis))
        }
    }

    override fun onError(exception: Exception) {
        Log.e(TAG, "Vosk audio error", exception)

        if (!waitingForCommand) {
            handler.postDelayed({ startWakeRecognition() }, 1000L)
        } else {
            waitingForCommand = false
            handler.postDelayed({ startWakeRecognition() }, 700L)
        }
    }

    override fun onTimeout() {
        if (waitingForCommand) {
            waitingForCommand = false
            handler.postDelayed({ startWakeRecognition() }, RESTART_DELAY_MS)
        } else {
            handler.postDelayed({ startWakeRecognition() }, RESTART_DELAY_MS)
        }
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

                if (male != null) tts?.voice = male
            } catch (e: Exception) {
                Log.e(TAG, "TTS voice setup failed", e)
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopSpeechService()

        try {
            model?.close()
        } catch (_: Exception) {
        }

        model = null
        tts?.stop()
        tts?.shutdown()
        tts = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
