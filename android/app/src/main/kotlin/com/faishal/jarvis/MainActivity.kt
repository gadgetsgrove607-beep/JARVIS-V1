package com.faishal.jarvis

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val CHANNEL = "com.faishal.jarvis/control"
    private var pendingWakeCommand: String? = null
    private var channel: MethodChannel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingWakeCommand = intent.getStringExtra(JarvisWakeService.EXTRA_COMMAND)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingWakeCommand = intent.getStringExtra(JarvisWakeService.EXTRA_COMMAND)
        deliverWakeCommand()
    }

    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)

        channel = MethodChannel(engine.dartExecutor.binaryMessenger, CHANNEL)
        channel?.setMethodCallHandler { call, result ->
            when (call.method) {
                "isAccessibilityEnabled" -> {
                    result.success(JarvisAccessibilityService.instance != null)
                }

                "openAccessibilitySettings" -> {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    result.success(true)
                }

                "getPorcupineAccessKey" -> {
                    val key = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .getString(PORCUPINE_ACCESS_KEY, "")
                        .orEmpty()
                    result.success(key)
                }

                "setPorcupineAccessKey" -> {
                    val key = (call.arguments as? String)?.trim().orEmpty()
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(PORCUPINE_ACCESS_KEY, key)
                        .apply()
                    result.success(true)
                }

                "startWakeService" -> {
                    startWakeService()
                    result.success(true)
                }

                "stopWakeService" -> {
                    stopService(Intent(this, JarvisWakeService::class.java))
                    result.success(true)
                }

                "executeActions" -> {
                    val json = call.arguments as String
                    JarvisAccessibilityService.instance?.executeJson(json) {
                        result.success(it)
                    } ?: result.error("NO_SERVICE", "Accessibility service disabled", null)
                }

                else -> result.notImplemented()
            }
        }

        deliverWakeCommand()
    }

    private fun deliverWakeCommand() {
        val cmd = pendingWakeCommand ?: return
        pendingWakeCommand = null

        Handler(Looper.getMainLooper()).postDelayed({
            channel?.invokeMethod("wakeCommand", cmd)
        }, 300)
    }

    private fun startWakeService() {
        val intent = Intent(this, JarvisWakeService::class.java)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    companion object {
        const val PREFS_NAME = "jarvis_native_prefs"
        const val PORCUPINE_ACCESS_KEY = "porcupine_access_key"
    }
}
