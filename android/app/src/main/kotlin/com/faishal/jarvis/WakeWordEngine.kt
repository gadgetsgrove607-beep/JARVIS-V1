package com.faishal.jarvis

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Continuous offline wake-word engine.
 *
 * IMPORTANT:
 * - Uses raw AudioRecord for wake detection.
 * - No Vosk grammar is used, so OOV/poorly decoded "Jarvis" variants can
 *   still reach the fuzzy matcher.
 * - pause() releases the microphone so command recognition can take it.
 * - resume() starts wake recognition again after command processing.
 */
class WakeWordEngine(
    private val model: Model,
    private val onWake: () -> Unit
) {
    private val tag = "JARVIS_WAKE"
    private val sampleRate = 16000

    @Volatile private var running = false
    @Volatile private var paused = false
    private var thread: Thread? = null
    private var lastWake = 0L

    fun start() {
        if (running) return
        running = true
        paused = false
        thread = Thread({ loop() }, "jarvis-wake").also { it.start() }
    }

    fun pause() {
        paused = true
    }

    fun resume() {
        if (!running) return
        paused = false
    }

    fun stop() {
        running = false
        paused = false
        thread?.interrupt()
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        while (running) {
            try {
                runRecognitionLoop()
            } catch (e: InterruptedException) {
                if (!running) return
            } catch (e: Exception) {
                Log.e(tag, "wake loop error; retrying", e)
                if (running) {
                    try {
                        Thread.sleep(700)
                    } catch (_: InterruptedException) {
                        if (!running) return
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runRecognitionLoop() {
        val rec = Recognizer(model, sampleRate.toFloat())
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minBuf <= 0) {
            rec.close()
            throw IllegalStateException("Invalid AudioRecord buffer size: $minBuf")
        }

        val buf = ShortArray((minBuf.coerceAtLeast(4096) / 2))
        var audio: AudioRecord? = null

        try {
            while (running) {
                if (paused) {
                    audio?.let {
                        runCatching {
                            if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                it.stop()
                            }
                        }
                        runCatching { it.release() }
                    }
                    audio = null
                    rec.reset()
                    Thread.sleep(120)
                    continue
                }

                if (audio == null) {
                    audio = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 4
                    )

                    if (audio.state != AudioRecord.STATE_INITIALIZED) {
                        runCatching { audio.release() }
                        audio = null
                        Log.e(tag, "AudioRecord init failed; retrying")
                        Thread.sleep(1000)
                        continue
                    }

                    audio.startRecording()
                    Log.i(tag, "Wake microphone started")
                }

                val n = audio.read(buf, 0, buf.size)

                if (n <= 0) {
                    Thread.sleep(50)
                    continue
                }

                val isFinal = rec.acceptWaveForm(buf, n)
                val json = if (isFinal) rec.result else rec.partialResult
                val text = JSONObject(json)
                    .optString(if (isFinal) "text" else "partial")
                    .trim()

                if (text.isNotEmpty() && matches(text)) {
                    val now = SystemClock.elapsedRealtime()

                    if (now - lastWake > 2500L) {
                        lastWake = now
                        Log.i(tag, "WAKE heard: $text")
                        rec.reset()
                        onWake()
                    } else {
                        rec.reset()
                    }
                }
            }
        } finally {
            runCatching {
                if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audio?.stop()
                }
            }
            runCatching { audio?.release() }
            runCatching { rec.close() }
        }
    }

    private val target = "jarvis"

    private val soundAlikes = setOf(
        "jarvis",
        "jarvas",
        "jarvus",
        "jarvice",
        "jervis",
        "gervais",
        "jarvi",
        "service",
        "jarvik",
        "jarvies",
        "charvis",
        "darvis",
        "harvest"
    )

    private fun matches(raw: String): Boolean {
        val words = raw
            .lowercase()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        if (words.isEmpty()) return false

        for (w in words) {
            if (w in soundAlikes) return true
            if (w.length >= 5 && levenshtein(w, target) <= 2) return true
        }

        for (i in 0 until words.size - 1) {
            val a = words[i]
            val b = words[i + 1]

            if (
                (a == "jar" || a == "jarv" || a == "jer" || a == "char" || a == "dar") &&
                (b.startsWith("v") || b.startsWith("w") ||
                    b == "this" || b == "is" || b == "us")
            ) {
                return true
            }

            val joined = a + b
            if (joined.length >= 5 && levenshtein(joined, target) <= 2) {
                return true
            }
        }

        return false
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }

        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i

            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(
                    dp[j] + 1,
                    dp[j - 1] + 1,
                    prev + if (a[i - 1] == b[j - 1]) 0 else 1
                )
                prev = tmp
            }
        }

        return dp[b.length]
    }
}
