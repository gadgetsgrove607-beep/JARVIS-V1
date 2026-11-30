package com.faishal.jarvis
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity: FlutterActivity() {
 private val CHANNEL="com.faishal.jarvis/control"
 override fun configureFlutterEngine(engine: FlutterEngine) {
  super.configureFlutterEngine(engine)
  MethodChannel(engine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call,result ->
   when(call.method) {
    "isAccessibilityEnabled" -> result.success(JarvisAccessibilityService.instance != null)
    "openAccessibilitySettings" -> { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); result.success(true) }
    "executeActions" -> {
      val json=call.arguments as String
      JarvisAccessibilityService.instance?.executeJson(json) { result.success(it) }
        ?: result.error("NO_SERVICE","Accessibility service disabled",null)
    }
    else -> result.notImplemented()
   }
  }
 }
}
