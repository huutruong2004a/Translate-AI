package com.example.translate

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils.SimpleStringSplitter
import android.util.Log
import androidx.annotation.NonNull
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel

class MainActivity: FlutterActivity() {
    private val CHANNEL = "com.example.translate/method"
    private val EVENT_CHANNEL = "com.example.translate/event"
    private val OVERLAY_PERMISSION_REQ_CODE = 1234

    override fun configureFlutterEngine(@NonNull flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
            if (call.method == "startCapture") {
                if (!checkOverlayPermission()) {
                    Log.d("MainActivity", "Chưa có quyền Overlay -> Đang mở cài đặt...")
                    requestOverlayPermission()
                    result.error("PERMISSION_NEEDED", "Cần quyền Overlay", null)
                    return@setMethodCallHandler
                }

                if (!isAccessibilityServiceEnabled()) {
                    Log.d("MainActivity", "Chưa bật Trợ năng -> Đang mở cài đặt...")
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) // Thêm cờ này để tránh lỗi trên một số máy
                    startActivity(intent)
                    result.error("ACCESSIBILITY_NEEDED", "Cần bật Trợ năng", null)
                    return@setMethodCallHandler
                }

                Log.d("MainActivity", "Đủ quyền -> Bắt đầu chụp")
                val intent = Intent(this, CapturePermissionActivity::class.java)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                result.success(true)

            } else if (call.method == "stopCapture") {
                val intent = Intent(this, ScreenTranslatorService::class.java)
                intent.action = ScreenTranslatorService.ACTION_STOP
                startService(intent)
                result.success(true)
            } else if (call.method == "updateOverlay") {
                val jsonString = call.arguments as String
                ScreenTranslatorService.instance?.updateOverlay(jsonString)
                result.success(true)
            } else {
                result.notImplemented()
            }
        }

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, EVENT_CHANNEL).setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    EventEmitter.setEventSink(events)
                }
                override fun onCancel(arguments: Any?) {
                    EventEmitter.setEventSink(null)
                }
            }
        )
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val accessibilityEnabled = Settings.Secure.getInt(
            applicationContext.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED, 0
        )
        val mStringColonSplitter = SimpleStringSplitter(':')
        if (accessibilityEnabled == 1) {
            val settingValue = Settings.Secure.getString(
                applicationContext.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            if (settingValue != null) {
                mStringColonSplitter.setString(settingValue)
                while (mStringColonSplitter.hasNext()) {
                    val accessibilityService = mStringColonSplitter.next()
                    // Kiểm tra xem tên package của mình có trong danh sách service đang chạy không
                    if (accessibilityService.contains(packageName)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun checkOverlayPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Settings.canDrawOverlays(this) else true
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) // Quan trọng
            startActivityForResult(intent, OVERLAY_PERMISSION_REQ_CODE)
        }
    }
}