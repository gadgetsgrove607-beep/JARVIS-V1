package com.faishal.jarvisv2

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import com.faishal.jarvisv2.voice.JarvisVoiceService

class MainActivity : FlutterActivity() {
    private val channelName = "jarvis.v2/voice"

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, channelName)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "startVoice" -> {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7001)
                            result.error("MIC_PERMISSION", "Microphone permission is required.", null)
                            return@setMethodCallHandler
                        }
                        ContextCompat.startForegroundService(this, Intent(this, JarvisVoiceService::class.java))
                        result.success(true)
                    }
                    "stopVoice" -> {
                        stopService(Intent(this, JarvisVoiceService::class.java))
                        result.success(true)
                    }
                    "manualCommand" -> {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7001)
                            result.error("MIC_PERMISSION", "Microphone permission is required.", null)
                            return@setMethodCallHandler
                        }
                        ContextCompat.startForegroundService(this, Intent(this, JarvisVoiceService::class.java).apply {
                            action = JarvisVoiceService.ACTION_MANUAL
                        })
                        result.success(true)
                    }
                    else -> result.notImplemented()
                }
            }
    }
}
